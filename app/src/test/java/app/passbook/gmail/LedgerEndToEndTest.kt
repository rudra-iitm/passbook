package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDb
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import app.passbook.data.decide
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The whole ledger build, from stored email readings to the rows a screen shows, against a real Room database held in memory.
 * Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LedgerEndToEndTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun at(day: Int, hour: Int = 10) = LocalDate.of(2026, 3, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    /** One alert email and what a reader made of it. A negative [rupees] is money out. */
    private suspend fun alert(day: Int, rupees: Long, payee: String?, category: String? = null, last4: String = "4821", hour: Int = 10, mode: String = "UPI", body: String = "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.",
                              timed: Boolean = true, source: String = "INR ${kotlin.math.abs(rupees)} $payee", sender: String = "alerts@axisbank.com", kind: String = "bank") {
        val id = "m${++n}"
        db.dao().insertEmails(listOf(Email(id = id, sender = sender, senderName = "Axis Bank", subject = "Alert", receivedAt = at(day, hour), body = body, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", kind, last4, rupees * 100, LocalDate.of(2026, 3, day).toString(), at(day, hour).takeIf { timed }, payee, payee, mode, null, category, source = source)))
    }

    /** The same, on any day: an alert that arrived at [hour] on [date] and prints that moment. A null [category] is a reader that gave none. */
    private suspend fun alertOn(date: LocalDate, rupees: Long, payee: String?, category: String? = null, last4: String = "4821", hour: Int = 10) {
        val id = "d${++n}"; val words = "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account."
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = on(date, hour), body = words, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", "bank", last4, rupees * 100, date.toString(), on(date, hour), payee, payee, "NEFT", null, category, source = "INR ${kotlin.math.abs(rupees)} $payee")))
    }

    /** An HDFC Bank email, read by the exact rules as the app reads it. [received] is the moment it arrived. */
    private suspend fun hdfc(received: Long, body: String, sender: String = "alerts@hdfcbank.bank.in") {
        val e = Email(id = "h${++n}", sender = sender, senderName = "HDFC Bank", subject = "Alert", receivedAt = received, body = body, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
    }
    private fun on(date: LocalDate, hour: Int = 10) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private suspend fun rows(): List<TxnRow> = db.dao().allTxns().first()
    private suspend fun rebuild(from: LocalDate? = null) = Ingest.rebuild(db.dao(), from = from)

    @Test fun aTransactionKeepsItsIdWhenOlderMailTurnsUp() = runBlocking {
        alert(10, -450, "Cafe Aroma", "Eating out"); alert(12, -900, "Corner Depot", "Groceries")
        rebuild()
        val before = rows().associate { it.payee to it.id }
        alert(3, -120, "Green Leaf", "Eating out")       // an older payment arrives late
        rebuild()
        val after = rows().associate { it.payee to it.id }
        assertEquals(before["Cafe Aroma"], after["Cafe Aroma"]); assertEquals(before["Corner Depot"], after["Corner Depot"])
        assertEquals(3, after.size); assertTrue(after.values.all { it < 0 })
    }

    @Test fun aPayeeReadThreeWaysEndsUpWithOneCategoryAndOneName() = runBlocking {
        alert(4, -300, "Corner Depot", "Groceries"); alert(8, -310, "CORNER DEPOT", "Groceries"); alert(15, -290, "Corner Depot", "Shopping"); alert(20, -305, "Corner Depot", null)
        rebuild()
        assertEquals(setOf("Groceries"), rows().map { it.categoryName }.toSet())
        assertEquals(setOf("Corner Depot"), rows().map { it.payee }.toSet())
    }

    @Test fun aPersonIsFiledUnderPeopleUntilTheOwnerSaysWhoTheyAre() = runBlocking {
        alert(5, -2000, "Vikram Nair", "Family and friends"); alert(18, -500, "VIKRAM NAIR", "People")
        rebuild()
        assertEquals(setOf("People"), rows().map { it.categoryName }.toSet())
        db.dao().decide(rows().first(), 16L)             // the owner: this is family
        rebuild()
        assertEquals(setOf("Family and friends"), rows().map { it.categoryName }.toSet())   // both spellings, after a rebuild
        assertEquals(setOf("you"), rows().map { it.categorySource }.toSet())
    }

    @Test fun moneyBackFromAShopIsThatPaymentsRefund() = runBlocking {
        alert(6, -1299, "Corner Depot", "Shopping"); alert(9, -80, "Corner Depot", "Shopping"); alert(14, 1299, "Corner Depot", "Other income")
        rebuild()
        val back = rows().single { it.amountMinor > 0 }
        // Filed under the payment it returns, so spending nets it (RefundSpendingTest); the row still says it is a refund.
        assertEquals("Shopping", back.categoryName); assertEquals("refund", back.categorySource)
    }

    @Test fun twoIdenticalPaymentsAreDecidedSeparately() = runBlocking {
        // The same account, moment and amount, naming nobody. The alerts print no time and are worded differently, so they are two payments.
        alert(7, -40, null, null, hour = 9, timed = false, source = "INR 40 debited at a bus stop"); alert(7, -40, null, null, hour = 9, timed = false, source = "INR 40 debited, ticket")
        rebuild()
        val twins = rows()
        assertEquals(2, twins.size); assertNotEquals(twins[0].id, twins[1].id)
        db.dao().decide(twins[0], 4L, applyToSimilar = false, name = "Bus")
        rebuild()
        val after = rows().associateBy { it.id }
        assertEquals("Transport", after.getValue(twins[0].id).categoryName); assertEquals("Bus", after.getValue(twins[0].id).payee)
        assertNull(after.getValue(twins[1].id).categoryName)
    }

    @Test fun paymentsBeforeTheChosenFirstDayAreLeftOut() = runBlocking {
        alert(2, -100, "Cafe Aroma", "Eating out"); alert(20, -200, "Cafe Aroma", "Eating out")
        rebuild(from = LocalDate.of(2026, 3, 10))
        assertEquals(listOf(-20_000L), rows().map { it.amountMinor })
        rebuild()                                           // moving the day back brings the earlier one in again, from the stored mail
        assertEquals(2, rows().size)
    }

    @Test fun cashFromAMachineIsNotSpending() = runBlocking {
        alert(11, -5000, null, null, mode = "ATM")
        rebuild()
        val r = rows().single()
        assertEquals("Cash withdrawal", r.categoryName); assertEquals("transfer", r.categoryKind)
    }

    @Test fun moneyMovedBetweenTheOwnersAccountsIsATransferOnBothSides() = runBlocking {
        alert(13, -7000, "Self", null, last4 = "4821", hour = 10); alert(13, 7000, "Self", null, last4 = "0937", hour = 11)
        rebuild()
        assertEquals(setOf(Seed.OWN_TRANSFER), rows().map { it.categoryId }.toSet())
    }

    @Test fun aMonthlyMandateDebitIsCountedEveryMonth() = runBlocking {
        // A SIP taken under one standing mandate: the UMRN is the mandate's, the same every month.
        val nov = LocalDate.of(2026, 11, 5); val dec = LocalDate.of(2026, 12, 5)
        for (d in listOf(nov, dec)) hdfc(on(d, 9), "Rs.5000.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards ICICI Prudential MF/1234567890 with UMRN HDFC0000000012345678 on ${d.format(java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yyyy", java.util.Locale.ENGLISH))}. Assuring")
        rebuild()
        assertEquals(listOf(-500_000L, -500_000L), rows().map { it.amountMinor })
    }

    @Test fun oneMandateDebitAnnouncedTwiceIsCountedOnce() = runBlocking {
        val body = "Rs.5000.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards ICICI Prudential MF/1234567890 with UMRN HDFC0000000012345678 on 05-Nov-2026. Assuring"
        hdfc(on(LocalDate.of(2026, 11, 5), 9), body); hdfc(on(LocalDate.of(2026, 11, 5), 11), "Reminder: $body")
        rebuild()
        assertEquals(1, rows().size)
    }

    /** An email read by the cloud, stored as the reading pipeline stores it (compared with the exact rules where they read it). */
    private suspend fun cloudRead(sender: String, received: Long, body: String, said: app.passbook.ai.Extracted): Email {
        val e = Email(id = "c${++n}", sender = sender, senderName = "Bank", subject = "Alert", receivedAt = received, body = body, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)
        db.dao().insertEmails(listOf(e))
        val r = app.passbook.ai.Verify.toReading(said, e, "cloud")!!
        db.dao().insertReadings(listOf(r.copy(agreesWithRules = app.passbook.ai.Verify.agree(r, app.passbook.ai.Verify.fromRules(e)))))
        return e
    }

    @Test fun theRulesDecideWhichWayTheMoneyWentWhenTheCloudReadsItTheOtherWay() = runBlocking {
        val body = "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824. If you did not"
        cloudRead("alerts@hdfcbank.bank.in", on(LocalDate.of(2026, 11, 10), 13), body, app.passbook.ai.Extracted("transaction", direction = "in", amount = "2500.00", last4 = "4321",
            institution = "HDFC Bank", date = "2026-11-10", payee = "Meera K", payeeRaw = "MEERA K", mode = "UPI", category = "Other income"))
        rebuild()
        val r = rows().single()
        assertEquals(-250_000L, r.amountMinor)
        assertEquals("Meera K", r.payee)
        assertNotEquals("Other income", r.categoryName)      // a category for money coming in does not fit money going out
    }

    @Test fun rebuildingTheLedgerNeverChangesAStoredReading() = runBlocking {
        val body = "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824. If you did not"
        cloudRead("alerts@hdfcbank.bank.in", on(LocalDate.of(2026, 11, 10), 13), body, app.passbook.ai.Extracted("transaction", direction = "in", amount = "2500.00", last4 = "4321",
            institution = "HDFC Bank", date = "2026-11-10", time = "13:05", payee = "Meera K", payeeRaw = "MEERA K", category = "Other income"))
        alert(12, -450, "Cafe Aroma", "Eating out")
        val before = db.dao().allReadings().sortedBy { it.emailId }
        rebuild(); rebuild()
        assertEquals(before, db.dao().allReadings().sortedBy { it.emailId })
    }

    @Test fun aCloudReadingWhoseDirectionTheEmailDoesNotSupportIsKeptButFlagged() = runBlocking {
        // Kotak's wording is not one the exact rules know, so only the cloud read it. The email says "sent"; the cloud said "in".
        val body = "Rs.500.00 sent from Kotak Bank A/c X4821 to ravi@okaxis via UPI. UPI Ref 612345678901. Not you? Call 18602662666"
        cloudRead("alerts@kotak.com", on(LocalDate.of(2026, 11, 12), 13), body, app.passbook.ai.Extracted("transaction", direction = "in", amount = "500.00", last4 = "4821",
            institution = "Kotak Mahindra Bank", date = "2026-11-12", mode = "UPI", category = "Other income"))
        rebuild()
        val r = rows().single()
        assertEquals(50_000L, r.amountMinor)                  // kept as read, not silently turned round
        assertEquals("Other income", r.categoryName)          // nothing about it is changed or cleared
        assertTrue(app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).any { it.id == r.id })   // it waits in the review queue
        assertEquals(1, db.dao().attentionCount().first())
        assertTrue(db.dao().txnNote(r.id).first()!!.contains("check", ignoreCase = true))
        db.dao().decide(r, 17L)                               // the owner files it: it leaves the queue
        assertEquals(0, db.dao().attentionCount().first())
        assertTrue(app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).isEmpty())
    }

    @Test fun aCloudReadingTheEmailSupportsIsNotFlagged() = runBlocking {
        val body = "Rs.500.00 sent from Kotak Bank A/c X4821 to ravi@okaxis via UPI. UPI Ref 612345678901. Not you? Call 18602662666"
        cloudRead("alerts@kotak.com", on(LocalDate.of(2026, 11, 12), 13), body, app.passbook.ai.Extracted("transaction", direction = "out", amount = "500.00", last4 = "4821",
            institution = "Kotak Mahindra Bank", date = "2026-11-12", mode = "UPI", category = "People"))
        rebuild()
        val r = rows().single()
        assertEquals(-50_000L, r.amountMinor); assertNull(db.dao().txnNote(r.id).first())
    }

    private fun cardStatement(closingRupees: Long, to: LocalDate = LocalDate.of(2026, 3, 1), balanced: Boolean? = true, rows: List<Ingest.StatementLine> = emptyList(), last4: String = "7788", institution: String = "Axis Bank",
                              received: Long = on(to.plusDays(2))) =
        Ingest.Statement("s-$last4-$to", institution, "card", last4, to.minusMonths(1).plusDays(1), to, -closingRupees * 100, balanced, "cc.statements@axisbank.com", received, "March statement", rows)

    @Test fun aShopPaymentACloudReaderCalledACardPaymentIsStillSpending() = runBlocking {
        alert(10, -15_000, "Sri Lakshmi Silks", "Card payment")   // a sari shop, paid from the bank account
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000)))
        val r = rows().single()
        assertNotEquals("Card payment", r.categoryName); assertNotEquals("transfer", r.categoryKind)
        val card = db.dao().accounts().first().single { it.kind == "card" }
        assertEquals(-4_000_000L, card.balanceMinor)          // the card is owed exactly what its statement said
    }

    @Test fun aSinglePaymentACloudReaderCalledAnInvestmentWaitsForTheOwnerWithTheSuggestion() = runBlocking {
        alert(10, -2_400, "Ramesh Electricals", "Investment")
        rebuild()
        val r = rows().single()
        assertNotEquals("Investment", r.categoryName)
        assertTrue(app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).any { it.id == r.id })
        assertEquals("The reader thought this was an investment. Confirm it in Review.", db.dao().txnNote(r.id).first())
    }

    @Test fun aShopPaymentACloudReaderCalledACardPaymentWaitsForTheOwner() = runBlocking {
        alert(10, -15_000, "Sri Lakshmi Silks", "Card payment")
        rebuild()
        val r = rows().single()
        assertNull(r.categoryName)                             // unsettled, in the review queue, not filed silently as spending
        assertEquals("The reader thought this was a card payment. Confirm it in Review.", db.dao().txnNote(r.id).first())
    }

    @Test fun aSipDebitToAFundHouseIsAnInvestment() = runBlocking {
        // HDFC's mandate wording names the fund house as "ICICI Prudential MF"; the merchant table has "ICICI Prudential" under Bills (its life insurer).
        hdfc(on(LocalDate.of(2026, 11, 5), 9), "Rs.5000.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards ICICI Prudential MF/1234567890 with UMRN HDFC0000000012345678 on 05-Nov-2026. Assuring")
        hdfc(on(LocalDate.of(2026, 11, 7), 9), "Rs.1800.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards ICICI Prudential Life/99887766 with UMRN HDFC0000000098765432 on 07-Nov-2026. Assuring")
        rebuild()
        assertEquals("Investment", rows().single { it.amountMinor == -500_000L }.categoryName)
        assertEquals("Bills", rows().single { it.amountMinor == -180_000L }.categoryName)
    }

    @Test fun aPaymentToAFundHouseIsAnInvestmentWhateverTheReaderSaid() = runBlocking {
        alert(10, -5_000, "ICICI Prudential Mutual Fund", "Investment"); alert(11, -3_000, "Kotak Mahindra Mutual Fund", "Shopping")
        rebuild()
        assertEquals(setOf("Investment"), rows().map { it.categoryName }.toSet())
    }

    /** A fund sold pays the money back: it leaves investments, as the purchase went in, and is not money earned. */
    @Test fun moneyBackFromAFundIsNotMoneyIn() = runBlocking {
        alert(4, -5_000, "ICICI Prudential MF", "Investment")
        alert(12, 5_400, "Indian Clearing Corporation Ltd", "Other income")
        alert(13, 2_000, "Nippon India MF/Redemption", null)
        rebuild()
        val back = rows().filter { it.amountMinor > 0 }
        assertEquals(setOf("Investment"), back.map { it.categoryName }.toSet())
        back.forEach { assertTrue(db.dao().txnNote(it.id).first()!!.startsWith("Money back from investments")) }
        // Not money in, and not invested either: Invested counts only what went in.
        assertEquals(emptyList<Long>(), db.homeDao().flowRows(listOf("2026-03")).first().map { it.amountMinor })
        assertEquals(500_000L, db.homeDao().invested(listOf("2026-03")).first())
    }

    @Test fun aSalaryOrADividendFromAFundHouseIsStillIncome() = runBlocking {
        alert(1, 80_000, "HDFC Asset Management Co Ltd", "Salary")
        alert(9, 350, "HDFC MF IDCW", "Other income")
        rebuild()
        assertEquals(listOf("Salary", "Other income"), rows().sortedBy { it.postedAt }.map { it.categoryName })
    }

    @Test fun theOwnerCanSayMoneyBackFromAFundWasIncome() = runBlocking {
        alert(12, 5_400, "Groww", null)
        rebuild()
        assertEquals("Investment", rows().single().categoryName)
        db.dao().decide(rows().single(), 17L)                 // the owner: it was a payout they count as income
        rebuild()
        assertEquals("Other income", rows().single().categoryName)
        assertEquals(listOf(540_000L), db.homeDao().flowRows(listOf("2026-03")).first().map { it.amountMinor })
    }

    @Test fun moneyBackToACardIsNotAFundSold() = runBlocking {
        // A card refund from an investing app is the card's business, not a redemption into the bank.
        alert(12, 199, "Groww", "Refund", last4 = "7788", kind = "card")
        rebuild()
        assertNotEquals("Investment", rows().single().categoryName)
    }

    @Test fun moneyBackFromABrokerIsNotMoneyInEither() = runBlocking {
        // Money sent to a broker is filed as Investment by the merchant table; what the broker pays back is that money returning.
        alert(4, -20_000, "Upstox", null)
        alert(15, 21_500, "Upstox Securities Pvt Ltd", "Other income"); alert(16, 9_000, "Angel One Limited", null); alert(17, 60_000, "Upstox Salary", "Salary")
        rebuild()
        assertEquals("Investment", rows().single { it.amountMinor == -2_000_000L }.categoryName)
        assertEquals(setOf("Investment"), rows().filter { it.amountMinor == 2_150_000L || it.amountMinor == 900_000L }.map { it.categoryName }.toSet())
        assertEquals("Salary", rows().single { it.amountMinor == 6_000_000L }.categoryName)      // pay from a broker is still pay
        assertEquals(listOf(6_000_000L), db.homeDao().flowRows(listOf("2026-03")).first().map { it.amountMinor })
    }

    @Test fun moneyBackFromAFundIsNeverTheOtherHalfOfAnOwnTransfer() = runBlocking {
        // No names are learned yet, so nothing says the credit is someone else's money. A clearing corporation is still never the
        // owner's other account: the ₹7,000 paid to a friend the same morning is not that money moving.
        alert(13, -7_000, "Vikram Nair", "People", last4 = "4821", hour = 10); alert(13, 7_000, "Indian Clearing Corporation Ltd", null, last4 = "0937", hour = 11)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
        assertEquals("Investment", rows().single { it.amountMinor > 0 }.categoryName)
        assertEquals("People", rows().single { it.amountMinor < 0 }.categoryName)
    }

    @Test fun theNoteAboutMoneyBackGoesOnceTheOwnerHasSaidWhatItWas() = runBlocking {
        alert(12, 5_400, "Groww", null); alert(14, 2_000, "Kuvera", null)
        rebuild()
        val (groww, kuvera) = rows().sortedBy { it.postedAt }
        db.dao().decide(groww, 17L)                               // the owner: whatever Groww pays is income
        db.dao().decide(kuvera, 17L, applyToSimilar = false)      // and so was this one payment from Kuvera
        rebuild()
        // The note said "it is not counted as money in"; on a row the owner has filed as income that would no longer be true.
        for (r in rows()) { assertEquals("Other income", r.categoryName); assertNull(r.payee, db.dao().txnNote(r.id).first()) }
    }

    private suspend fun moneyIn(vararg months: String) = db.homeDao().flowRows(months.toList()).first().filter { it.amountMinor > 0 }.map { it.amountMinor }

    @Test fun theNoteOnMoneyBackIsTrueOfADepositOrBondAsWellAsAFund() = runBlocking {
        // A bare "redemption" can be a deposit or a bond that matured: no fund was sold, and the note must not say one was.
        alert(12, 50_000, "FD Redemption", null)
        rebuild()
        val note = db.dao().txnNote(rows().single().id).first()!!
        assertEquals(Ingest.MONEY_BACK, note)
        assertTrue(note, note.startsWith("Money back from investments")); assertTrue(note, note.contains("deposit")); assertTrue(note, note.contains("not counted as money in"))
    }

    @Test fun moneyBackFromAFundHouseKnownByItsOwnNameIsNotMoneyIn() = runBlocking {
        // A house that only runs funds, written with no fund word; and the company behind such a house paying its staff.
        alert(12, 5_400, "PPFAS", "Other income"); alert(13, 7_000, "NIPPON INDIA MUTUAL", null)
        alert(1, 90_000, "PPFAS Asset Management Pvt Ltd", "Other income")
        rebuild()
        assertEquals(setOf("Investment"), rows().filter { it.amountMinor < 9_000_000L }.map { it.categoryName }.toSet())
        assertEquals("Other income", rows().single { it.amountMinor == 9_000_000L }.categoryName)
        assertEquals(listOf(9_000_000L), moneyIn("2026-03"))
    }

    @Test fun aFundPayoutOrPurchaseKnownOnlyFromAStatementRowIsFiledByItsNarration() = runBlocking {
        alert(2, -300, "Cafe Aroma", "Eating out")
        alert(20, 9_000, null, null)                                   // an alert that names nobody; the statement's row for it says who paid
        val statement = bankStatement(50_000, mar(31), listOf(
            row(2, -300, "UPI/CAFE AROMA", 1),
            row(10, 5_400, "NEFT CR-INDIAN CLEARING CORP-000123", 2),   // a fund sold, known only from the statement
            row(12, -5_000, "ACH D- INDIAN CLEARING CORP-000456", 3),   // and one bought
            row(15, 80_000, "NEFT CR-SALARY-KAVERI WORKS", 4),          // pay is money in
            row(18, 350, "ACH C- KAVERI MUTUAL FUND DIV", 5),           // and so is a dividend, though a fund paid it
            row(20, 9_000, "NEFT CR-KAVERI MUTUAL FUND-REDEMPTION", 6),
            row(22, 61_000, "NEFT CR-SALARY-ZERODHA BROKING LTD", 7)))  // a broker's own staff: the narration says it is pay
        Ingest.rebuild(db.dao(), statements = listOf(statement))
        val byAmount = rows().associateBy { it.amountMinor }
        for (back in listOf(540_000L, 900_000L)) {
            assertEquals("Investment", byAmount.getValue(back).categoryName)
            assertTrue(db.dao().txnNote(byAmount.getValue(back).id).first()!!.startsWith("Money back from investments"))
        }
        assertEquals("Investment", byAmount.getValue(-500_000L).categoryName)
        assertEquals(500_000L, db.homeDao().invested(listOf("2026-03")).first())
        assertEquals(listOf(35_000L, 6_100_000L, 8_000_000L), moneyIn("2026-03").sorted())
    }

    @Test fun aPaymentToAFundIsNeverTheOutgoingHalfOfAnOwnTransfer() = runBlocking {
        // ₹7,000 into a fund from one account, and ₹7,000 from nobody named into the other an hour later. No names are learned.
        alert(13, -7_000, "Indian Clearing Corporation Ltd", null, last4 = "4821", hour = 10); alert(13, 7_000, null, null, last4 = "0937", hour = 11)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
        assertEquals("Investment", rows().single { it.amountMinor < 0 }.categoryName)
        assertEquals(700_000L, db.homeDao().invested(listOf("2026-03")).first())
        assertEquals(listOf(700_000L), moneyIn("2026-03"))        // the credit is money in, not the fund purchase coming back
    }

    @Test fun payFromABrokerThatTheReaderCalledSalaryIsStillMoneyIn() = runBlocking {
        // Asha works at a broker. Her pay names only who paid it; the reader, which saw the whole email, called it salary.
        alert(1, 85_000, "ZERODHA BROKING LTD", "Salary")
        alert(9, 12_000, "ZERODHA BROKING LTD", "Other income")        // and she took ₹12,000 out of her own trading account
        rebuild()
        assertEquals("Salary", rows().single { it.amountMinor == 8_500_000L }.categoryName)
        assertNull(db.dao().txnNote(rows().single { it.amountMinor == 8_500_000L }.id).first())
        assertEquals("Investment", rows().single { it.amountMinor == 1_200_000L }.categoryName)
        assertEquals(listOf(8_500_000L), moneyIn("2026-03"))
    }

    @Test fun aCreditFromABrokerEveryMonthLikePayIsCountedAsMoneyInAndTheOwnerIsAsked() = runBlocking {
        // No reader gave a category. The same sum from a broker at the end of three months running comes like pay, not like a
        // holding sold; one more sum that fits no rhythm is still money back.
        for (d in listOf(LocalDate.of(2026, 1, 30), LocalDate.of(2026, 2, 27), LocalDate.of(2026, 3, 31))) alertOn(d, 85_000, "ZERODHA BROKING LTD")
        alertOn(mar(12), 20_000, "ZERODHA BROKING LTD")
        rebuild()
        val pay = rows().filter { it.amountMinor == 8_500_000L }
        assertEquals(3, pay.size)
        val waiting = app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).map { it.id }
        for (r in pay) {
            assertNotEquals("Investment", r.categoryName); assertTrue(r.id in waiting)
            assertEquals(Ingest.LIKE_PAY, db.dao().txnNote(r.id).first())
        }
        assertEquals("Investment", rows().single { it.amountMinor == 2_000_000L }.categoryName)
        assertEquals(List(3) { 8_500_000L }, moneyIn("2026-01", "2026-02", "2026-03"))
        // The owner says what it is, once, for the payer: the question and its note go.
        db.dao().decide(pay.first(), 8L)
        rebuild()
        for (r in rows().filter { it.amountMinor == 8_500_000L }) { assertEquals("Salary", r.categoryName); assertEquals("you", r.categorySource); assertNull(db.dao().txnNote(r.id).first()) }
        assertTrue(app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).isEmpty())
    }

    @Test fun aFundThatPaysOutEveryMonthIsStillMoneyBackFromInvestments() = runBlocking {
        // A systematic withdrawal comes like pay too, on one day each month for one sum, but the payer's own name says it is a
        // fund's money. And two months from a broker are not yet a rhythm.
        for (m in 1..3) { alertOn(LocalDate.of(2026, m, 5), 20_000, "Kaveri Mutual Fund"); alertOn(LocalDate.of(2026, m, 7), 15_000, "INDIAN CLEARING CORP") }
        alertOn(LocalDate.of(2026, 2, 10), 30_000, "Groww"); alertOn(mar(10), 30_000, "Groww")
        rebuild()
        assertEquals(setOf("Investment"), rows().map { it.categoryName }.toSet())
        assertEquals(emptyList<Long>(), moneyIn("2026-01", "2026-02", "2026-03"))
        assertTrue(app.passbook.ui.ReviewQueue.waiting(rows(), emptySet()).isEmpty())
    }

    @Test fun moneyFromAPersonOrABareShortNameIsNotTakenForAFundSold() = runBlocking {
        // "MF Reddy" is a person, and "Dhan" alone may be one: neither name says a fund or a broker paid.
        alert(5, 4_000, "MF Reddy", "Other income"); alert(6, 12_000, "Dhan", "Other income")
        alert(7, 3_000, "Mirae Asset MF Red A/c", "Other income")       // a fund's account for money back, written short
        rebuild()
        assertEquals("Other income", rows().single { it.amountMinor == 400_000L }.categoryName)
        assertEquals("Other income", rows().single { it.amountMinor == 1_200_000L }.categoryName)
        assertEquals("Investment", rows().single { it.amountMinor == 300_000L }.categoryName)
        assertEquals(listOf(400_000L, 1_200_000L), moneyIn("2026-03").sorted())
        for (r in rows().filter { it.categoryName == "Other income" }) assertNull(db.dao().txnNote(r.id).first())
    }

    @Test fun moneyBackFromASchemeNamedForDividendYieldIsNotADividend() = runBlocking {
        alert(8, 30_000, "UTI Dividend Yield Fund - UTI Mutual Fund", "Other income")
        alert(9, 350, "UTI Dividend Yield Fund IDCW - UTI Mutual Fund", "Other income")   // what the same scheme pays out is still income
        rebuild()
        val sold = rows().single { it.amountMinor == 3_000_000L }
        assertEquals("Investment", sold.categoryName); assertEquals(Ingest.MONEY_BACK, db.dao().txnNote(sold.id).first())
        assertEquals(listOf(35_000L), moneyIn("2026-03"))
    }

    @Test fun whatTheOwnerSaysAboutAPayerOfMoneyBackHoldsForEverySpellingOfIt() = runBlocking {
        alert(12, 9_000, "Groww", null); alert(14, 7_000, "Groww Invest Tech Pvt Ltd", null); alert(16, 2_000, "Kuvera", null)
        rebuild()
        assertEquals(setOf("Investment"), rows().map { it.categoryName }.toSet())
        db.dao().decide(rows().single { it.amountMinor == 900_000L }, 17L)        // the owner: what Groww pays is income
        rebuild()
        for (r in rows().filter { it.amountMinor != 200_000L }) {
            assertEquals(r.payee, "Other income", r.categoryName); assertEquals(r.payee, "you", r.categorySource); assertNull(r.payee, db.dao().txnNote(r.id).first())
        }
        // Another payer is still filed by the rule, with its note.
        val kuvera = rows().single { it.amountMinor == 200_000L }
        assertEquals("Investment", kuvera.categoryName); assertEquals(Ingest.MONEY_BACK, db.dao().txnNote(kuvera.id).first())
        assertEquals(listOf(700_000L, 900_000L), moneyIn("2026-03").sorted())
    }

    @Test fun whatTheOwnerSaysAboutAGroupsNameAloneSaysNothingOfItsFundHouse() = runBlocking {
        alert(12, 1_000, "HDFC", null); alert(14, 5_000, "HDFC Mutual Fund", null)
        rebuild()
        db.dao().decide(rows().single { it.amountMinor == 100_000L }, 17L)        // said of "HDFC", which no rule takes for a fund
        rebuild()
        assertEquals("Other income", rows().single { it.amountMinor == 100_000L }.categoryName)
        val fund = rows().single { it.amountMinor == 500_000L }
        assertEquals("Investment", fund.categoryName); assertEquals(Ingest.MONEY_BACK, db.dao().txnNote(fund.id).first())
    }

    @Test fun payFromABrokerKnownOnlyByTheMerchantTableIsMoneyInOnceItComesEveryMonth() = runBlocking {
        // One credit from a broker's company is taken for money out of the trading account, and says how to change that.
        alertOn(LocalDate.of(2026, 1, 30), 85_000, "HDFC Securities Ltd")
        rebuild()
        assertEquals("Investment", rows().single().categoryName); assertEquals(Ingest.MONEY_BACK, db.dao().txnNote(rows().single().id).first())
        // The same sum at the end of three months running comes like pay: it is money in, and the owner is asked.
        alertOn(LocalDate.of(2026, 2, 27), 85_000, "HDFC Securities Ltd"); alertOn(mar(31), 85_000, "HDFC Securities Ltd")
        rebuild()
        for (r in rows()) { assertNotEquals("Investment", r.categoryName); assertEquals(Ingest.LIKE_PAY, db.dao().txnNote(r.id).first()) }
        assertEquals(List(3) { 8_500_000L }, moneyIn("2026-01", "2026-02", "2026-03"))
    }

    private suspend fun transfers() = rows().filter { it.categoryId == Seed.OWN_TRANSFER || it.categoryName == "Card payment" }

    @Test fun aCardPurchaseAndAFriendRepayingTheSameAmountAreNotATransfer() = runBlocking {
        alert(15, -500, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card", hour = 13)   // lunch on the credit card
        alert(15, 500, "Ananya Iyer", "Other income", last4 = "4821", hour = 18)                // a friend pays back her half into the bank account
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
    }

    @Test fun aCardPurchaseIsNeverTheOutgoingSideOfATransfer() = runBlocking {
        alert(15, -500, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card", hour = 13)
        alert(15, 500, null, null, last4 = "4821", hour = 18)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
    }

    /** Five bank emails that greet the owner by name: enough for the ledger to learn who the owner is. */
    private suspend fun greetings() = db.dao().insertEmails(List(5) { Email(id = "g$it", sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Statement",
        receivedAt = at(1, 8 + it), body = "Dear Tarun Mohan Varma, your monthly summary is ready.", hasAttachment = false, kind = "other", amountMinor = null, accountLast4 = null) })

    @Test fun ownTransfersAreFoundWhereverTheMoneyShowsIt() = runBlocking {
        // Each case: what left (account, payee), what arrived (account, payee), whether the owner's names are known, and the answer.
        class Case(val name: String, val outPayee: String?, val inPayee: String?, val inLast4: String, val inKind: String, val namesKnown: Boolean, val paired: Boolean, val outLast4: String = "4821", val outKind: String = "bank")
        val cases = listOf(
            Case("bank to bank, credit says T M VARMA", null, "T M VARMA", "0937", "bank", true, true),
            Case("bank to bank, credit says TARUNMOHAN VARMA", null, "TARUNMOHAN VARMA", "0937", "bank", true, true),
            Case("bank to bank, credit says Tarun Mohan Varma", "Tarun Mohan Varma", "Tarun Mohan Varma", "0937", "bank", true, true),
            Case("card bill through CRED", "CRED Club", "CRED", "7788", "card", true, true),
            Case("card bill through Amazon Pay", "Amazon Pay", "AMAZON PAY", "7788", "card", true, true),
            Case("UPI to self, no names learned", "Tarun Mohan Varma", "Tarun Mohan Varma", "0937", "bank", false, true),
            Case("bank to bank, credit cut short to Tarun Moh", null, "Tarun Moh", "0937", "bank", true, true),
            Case("bank to bank, credit cut short to TARU", "beneficiary's account", "TARU", "0937", "bank", true, true),
            Case("card bill by the bank's own card payment, credit says MB", "CreditCard Payment XX 7788", "MB", "7788", "card", true, true),
            Case("debit names the other account's number", "*0937", "SOME BRANCH NAME", "0937", "bank", true, true),
            Case("a friend with a like-sounding name", null, "Mohini Mo", "0937", "bank", true, false),
            Case("a shop and a friend, names learned", "Swiggy", "AMIT KUMAR", "0937", "bank", true, false),
            // With no names learned the friend's name proves nothing, but the outgoing side is a known shop: a purchase is never a transfer.
            Case("a shop and a friend, no names learned", "Swiggy", "AMIT KUMAR", "0937", "bank", false, false),
            Case("a card purchase and a friend, no names learned", "Cafe Aroma", "AMIT KUMAR", "4821", "bank", false, false, outLast4 = "7788", outKind = "card"),
        )
        for (c in cases) {
            db.clearAllTables(); n = 0
            if (c.namesKnown) greetings()
            alert(15, -500, c.outPayee, null, last4 = c.outLast4, kind = c.outKind, hour = 13)
            alert(15, 500, c.inPayee, null, last4 = c.inLast4, kind = c.inKind, hour = 18)
            rebuild()
            assertEquals(c.name, if (c.paired) 2 else 0, transfers().size)
        }
    }

    @Test fun moneyFromANamedPersonIsNotTheOwnersTransfer() = runBlocking {
        greetings()                                             // the owner is known to be Tarun Mohan Varma, so Ananya is someone else
        alert(15, -500, null, null, last4 = "4821", hour = 13)
        alert(15, 500, "Ananya Iyer", null, last4 = "0937", hour = 18)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
    }

    @Test fun aPaymentToAShopIsNotTheOwnersTransfer() = runBlocking {
        alert(15, -500, "Swiggy", null, last4 = "4821", hour = 13)
        alert(15, 500, null, null, last4 = "0937", hour = 18)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
    }

    @Test fun aCardBillPaidFromTheBankIsACardPaymentOnBothSides() = runBlocking {
        alert(15, -12_000, null, null, last4 = "4821", hour = 13)
        alert(15, 12_000, null, null, last4 = "7788", kind = "card", hour = 14)
        rebuild()
        assertEquals(setOf("Card payment"), rows().map { it.categoryName }.toSet())
    }

    private fun line(day: Int, rupees: Long, text: String, n: Int) = Ingest.StatementLine(LocalDate.of(2026, 2, day), rupees * 100, text, null, null, "CARD", null, null, n)

    @Test fun aStatementWhoseTotalsDoNotAddUpKeepsItsRowsAndBalanceMarkedUnchecked() = runBlocking {
        // An owner whose only record of this card is a statement stored as not adding up: its money stays, and says it is unchecked.
        alert(10, -100, "Cafe Aroma", "Eating out")             // something on the bank account, so the ledger is not empty
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, balanced = false, rows = listOf(line(12, -2_499, "AMAZON PAY INDIA", 1)))))
        assertEquals(2, rows().size)
        val row = rows().single { it.amountMinor == -249_900L }
        assertEquals("From a statement that does not add up; this row is unchecked.", db.dao().txnNote(row.id).first())
        val card = db.dao().accounts().first().single { it.kind == "card" }
        assertEquals(-4_000_000L, card.balanceMinor); assertNull(card.reconciledTo)
        assertEquals("statement that does not add up", card.balanceSource)
    }

    @Test fun aCardBillIsStillRecognisedFromAStatementThatDoesNotAddUp() = runBlocking {
        alert(10, -40_000, "BillDesk", null, last4 = "4821")     // the bill, paid from the bank through a gateway, after the statement closed
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, balanced = false, rows = listOf(line(12, -2_499, "AMAZON PAY INDIA", 1)))))
        assertEquals("Card payment", rows().single { it.amountMinor == -4_000_000L }.categoryName)
    }

    @Test fun aStatementWithNoTotalsToCheckGivesAnUncheckedBalance() = runBlocking {
        alert(10, -100, "Cafe Aroma", "Eating out")
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, balanced = null, rows = listOf(line(12, -2_499, "AMAZON PAY INDIA", 1)))))
        assertEquals(2, rows().size)                            // each row was printed, so it is kept
        val card = db.dao().accounts().first().single { it.kind == "card" }
        assertEquals(-4_000_000L, card.balanceMinor); assertNull(card.reconciledTo)
        assertEquals("statement (not checked)", card.balanceSource)
    }

    @Test fun paymentsAfterABalanceEmailAreTakenOffThatBalance() = runBlocking {
        hdfc(on(LocalDate.of(2026, 11, 1), 9), "The available balance in your account ending XX4321 is Rs. INR 40,000.00 as of 01-NOV-26. The balance")
        hdfc(on(LocalDate.of(2026, 11, 2), 13), "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 02-11-26. UPI transaction reference no.: 630177419824. If you did not")
        hdfc(on(LocalDate.of(2026, 11, 3), 19), "Rs.640.00 is debited from your account ending 4321 towards VPA swiggy@icici (SWIGGY) on 03-11-26. UPI transaction reference no.: 630177419901. If you did not")
        rebuild()
        val a = db.dao().accounts().first().single()
        assertEquals(4_000_000L - 250_000L - 64_000L, a.balanceMinor)
        assertEquals("alert email plus 2 alerts since", a.balanceSource)
    }

    @Test fun aPaymentWhoseAlertArrivesAfterTheBalanceEmailIsNotTakenOffTwice() = runBlocking {
        // Paid at 08:50; the 09:00 balance already has it; the payment's own alert, which prints no time, arrives at 09:05.
        val d = LocalDate.of(2026, 11, 2)
        hdfc(d.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), "The available balance in your account ending XX4321 is Rs. INR 37,500.00 as of 02-NOV-26. The balance")
        hdfc(d.atTime(9, 5).atZone(zone).toInstant().toEpochMilli(), "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 02-11-26. UPI transaction reference no.: 630177419824. If you did not")
        rebuild()
        assertEquals(3_750_000L, db.dao().accounts().first().single().balanceMinor)
        // A payment the next day is after the balance, whenever its alert came.
        hdfc(on(d.plusDays(1), 19), "Rs.640.00 is debited from your account ending 4321 towards VPA swiggy@icici (SWIGGY) on 03-11-26. UPI transaction reference no.: 630177419901. If you did not")
        rebuild()
        val a = db.dao().accounts().first().single()
        assertEquals(3_750_000L - 64_000L, a.balanceMinor); assertEquals("alert email plus 1 alert since", a.balanceSource)
    }

    @Test fun aPaymentPrintedAsLaterThanTheBalanceEmailOnTheSameDayIsTakenOff() = runBlocking {
        // The balance email arrived at 09:00, so the balance is no later than that; a payment whose own alert prints 18:00 came after it.
        val d = LocalDate.of(2026, 11, 2)
        hdfc(d.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), "The available balance in your account ending XX4321 is Rs. INR 37,500.00 as of 02-NOV-26. The balance")
        val six = d.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        db.dao().insertEmails(listOf(Email(id = "late", sender = "alerts@hdfcbank.bank.in", senderName = "HDFC Bank", subject = "Alert", receivedAt = six + 60_000, body = "INR 900 was debited from your account at 18:00.", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading("late", "cloud", "txn", "HDFC Bank", "bank", "4321", -90_000, d.toString(), six, "Corner Depot", "Corner Depot", "UPI", null, "Groceries", source = "INR 900 Corner Depot")))
        rebuild()
        val a = db.dao().accounts().first().single()
        assertEquals(3_750_000L - 90_000L, a.balanceMinor); assertEquals("alert email plus 1 alert since", a.balanceSource)
    }

    @Test fun aBankDebitWhosePayeeIsACreditCardIsACardPaymentEvenWithNoCreditSeen() = runBlocking {
        // The card's own alerts were never emailed, so no credit matches; the payee's words still say what this is.
        alert(12, -32_039, "ICICI Bank Credit Card", "Card payment", mode = "OTHER")
        alert(14, -450, "Cafe Aroma", "Card payment")          // a vote alone, on a payee that says nothing of the kind
        rebuild()
        val byPayee = rows().associateBy { it.payee }
        assertEquals("Card payment", byPayee.getValue("ICICI Bank Credit Card").categoryName)
        assertTrue(byPayee.getValue("Cafe Aroma").categoryName != "Card payment")
    }

    @Test fun aRefusedPaymentReadBeforeTheCheckExistedIsLeftOut() = runBlocking {
        // Stored by an older version of the app, which took the cloud's word that this was a payment.
        alert(12, -1_500, "Amazon", "Shopping", body = "Dear Customer, your transaction of INR 1,500.00 on ICICI Bank Credit Card XX4821 at AMAZON on 12-03-2026 has been declined due to incorrect PIN.")
        rebuild()
        assertEquals(emptyList<TxnRow>(), rows())
    }

    @Test fun oneAlertStoredTwiceIsCountedOnce() = runBlocking {
        // The same alert read from two linked Gmail accounts: no reference, the same moment to the second.
        alert(7, -40, "Cafe Aroma", "Eating out", hour = 9); alert(7, -40, "Cafe Aroma", "Eating out", hour = 9)
        rebuild()
        assertEquals(1, rows().size)
    }

    @Test fun twoMetroFaresWithTheSameWordingOnOneDayAreBothCounted() = runBlocking {
        // Two ₹120 fares on one card, same merchant, same day: the bank prints no time and no reference, so the alerts read alike.
        val words = "Dear Customer, Rs.120.00 has been debited from your account XX4821 for DMRC on 07-03-26."
        alert(7, -120, "DMRC", "Transport", hour = 9, timed = false, body = words, source = words); alert(7, -120, "DMRC", "Transport", hour = 19, timed = false, body = words, source = words)
        rebuild()
        assertEquals(2, rows().size)                          // two emails in one mailbox are two payments; only a provably identical message is one
    }

    /** A cloud reading that names a reference, for an email that arrived on [received]. */
    private suspend fun referenced(received: LocalDate, hour: Int, day: LocalDate, rupees: Long, reference: String, source: String, mode: String = "UPI") {
        val id = "r${++n}"
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = on(received, hour), body = source, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", "bank", "4821", rupees * 100, day.toString(), null, "Meera K", "MEERA K", mode, reference, null, source = source)))
    }

    @Test fun onePaymentAnnouncedOnTheLastOfTheMonthAndAgainNextMorningIsCountedOnce() = runBlocking {
        val jul31 = LocalDate.of(2026, 7, 31); val aug1 = LocalDate.of(2026, 8, 1)
        referenced(jul31, 23, jul31, -2_500, "630177419824", "INR 2500.00 debited from A/c XX4821 to MEERA K. UPI Ref 630177419824")
        // The second email, read just after midnight, was dated by the reader from the day it arrived.
        referenced(aug1, 7, aug1, -2_500, "630177419824", "Reminder: INR 2500.00 debited from A/c XX4821 to MEERA K. UPI Ref 630177419824")
        rebuild()
        assertEquals(1, rows().size)
    }

    @Test fun twoEqualPaymentsOnOneDayAtDifferentTimesAreBothCounted() = runBlocking {
        alert(7, -40, "Cafe Aroma", "Eating out", hour = 9); alert(7, -40, "Cafe Aroma", "Eating out", hour = 17)
        rebuild()
        assertEquals(2, rows().size)
    }

    // An HDFC savings account (alerts from HDFC, ending 4321), an HDFC card and an ICICI card. Both cards' statements closed on
    // 1 March: HDFC's owing ₹5,000 and ICICI's owing ₹18,500, each due on 21 March.
    private val hdfcCard = cardStatement(5_000, last4 = "1111", institution = "HDFC Bank")
    private val iciciCard = cardStatement(18_500, last4 = "2222", institution = "ICICI Bank")
    private suspend fun cardBalances() = db.dao().accounts().first().filter { it.kind == "card" }.associate { it.name to it.balanceMinor }

    /** The Cards page as it is drawn on 15 March, from the ledger just built and [statements] (each due on 21 March), by card name. */
    private suspend fun cardsPage(statements: List<Ingest.Statement> = listOf(hdfcCard, iciciCard)): Map<String, app.passbook.ui.CardView> {
        val docs = statements.map { s -> app.passbook.statements.StatementDoc(s.docId, "e-${s.docId}", "statements@example.com", "Statement", "", s.receivedAt, null, app.passbook.statements.StatementDoc.READ,
            institution = s.institution, accountKind = "card", last4 = s.last4) }
        val facts = statements.associate { s -> s.docId to app.passbook.statements.CardFacts(null, -s.closingMinor!!, -s.closingMinor!! / 20, s.from, s.to, LocalDate.of(2026, 3, 21), s.to, null, null) }
        return app.passbook.ui.cardViews(db.dao().accounts().first(), rows(), docs, db.dao().paidInto().first(), LocalDate.of(2026, 3, 15), zone) { facts.getValue(it.id) }.associateBy { it.account.name }
    }

    @Test fun aCardBillPaidFromAnotherBanksAccountGoesToTheCardWhoseStatementItPaid() = runBlocking {
        // ICICI's ₹18,500 statement, paid from the HDFC savings account through CRED: the amount says which card it was.
        alert(10, -18_500, "CRED Club", null, last4 = "4321", sender = "alerts@hdfcbank.com")
        Ingest.rebuild(db.dao(), statements = listOf(hdfcCard, iciciCard))
        assertEquals(mapOf("HDFC Bank Card" to -500_000L, "ICICI Bank Card" to 0L), cardBalances())
        // The Cards page says the same: ICICI's statement is paid, and HDFC's ₹5,000 is still due.
        val page = cardsPage()
        assertEquals(app.passbook.ui.CardStanding.Paid, page.getValue("ICICI Bank Card").standing)
        assertEquals(1_850_000L, page.getValue("ICICI Bank Card").paidSinceMinor)
        assertEquals(app.passbook.ui.CardStanding.Due, page.getValue("HDFC Bank Card").standing)
        assertEquals(0L, page.getValue("HDFC Bank Card").paidSinceMinor)
    }

    @Test fun aCardBillWhosePayeeNamesAnotherBanksCardGoesToThatCard() = runBlocking {
        // ₹10,000 towards the ICICI card from the HDFC savings account. No statement total is ₹10,000, but the payee names the card.
        alert(10, -10_000, "ICICI Bank Credit Card", "Card payment", last4 = "4321", sender = "alerts@hdfcbank.com", mode = "OTHER")
        Ingest.rebuild(db.dao(), statements = listOf(hdfcCard, iciciCard))
        assertEquals(mapOf("HDFC Bank Card" to -500_000L, "ICICI Bank Card" to -850_000L), cardBalances())
        val page = cardsPage()
        assertEquals(1_000_000L, page.getValue("ICICI Bank Card").paidSinceMinor)
        assertEquals(0L, page.getValue("HDFC Bank Card").paidSinceMinor)
    }

    @Test fun aCardBillPaidThroughAGatewayWhoseCardCreditArrivesDaysLaterIsCountedOnce() = runBlocking {
        // The statement closed on 1 March owing ₹40,000. The bank paid it to BillDesk at 22:00 on the 10th; the card's own credit
        // arrived at 11:00 on the 13th, 61 hours later.
        alert(10, -40_000, "BillDesk", null, last4 = "4821", hour = 22)
        alert(13, 40_000, null, null, last4 = "7788", kind = "card", hour = 11)
        val bill = cardStatement(40_000)
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(mapOf("Axis Bank Card" to 0L), cardBalances())             // paid in full, once
        // Both sides are the card bill moving between the owner's accounts: the card's credit is not money coming in.
        for (r in rows()) { assertEquals("Card payment", r.categoryName); assertEquals("transfer", r.categoryKind) }
        assertEquals(4_000_000L, cardsPage(listOf(bill)).getValue("Axis Bank Card").paidSinceMinor)
    }

    @Test fun anEqualDebitAndCardCreditDaysApartArePairedOnlyWhenTheDebitIsKnownToBeACardBill() = runBlocking {
        // No statement total and no card in the payee: nothing says the ₹7,000 was a card bill, so a credit of ₹7,000 on the card
        // three days later is not taken to be its other side.
        alert(10, -7_000, "BillDesk", null, last4 = "4821", hour = 22)
        alert(13, 7_000, null, null, last4 = "7788", kind = "card", hour = 11)
        rebuild()
        assertEquals(emptyList<TxnRow>(), transfers())
        // A statement's total paid, and the card's credit six days later: too late to be sure it is that bill's.
        db.clearAllTables(); n = 0
        alert(10, -40_000, "BillDesk", null, last4 = "4821", hour = 22)
        alert(16, 40_000, null, null, last4 = "7788", kind = "card", hour = 23)
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000)))
        assertEquals(listOf(-4_000_000L), transfers().map { it.amountMinor })   // the debit is still the bill, by its amount; the credit is not paired
    }

    @Test fun aBalanceTheOwnerEntersIsUsedAndWhatIsReadLaterIsAddedOnTop() = runBlocking {
        alert(5, -500, "Cafe Aroma", "Eating out"); alert(20, -200, "Cafe Aroma", "Eating out")
        val said = Reconcile.Stated(at(10), 1_000_000)        // the owner's figure on the 10th: ₹10,000
        val r = Ingest.rebuild(db.dao(), stated = mapOf("Axis Bank|4821" to said))!!
        val a = db.dao().accounts().first().single()
        assertEquals(1_000_000L - 20_000L, a.balanceMinor)   // less the ₹200 paid on the 20th; the payment on the 5th is already in the figure
        assertTrue(a.balanceSource!!.startsWith("the balance you entered"))
        assertTrue(r.drifts.isEmpty())                        // nothing was known before, so there is no difference to report
    }

    // ---- The start day and the balance. The start day hides the payments before it; it never changes what an account holds. ----

    private fun mar(day: Int) = LocalDate.of(2026, 3, day)
    private fun nov(day: Int) = LocalDate.of(2026, 11, day)
    /** A statement of the Axis Bank account 4821 for the month ending on [to], closing at [closingRupees]. Its totals add up. */
    private fun bankStatement(closingRupees: Long, to: LocalDate, rows: List<Ingest.StatementLine> = emptyList()) =
        Ingest.Statement("b-$to", "Axis Bank", "bank", "4821", to.minusMonths(1).plusDays(1), to, closingRupees * 100, true, "statements@axisbank.com", on(to.plusDays(2)), "Bank statement", rows)
    private fun row(day: Int, rupees: Long, text: String, n: Int) = Ingest.StatementLine(mar(day), rupees * 100, text, null, null, "UPI", null, null, n)
    private suspend fun account(last4: String = "4821") = db.dao().accounts().first().single { it.masked == last4 }
    private fun dayOf(r: TxnRow) = java.time.Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
    private val hdfcBalance = "The available balance in your account ending XX4321 is Rs. INR %s as of %s. The balance"
    private val hdfcDebit = "Rs.%s is debited from your account ending 4321 towards VPA %s on %s. UPI transaction reference no.: %s. If you did not"

    @Test fun theBalanceIsTheStatementPlusEveryPaymentSinceWhateverTheStartDay() = runBlocking {
        // The statement closed on 5 March at ₹50,000. Since then ₹1,000 left on the 7th, ₹2,000 on the 9th and ₹500 on the 20th.
        alert(2, -300, "Cafe Aroma", "Eating out")              // before it closed, and listed on it
        alert(7, -1_000, "Corner Depot", "Groceries"); alert(9, -2_000, "Sri Lakshmi Silks", "Shopping"); alert(20, -500, "Cafe Aroma", "Eating out")
        val statement = bankStatement(50_000, mar(5), listOf(row(2, -300, "UPI/CAFE AROMA", 1)))
        val paid = mapOf(2 to -30_000L, 7 to -100_000L, 9 to -200_000L, 20 to -50_000L)
        // No start day; one before the statement closed; the day it closed; the day after; between the payments; after all of them.
        for (start in listOf(null, mar(1), mar(5), mar(6), mar(8), mar(15), mar(25))) {
            Ingest.rebuild(db.dao(), statements = listOf(statement), from = start)
            assertEquals("start $start", 5_000_000L - 100_000L - 200_000L - 50_000L, account().balanceMinor)
            assertEquals("start $start", paid.filterKeys { start == null || !mar(it).isBefore(start) }.values.sorted(), rows().map { it.amountMinor }.sorted())
        }
        // The account says where the figure comes from, and how much of that is not on show.
        Ingest.rebuild(db.dao(), statements = listOf(statement), from = mar(15))
        assertEquals("statement plus 3 alerts since, 2 of them before your start day", account().balanceSource)
        Ingest.rebuild(db.dao(), statements = listOf(statement), from = mar(25))
        assertEquals("statement plus 3 alerts since, all before your start day", account().balanceSource)
        Ingest.rebuild(db.dao(), statements = listOf(statement), from = mar(6))
        assertEquals("statement plus 3 alerts since", account().balanceSource)
    }

    // ---- A statement's last days. A payment made then can be posted after the statement closed, and is then not in its closing balance. ----

    @Test fun aPaymentOnAStatementsLastDayThatItDoesNotListIsTakenOffItsClosingBalance() = runBlocking {
        // The statement, which adds up, closed on 31 March at ₹50,000. ₹700 was paid late on the 31st and the bank posted it on
        // 1 April, so the statement has no row for it. ₹450 paid on the 30th and ₹90 early on the 31st are listed.
        alert(30, -450, "Cafe Aroma", "Eating out"); alert(31, -90, "Green Leaf", "Eating out", hour = 8); alert(31, -700, "Corner Depot", "Groceries", hour = 23)
        val march = bankStatement(50_000, mar(31), listOf(row(30, -450, "UPI/CAFE AROMA", 1), row(31, -90, "UPI/GREEN LEAF", 2)))
        Ingest.rebuild(db.dao(), statements = listOf(march))
        // The ledger counts the ₹700 as spent, as it always did; the balance now agrees with it.
        assertEquals(listOf(-70_000L, -45_000L, -9_000L), rows().map { it.amountMinor }.sorted())
        assertEquals(5_000_000L - 70_000L, account().balanceMinor)
        assertEquals("statement plus 1 alert from its last days that it does not list", account().balanceSource)
        assertEquals("No matching row in the Bank statement, so it is counted on top of that statement's closing balance, as a payment posted after it closed. It may instead have failed or been reversed.",
            db.dao().txnNote(rows().single { it.amountMinor == -70_000L }.id).first())
        // With a payment after the statement as well, and a start day that hides the one from the last day.
        alertOn(LocalDate.of(2026, 4, 3), -1_000, "Corner Depot", "Groceries")
        Ingest.rebuild(db.dao(), statements = listOf(march), from = LocalDate.of(2026, 4, 1))
        assertEquals(5_000_000L - 70_000L - 100_000L, account().balanceMinor)
        assertEquals("statement plus 1 alert from its last days that it does not list, before your start day, and 1 alert since", account().balanceSource)
        // April's statement lists it on the 1st: that statement's closing balance has it, and nothing is taken off twice.
        val april = Ingest.Statement("b-apr", "Axis Bank", "bank", "4821", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), 4_830_000, true, "statements@axisbank.com", on(LocalDate.of(2026, 5, 2)), "April statement",
            listOf(Ingest.StatementLine(LocalDate.of(2026, 4, 1), -70_000, "UPI/CORNER DEPOT", null, null, "UPI", null, null, 1), Ingest.StatementLine(LocalDate.of(2026, 4, 3), -100_000, "UPI/CORNER DEPOT", null, null, "UPI", null, null, 2)))
        Ingest.rebuild(db.dao(), statements = listOf(march, april))
        assertEquals(4_830_000L, account().balanceMinor); assertEquals("statement", account().balanceSource)
        assertTrue(rows().all { it.inStatement })
    }

    @Test fun aPaymentOnTheLastDayIsNotTakenOffTwiceOrOffAStatementThatProvesNothing() = runBlocking {
        // Listed on the statement's last day: its closing balance already has it.
        alert(31, -700, "Corner Depot", "Groceries", hour = 23)
        Ingest.rebuild(db.dao(), statements = listOf(bankStatement(50_000, mar(31), listOf(row(31, -700, "UPI/CORNER DEPOT", 1)))))
        assertEquals(5_000_000L, account().balanceMinor); assertEquals("statement", account().balanceSource)
        // Not listed, on a statement whose totals do not add up: a row may have been misread, so nothing says the payment is
        // not inside the closing balance, and it is not taken off a second time.
        val loose = Ingest.Statement("b-loose", "Axis Bank", "bank", "4821", mar(1), mar(31), 5_000_000, false, "statements@axisbank.com", on(LocalDate.of(2026, 4, 2)), "Bank statement", listOf(row(30, -450, "UPI/CAFE AROMA", 1)))
        Ingest.rebuild(db.dao(), statements = listOf(loose))
        assertEquals(5_000_000L, account().balanceMinor); assertEquals("statement that does not add up", account().balanceSource)
        // Not listed, and paid before the statement's period began: whatever became of it was settled before the opening balance.
        db.clearAllTables(); n = 0
        alertOn(LocalDate.of(2026, 2, 28), -700, "Corner Depot", "Groceries", hour = 23)
        Ingest.rebuild(db.dao(), statements = listOf(bankStatement(50_000, mar(31), listOf(row(30, -450, "UPI/CAFE AROMA", 1)))))
        assertEquals(5_000_000L, account().balanceMinor)
    }

    private fun cardRow(day: Int, rupees: Long, text: String, n: Int) = Ingest.StatementLine(mar(day), rupees * 100, text, null, null, "CARD", null, null, n)

    @Test fun whatIsOwedOnACardCountsItsLastDaysThatTheStatementDoesNotList() = runBlocking {
        // The card's statement closed on 5 March owing ₹40,000, and adds up. ₹900 was spent on the card on the 3rd and is listed.
        // ₹1,200 was spent on it late on the 5th and billed on the 6th. And ₹10,000 went to the card from the bank account on the
        // evening of the 4th: the card sent no alert, and the statement shows no such sum arriving, so it reached the card after it closed.
        alert(3, -900, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(5, -1_200, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card", hour = 22)
        alert(4, -10_000, "Axis Bank Credit Card", "Card payment", mode = "OTHER", hour = 21)
        val bill = cardStatement(40_000, to = mar(5), rows = listOf(cardRow(3, -900, "CORNER DEPOT", 1)))
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(mapOf("Axis Bank Card" to -4_000_000L - 120_000L + 1_000_000L), cardBalances())
        assertEquals("statement plus 1 alert from its last days that it does not list, less payments from your bank", account("7788").balanceSource)
    }

    @Test fun whatIsOwedOnACardIsDatedToTheNewestPaymentItCounts() = runBlocking {
        // The statement closed on 5 March owing ₹40,000. ₹1,500 was spent on the card on the 7th, and the bill was paid from the
        // bank account on the evening of the 9th; the card sent no alert for that. The bill is the newest thing in the figure.
        alert(7, -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(9, -40_000, "CRED Club", null, hour = 18)
        val bill = cardStatement(40_000, to = mar(5))
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(-150_000L, account("7788").balanceMinor); assertEquals(at(9, 18), account("7788").balanceAsOf)
        // With nothing spent on the card since, it is still dated to the bill, not to the day the statement closed.
        db.clearAllTables(); n = 0
        alert(9, -40_000, "CRED Club", null, hour = 18)
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(0L, account("7788").balanceMinor); assertEquals(at(9, 18), account("7788").balanceAsOf)
        // A purchase after the bill is newer than it, and a card nothing has touched since is dated to the end of its statement's last day.
        db.clearAllTables(); n = 0
        alert(9, -40_000, "CRED Club", null, hour = 18); alert(12, -700, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card")
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(at(12), account("7788").balanceAsOf)
        db.clearAllTables(); n = 0
        alert(2, -250, "Cafe Aroma", "Eating out")
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals(mar(6).atStartOfDay(zone).toInstant().toEpochMilli() - 1, account("7788").balanceAsOf)
    }

    @Test fun aCardBillPaidInAStatementsLastDaysIsNotTakenOffWhenTheStatementAlreadyHasIt() = runBlocking {
        // The statement lists ₹10,000 arriving two days after it left the bank, too far apart for the two to be paired: its
        // closing figure already has the payment.
        alert(3, -10_000, "Axis Bank Credit Card", "Card payment", mode = "OTHER", hour = 9)
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, to = mar(5), rows = listOf(cardRow(5, 10_000, "PAYMENT RECEIVED", 1)))))
        assertEquals(mapOf("Axis Bank Card" to -4_000_000L), cardBalances()); assertEquals("statement", account("7788").balanceSource)
        // Paid a week before the statement closed, and never shown on it: whatever became of that money, it did not reach this
        // card by the day the statement vouches for.
        db.clearAllTables(); n = 0
        alert(26, -10_000, "Axis Bank Credit Card", "Card payment", mode = "OTHER")
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, to = mar(31))))
        assertEquals(mapOf("Axis Bank Card" to -4_000_000L), cardBalances())
        // Paid on the last day of a statement that does not add up: nothing says what its closing figure holds.
        db.clearAllTables(); n = 0
        alert(5, -10_000, "Axis Bank Credit Card", "Card payment", mode = "OTHER"); alert(5, -1_200, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card")
        Ingest.rebuild(db.dao(), statements = listOf(cardStatement(40_000, to = mar(5), balanced = false)))
        assertEquals(mapOf("Axis Bank Card" to -4_000_000L), cardBalances()); assertEquals("statement that does not add up", account("7788").balanceSource)
    }

    @Test fun paymentsBetweenABalanceEmailAndTheStartDayAreStillTakenOffThatBalance() = runBlocking {
        hdfc(on(nov(1), 9), hdfcBalance.format("40,000.00", "01-NOV-26"))
        hdfc(on(nov(2), 13), hdfcDebit.format("2500.00", "******9@okbank (MEERA K)", "02-11-26", "630177419824"))
        hdfc(on(nov(3), 19), hdfcDebit.format("640.00", "swiggy@icici (SWIGGY)", "03-11-26", "630177419901"))
        hdfc(on(nov(12), 19), hdfcDebit.format("900.00", "cornerdepot@okbank (CORNER DEPOT)", "12-11-26", "630177420111"))
        // Before the balance email, the day of it, the day after, between the payments, and after every payment.
        for (start in listOf(null, LocalDate.of(2026, 10, 20), nov(1), nov(2), nov(3), nov(10), nov(20))) {
            rebuild(start)
            assertEquals("start $start", 4_000_000L - 250_000L - 64_000L - 90_000L, account("4321").balanceMinor)
        }
        rebuild(nov(10))
        assertEquals(listOf(-90_000L), rows().map { it.amountMinor })
        assertEquals("alert email plus 3 alerts since, 2 of them before your start day", account("4321").balanceSource)
    }

    @Test fun aPaymentPrintedAsLaterThanTheBalanceEmailIsTakenOffThoughTheStartDayIsTheNextMorning() = runBlocking {
        // The balance email came at 09:00 on the 2nd; a payment whose alert prints 18:00 that day came after it. The start day is the 3rd.
        hdfc(on(nov(2), 9), hdfcBalance.format("37,500.00", "02-NOV-26"))
        val six = on(nov(2), 18)
        db.dao().insertEmails(listOf(Email(id = "late", sender = "alerts@hdfcbank.bank.in", senderName = "HDFC Bank", subject = "Alert", receivedAt = six + 60_000, body = "INR 900 was debited from your account at 18:00.", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading("late", "cloud", "txn", "HDFC Bank", "bank", "4321", -90_000, nov(2).toString(), six, "Corner Depot", "Corner Depot", "UPI", null, "Groceries", source = "INR 900 Corner Depot")))
        rebuild(nov(3))
        assertEquals(3_750_000L - 90_000L, account("4321").balanceMinor)
        assertEquals(emptyList<TxnRow>(), rows())
    }

    @Test fun anAccountNoBankHasStatedABalanceForHasNoneWhateverTheStartDay() = runBlocking {
        alert(3, -100, "Cafe Aroma", "Eating out"); alert(20, -200, "Cafe Aroma", "Eating out")
        alert(4, -700, "Corner Depot", "Groceries", last4 = "0937")   // an account heard from only before the start day
        for (start in listOf(null, mar(1), mar(10), mar(25))) {
            rebuild(start)
            for (a in db.dao().accounts().first()) { assertNull("start $start", a.balanceMinor); assertNull("start $start", a.balanceSource) }
        }
        // A start day after every payment shows none of them: the ledger is built again, not left as the last rebuild made it.
        assertEquals(emptyList<TxnRow>(), rows()); assertEquals(emptyList<app.passbook.data.Account>(), db.dao().accounts().first())
        // An account with nothing to show (no payment from the start day on, no balance, no statement) is not listed.
        rebuild(mar(10))
        assertEquals(listOf("4821"), db.dao().accounts().first().map { it.masked })
        assertEquals(listOf(-20_000L), rows().map { it.amountMinor })
    }

    @Test fun whatIsOwedOnACardCountsSpendingAndBillPaymentsBeforeTheStartDay() = runBlocking {
        // The card's statement closed on 5 March owing ₹40,000. ₹1,500 was spent on it on the 7th, the bill was paid from the bank
        // account through CRED on the 9th (the card sent no alert of its own for that), and ₹700 was spent on the 20th.
        alert(2, -250, "Cafe Aroma", "Eating out")              // bank mail from before the statement closed
        alert(7, -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(9, -40_000, "CRED Club", null)
        alert(20, -700, "Cafe Aroma", "Eating out", last4 = "7788", kind = "card")
        val bill = cardStatement(40_000, to = mar(5))
        for (start in listOf(null, mar(1), mar(5), mar(6), mar(8), mar(15), mar(25))) {
            Ingest.rebuild(db.dao(), statements = listOf(bill), from = start)
            assertEquals("start $start", mapOf("Axis Bank Card" to -150_000L - 70_000L), cardBalances())
        }
        Ingest.rebuild(db.dao(), statements = listOf(bill), from = mar(15))
        assertEquals(listOf(-70_000L), rows().map { it.amountMinor })
        assertEquals("statement plus 2 alerts since, 1 of them before your start day, less payments from your bank", account("7788").balanceSource)
    }

    @Test fun aBalanceTheOwnerEnteredStillTakesOffPaymentsBeforeTheStartDay() = runBlocking {
        alert(5, -500, "Cafe Aroma", "Eating out"); alert(12, -200, "Cafe Aroma", "Eating out"); alert(20, -300, "Corner Depot", "Groceries")
        val said = Reconcile.Stated(at(10), 1_000_000)          // the owner's figure on the 10th: ₹10,000
        for (start in listOf(null, mar(1), mar(10), mar(11), mar(15), mar(25))) {
            Ingest.rebuild(db.dao(), stated = mapOf("Axis Bank|4821" to said), from = start)
            assertEquals("start $start", 1_000_000L - 20_000L - 30_000L, account().balanceMinor)
        }
    }

    @Test fun theStartDayOnlyHidesPaymentsAndNeverChangesWhatTheRestAre() = runBlocking {
        // A place two readers call eating out and one calls shopping; and ₹7,000 that left one of the owner's accounts late on the
        // 9th and reached the other early on the 10th.
        alert(3, -450, "Hill Top", "Eating out"); alert(12, -900, "Hill Top", "Eating out"); alert(20, -300, "Hill Top", "Shopping")
        alert(9, -7_000, null, null, last4 = "4821", hour = 22); alert(10, 7_000, null, null, last4 = "0937", hour = 1)
        alert(11, -120, "Green Leaf", "Eating out")
        rebuild()
        val everything = rows(); val held = db.dao().accounts().first()
        rebuild(mar(10))
        // Every row from the 10th on is exactly what it was with no start day: the same id, name, category and reason for it.
        assertEquals(everything.filter { !dayOf(it).isBefore(mar(10)) }, rows())
        assertEquals(held, db.dao().accounts().first())
        // So the credit on the 10th is still the other half of the owner's own transfer, not money in.
        assertEquals(Seed.OWN_TRANSFER, rows().single { it.amountMinor > 0 }.categoryId)
        assertEquals(setOf("Eating out"), rows().filter { it.payee == "Hill Top" }.map { it.categoryName }.toSet())
    }

    @Test fun aRefundOfAPaymentBeforeTheStartDayIsNotMoneyInAndLowersNoSpending() = runBlocking {
        alert(6, -1_299, "Corner Depot", "Shopping"); alert(14, 1_299, "Corner Depot", "Other income"); alert(16, -400, "Corner Depot", "Shopping")
        rebuild(mar(10))
        val back = rows().single { it.amountMinor > 0 }
        // Still known to be that payment's refund. The payment is not on show, so the refund stays in its own month under Refund.
        assertEquals("Refund", back.categoryName); assertEquals("refund", back.categorySource); assertEquals("2026-03", back.cashflowMonth)
        assertEquals(listOf(-40_000L), db.homeDao().flowRows(listOf("2026-03")).first().filter { !it.unmatchedRefund }.map { it.amountMinor })
        assertEquals(40_000L, db.homeDao().spend(listOf("2026-03")).first())   // the ₹400 spent there since is not lowered by it
    }

    @Test fun twoBalanceEmailsEitherSideOfTheStartDayDoNotLookLikeMoneyGoneMissing() = runBlocking {
        hdfc(on(nov(1), 9), hdfcBalance.format("40,000.00", "01-NOV-26"))
        hdfc(on(nov(2), 13), hdfcDebit.format("2500.00", "******9@okbank (MEERA K)", "02-11-26", "630177419824"))
        hdfc(on(nov(12), 9), hdfcBalance.format("37,500.00", "12-NOV-26"))
        val r = rebuild(nov(10))!!
        assertEquals(emptyMap<String, List<Reconcile.Drift>>(), r.drifts)   // the ₹2,500 between them was read; it is only not on show
        assertEquals(3_750_000L, account("4321").balanceMinor)
        assertEquals(0, r.transactions)
    }

    @Test fun aPaymentTheStatementDatesTheDayBeforeTheStartDayIsStillConfirmedByIt() = runBlocking {
        // Paid late on the 9th. The bank's alert came after midnight and was read as the 10th, the start day; the statement, which
        // adds up, lists the payment on the 9th. It also lists ₹100 on the 5th, which is before the start day and stays hidden.
        alert(10, -450, "Cafe Aroma", "Eating out", hour = 0)
        val statement = bankStatement(50_000, mar(31), listOf(row(5, -100, "UPI/GREEN LEAF", 1), row(9, -450, "UPI/CAFE AROMA", 2), row(20, -800, "UPI/CORNER DEPOT", 3)))
        val r = Ingest.rebuild(db.dao(), statements = listOf(statement), from = mar(10))!!
        val all = db.dao().everyTxn().first()
        assertEquals(listOf(-80_000L, -45_000L), all.map { it.amountMinor })
        assertTrue(all.none { it.excluded }); assertTrue(all.all { it.inStatement })   // not "not in your bank's statement"
        assertEquals(1, r.matched[statement.docId]); assertEquals(1, r.added[statement.docId]); assertEquals(2, r.transactions)
        assertEquals(5_000_000L, account().balanceMinor)
    }

    @Test fun anAccountSaysSoWhenMailBetweenItsStatementAndTheStartDayWasNeverRead() = runBlocking {
        // A first sync with the start day on 1 March: no mail before it was fetched. The card's statement closed on 24 February
        // and was emailed on 2 March, so what was spent on the card from the 25th to the 28th is not known.
        alert(1, -100, "Cafe Aroma", "Eating out"); alert(3, -700, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        val bill = cardStatement(40_000, to = LocalDate.of(2026, 2, 24), received = on(mar(2)))
        val r = Ingest.rebuild(db.dao(), statements = listOf(bill), from = mar(1))!!
        val card = account("7788")
        assertEquals(-4_000_000L - 70_000L, card.balanceMinor)
        assertEquals("statement plus 1 alert since. No mail from 25 Feb to 28 Feb has been read, so payments on those days are not in this figure", card.balanceSource)
        assertEquals(mapOf("Axis Bank Card|7788" to (LocalDate.of(2026, 2, 25) to LocalDate.of(2026, 2, 28))), r.unread)
        // A start day on the day after the statement closed leaves no day unread, and nothing to say.
        val whole = Ingest.rebuild(db.dao(), statements = listOf(bill), from = LocalDate.of(2026, 2, 25))!!
        assertEquals("statement plus 1 alert since", account("7788").balanceSource); assertEquals(emptyMap<String, Pair<LocalDate, LocalDate>>(), whole.unread)
        // Nor does no start day at all: how far back mail was read is then not known here.
        Ingest.rebuild(db.dao(), statements = listOf(bill))
        assertEquals("statement plus 1 alert since", account("7788").balanceSource)
    }

    @Test fun mailFetchedFromBeforeItsFirstEmailLeavesNoDayUnreadWhenTheStartDayIsMovedLater() = runBlocking {
        // The fetch covered everything from 1 March, and the first email of those days came on the 3rd. The card's statement
        // closed on 28 February. The owner then moves the start day to the 20th.
        alert(3, -100, "Cafe Aroma", "Eating out"); alert(22, -700, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        val bill = cardStatement(40_000, to = LocalDate.of(2026, 2, 28), received = on(mar(4)))
        val r = Ingest.rebuild(db.dao(), statements = listOf(bill), from = mar(20), mailFrom = mar(1))!!
        // No mail came on the 1st or the 2nd, but mail of those days was fetched: there is no day the balance knows nothing of.
        assertEquals("statement plus 1 alert since", account("7788").balanceSource)
        assertEquals(emptyMap<String, Pair<LocalDate, LocalDate>>(), r.unread)
    }

    @Test fun aStartDayMovedBackBeforeTheOlderMailIsFetchedStillSaysWhichDaysWereNotRead() = runBlocking {
        // Mail was fetched from 10 March on, and the card's statement closed on 24 February.
        alert(10, -100, "Cafe Aroma", "Eating out"); alert(12, -700, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        val bill = cardStatement(40_000, to = LocalDate.of(2026, 2, 24), received = on(mar(11)))
        val unread = mapOf("Axis Bank Card|7788" to (LocalDate.of(2026, 2, 25) to mar(9)))
        val said = "statement plus 1 alert since. No mail from 25 Feb to 9 Mar has been read, so payments on those days are not in this figure"
        assertEquals(unread, Ingest.rebuild(db.dao(), statements = listOf(bill), from = mar(10), mailFrom = mar(10))!!.unread)
        // The owner moves the start day back to 1 February, and the ledger is rebuilt before any older mail has been fetched.
        assertEquals(unread, Ingest.rebuild(db.dao(), statements = listOf(bill), from = LocalDate.of(2026, 2, 1), mailFrom = mar(10))!!.unread)
        assertEquals(said, account("7788").balanceSource)
        // With no start day at all the same is true and is said, now that the day mail was read from is known.
        assertEquals(unread, Ingest.rebuild(db.dao(), statements = listOf(bill), mailFrom = mar(10))!!.unread)
        assertEquals(said, account("7788").balanceSource)
        // Once the fetch from 1 February has completed, every day since the statement closed has been read.
        assertEquals(emptyMap<String, Pair<LocalDate, LocalDate>>(), Ingest.rebuild(db.dao(), statements = listOf(bill), from = LocalDate.of(2026, 2, 1), mailFrom = LocalDate.of(2026, 2, 1))!!.unread)
        assertEquals("statement plus 1 alert since", account("7788").balanceSource)
    }
}

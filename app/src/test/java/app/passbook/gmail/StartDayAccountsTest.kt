package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Account
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDb
import app.passbook.data.TxnRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * The owner's start day and the accounts the ledger lists. An account heard from only in mail before the start day is not listed,
 * and must not stop the one account the owner does see from being "the only account" of its bank, or "the only card".
 * Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StartDayAccountsTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun feb(day: Int) = LocalDate.of(2026, 2, day)
    private fun mar(day: Int) = LocalDate.of(2026, 3, day)
    private fun on(date: LocalDate, hour: Int = 10) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    private val start = mar(10)

    /** One alert email and what a reader made of it. A negative [rupees] is money out; an empty [last4] is an alert that names no account. */
    private suspend fun alert(date: LocalDate, rupees: Long, payee: String?, category: String? = null, last4: String = "4821", hour: Int = 10, sender: String = "alerts@axisbank.com",
                              kind: String = "bank", mode: String = "UPI", source: String = "INR ${kotlin.math.abs(rupees)} $payee") {
        val id = "m${++n}"
        db.dao().insertEmails(listOf(Email(id = id, sender = sender, senderName = "Bank", subject = "Alert", receivedAt = on(date, hour),
            body = "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Bank", kind, last4, rupees * 100, date.toString(), on(date, hour), payee, payee, mode, null, category, source = source)))
    }
    /** A purchase on the debit card ending 5544: the bank words it as a card's, and it spends from the bank account. */
    private suspend fun debitCardSpend(date: LocalDate, rupees: Long, payee: String, category: String) =
        alert(date, -rupees, payee, category, last4 = "5544", kind = "card", mode = "CARD", source = "INR $rupees spent on your Axis Bank Debit Card ending 5544 at $payee")

    /** HDFC Bank's own email stating what an account holds, read by the exact rules as the app reads it. */
    private suspend fun balanceEmail(date: LocalDate, last4: String, rupees: String, asOf: String) {
        val e = Email(id = "h${++n}", sender = "alerts@hdfcbank.bank.in", senderName = "HDFC Bank", subject = "Alert", receivedAt = on(date, 9),
            body = "The available balance in your account ending XX$last4 is Rs. INR $rupees as of $asOf. The balance", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
    }

    private fun row(date: LocalDate, rupees: Long, text: String, n: Int) = Ingest.StatementLine(date, rupees * 100, text, null, null, "UPI", null, null, n)
    /** A statement of an Axis Bank account for the month ending on [to], whose totals add up. An empty [last4] is one that prints no account number. */
    private fun bankStatement(closingRupees: Long, to: LocalDate, last4: String = "4821", rows: List<Ingest.StatementLine> = emptyList()) =
        Ingest.Statement("b-$last4-$to", "Axis Bank", "bank", last4, to.minusMonths(1).plusDays(1), to, closingRupees * 100, true, "statements@axisbank.com", on(to.plusDays(2)), "Bank statement", rows)
    private fun cardStatement(owedRupees: Long, to: LocalDate, last4: String = "7788", institution: String = "Axis Bank") =
        Ingest.Statement("c-$last4-$to", institution, "card", last4, to.minusMonths(1).plusDays(1), to, -owedRupees * 100, true, "cc.statements@axisbank.com", on(to.plusDays(2)), "Card statement", emptyList())

    private suspend fun rows(): List<TxnRow> = db.dao().allTxns().first()
    private suspend fun accounts(): List<Account> = db.dao().accounts().first()
    private suspend fun listed() = accounts().map { "${it.name}|${it.masked}" }
    /** Each row as "account number, rupees". */
    private suspend fun placed() = rows().map { "${it.masked} ${it.amountMinor / 100}" }.sorted()
    private suspend fun rebuild(from: LocalDate? = start, statements: List<Ingest.Statement> = emptyList(), stated: Map<String, Reconcile.Stated> = emptyMap()) =
        Ingest.rebuild(db.dao(), statements = statements, from = from, stated = stated)

    /** A second Axis Bank account, 0937, last heard from in February: before the start day, so the ledger does not list it. */
    private suspend fun anAccountSeenOnlyBeforeTheStartDay() = alert(feb(2), -700, "Green Leaf", "Eating out", last4 = "0937")

    @Test fun anAlertThatNamesNoAccountGoesToTheOneAccountTheLedgerLists() = runBlocking {
        anAccountSeenOnlyBeforeTheStartDay()
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), -900, "Corner Depot", "Groceries", last4 = "")
        rebuild()
        assertEquals(listOf("Axis Bank|4821"), listed())
        assertEquals(listOf("4821 -450", "4821 -900"), placed())
    }

    @Test fun aDebitCardSpendLandsOnTheOneBankAccountTheLedgerLists() = runBlocking {
        anAccountSeenOnlyBeforeTheStartDay()
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        debitCardSpend(mar(14), 2_000, "Corner Depot", "Groceries")
        rebuild(statements = listOf(bankStatement(50_000, mar(9))))
        // No "Axis Bank Card" account made up from the debit card's digits, and the bank balance has the purchase.
        assertEquals(listOf("Axis Bank|4821"), listed())
        assertEquals(listOf("4821 -2000", "4821 -450"), placed())
        assertEquals(5_000_000L - 45_000L - 200_000L, accounts().single().balanceMinor)
        assertEquals("statement plus 2 alerts since", accounts().single().balanceSource)
    }

    @Test fun aStatementThatPrintsNoAccountNumberGoesToTheOneAccountTheLedgerLists() = runBlocking {
        anAccountSeenOnlyBeforeTheStartDay()
        alert(mar(12), -450, "Cafe Aroma", "Eating out"); alert(mar(20), -300, "Corner Depot", "Groceries")
        rebuild(statements = listOf(bankStatement(50_000, mar(15), last4 = "", rows = listOf(row(mar(12), -450, "UPI/CAFE AROMA", 1)))))
        // The statement's row is the ₹450 the alert announced, not a second payment on an account of its own.
        assertEquals(listOf("Axis Bank|4821"), listed())
        assertEquals(listOf("4821 -300", "4821 -450"), placed())
        assertEquals(75_000L, db.homeDao().spend(listOf("2026-03")).first())
        assertEquals(5_000_000L - 30_000L, accounts().single().balanceMinor)
    }

    @Test fun aCardBillPaidThroughAnAppFromAnotherBankGoesToTheOneCardTheLedgerLists() = runBlocking {
        // An ICICI card last used in February. The Axis card's statement closed on 5 March owing ₹40,000; ₹1,500 was spent on it
        // on the 12th, and ₹25,000 went to it from the HDFC account through CRED on the 14th. The card sent no alert for that.
        alert(feb(2), -700, "Green Leaf", "Eating out", last4 = "2222", kind = "card", sender = "alerts@icicibank.com")
        alert(mar(12), -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(mar(14), -25_000, "CRED Club", null, last4 = "4321", sender = "alerts@hdfcbank.com")
        rebuild(statements = listOf(cardStatement(40_000, mar(5))))
        assertEquals(listOf("Axis Bank Card|7788", "HDFC Bank|4321"), listed())
        val bill = rows().single { it.amountMinor == -2_500_000L }
        assertEquals("Card payment", bill.categoryName)
        assertEquals(listOf(bill.id to "Axis Bank Card|7788"), db.dao().paidInto().first().map { it.txnId to it.card })
        val card = accounts().single { it.kind == "card" }
        assertEquals(-4_000_000L - 150_000L + 2_500_000L, card.balanceMinor)
        assertEquals("statement plus 1 alert since, less payments from your bank", card.balanceSource)
    }

    @Test fun aBalanceTheOwnerEnteredAgainstAShorterNumberGoesToTheOneAccountTheLedgerLists() = runBlocking {
        // Two Axis accounts whose numbers end alike. The owner typed a balance in when the account was shown as "372".
        alert(feb(2), -700, "Green Leaf", "Eating out", last4 = "1372")
        alert(mar(12), -450, "Cafe Aroma", "Eating out", last4 = "9372")
        rebuild(stated = mapOf("Axis Bank|372" to Reconcile.Stated(on(mar(11)), 1_000_000)))
        assertEquals(listOf("Axis Bank|9372"), listed())
        assertEquals(1_000_000L - 45_000L, accounts().single().balanceMinor)
    }

    @Test fun withNoStartDayAnAccountOfTheSameBankStillLeavesEachOfTheseUndecided() = runBlocking {
        // The same mail with no start day: both Axis accounts are listed, so nothing says which one a nameless alert, a debit
        // card or a statement with no number belongs to, exactly as before.
        anAccountSeenOnlyBeforeTheStartDay()
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), -900, "Corner Depot", "Groceries", last4 = "")
        debitCardSpend(mar(16), 2_000, "Corner Depot", "Groceries")
        rebuild(from = null, statements = listOf(bankStatement(50_000, mar(15), last4 = "", rows = listOf(row(mar(12), -450, "UPI/CAFE AROMA", 1)))))
        assertEquals(listOf("Axis Bank|0937", "Axis Bank|4821", "Axis Bank Card|5544", "Axis Bank|····"), listed())
        assertEquals(listOf("0937 -700", "4821 -450", "5544 -2000", "···· -450"), placed())
        // And the two cards: a bill paid through an app from another bank is given to neither.
        db.clearAllTables(); n = 0
        alert(feb(2), -700, "Green Leaf", "Eating out", last4 = "2222", kind = "card", sender = "alerts@icicibank.com")
        alert(mar(12), -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(mar(14), -25_000, "CRED Club", null, last4 = "4321", sender = "alerts@hdfcbank.com")
        rebuild(from = null, statements = listOf(cardStatement(40_000, mar(5))))
        assertEquals(emptyList<Any>(), db.dao().paidInto().first())
        assertEquals(-4_000_000L - 150_000L, accounts().single { it.masked == "7788" }.balanceMinor)
    }

    @Test fun twoAccountsOfOneBankThatAreBothListedStillLeaveAnAlertThatNamesNeitherUnassigned() = runBlocking {
        alert(mar(11), -700, "Green Leaf", "Eating out", last4 = "0937")
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), -900, "Corner Depot", "Groceries", last4 = "")
        debitCardSpend(mar(16), 2_000, "Corner Depot", "Groceries")
        rebuild()
        assertEquals(listOf("0937 -700", "4821 -450", "5544 -2000"), placed())
        // An account the ledger lists for its statement alone, or for a balance its bank stated before the start day, counts as well.
        db.clearAllTables(); n = 0
        anAccountSeenOnlyBeforeTheStartDay()
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), -900, "Corner Depot", "Groceries", last4 = "")
        rebuild(statements = listOf(bankStatement(20_000, feb(28), last4 = "0937")))
        assertEquals(listOf("Axis Bank|0937", "Axis Bank|4821"), listed())
        assertEquals(listOf("4821 -450"), placed())
        db.clearAllTables(); n = 0
        alert(feb(1), -700, "Green Leaf", "Eating out", last4 = "0937", sender = "alerts@hdfcbank.com")
        balanceEmail(feb(2), "0937", "40,000.00", "02-FEB-26")
        alert(mar(12), -450, "Cafe Aroma", "Eating out", last4 = "4321", sender = "alerts@hdfcbank.com")
        alert(mar(14), -900, "Corner Depot", "Groceries", last4 = "", sender = "alerts@hdfcbank.com")
        rebuild()
        assertEquals(listOf("HDFC Bank|0937", "HDFC Bank|4321"), listed())
        assertEquals(listOf("4321 -450"), placed())
    }

    @Test fun whereTheLedgerListsNoAccountOfTheBankTheOnlyOneThereIsStillTakesThePayment() = runBlocking {
        // The one Axis account was last named in February. A debit card purchase and a nameless alert after the start day are
        // still its own, and bring it back onto the page.
        anAccountSeenOnlyBeforeTheStartDay()
        debitCardSpend(mar(14), 2_000, "Corner Depot", "Groceries")
        alert(mar(15), -900, "Corner Depot", "Groceries", last4 = "")
        rebuild()
        assertEquals(listOf("Axis Bank|0937"), listed())
        assertEquals(listOf("0937 -2000", "0937 -900"), placed())
    }

    @Test fun aCardBillWhosePayeeNamesACardSeenOnlyBeforeTheStartDayStillGoesToThatCard() = runBlocking {
        // The payee says which bank's card was paid. That card is not listed, but it is the only ICICI card there is: the bill is
        // not handed to the Axis card for being the only one on the page.
        alert(feb(2), -700, "Green Leaf", "Eating out", last4 = "2222", kind = "card", sender = "alerts@icicibank.com")
        alert(mar(12), -1_500, "Corner Depot", "Groceries", last4 = "7788", kind = "card")
        alert(mar(14), -10_000, "ICICI Bank Credit Card", "Card payment", last4 = "4321", sender = "alerts@hdfcbank.com", mode = "OTHER")
        rebuild()
        assertEquals(listOf("ICICI Bank Card|2222"), db.dao().paidInto().first().map { it.card })
        assertEquals(listOf("ICICI Bank Card|2222", "Axis Bank Card|7788", "HDFC Bank|4321"), listed())
        assertNull(accounts().single { it.masked == "7788" }.balanceMinor)
    }

    /** Each listed account's number (its id), which a goal kept against the account points at. */
    private suspend fun numbers() = accounts().associate { "${it.name}|${it.masked}" to it.id }
    private suspend fun twoAccountsHeardFromSinceTheStartDay() {
        alert(mar(12), -450, "Cafe Aroma", "Eating out")
        alert(mar(13), -900, "Corner Depot", "Groceries", last4 = "4321", sender = "alerts@hdfcbank.bank.in")
    }

    @Test fun anAccountTheLedgerDoesNotListTakesNoNumberFromTheOnesItDoes() = runBlocking {
        twoAccountsHeardFromSinceTheStartDay()
        val bill = cardStatement(12_000, mar(5))
        rebuild(statements = listOf(bill))
        val was = numbers()
        assertEquals(mapOf("Axis Bank|4821" to 1L, "HDFC Bank|4321" to 2L, "Axis Bank Card|7788" to 3L), was)
        // Mail from an account last used before the start day is older than all of that, so the account is found first. It is not listed.
        anAccountSeenOnlyBeforeTheStartDay()
        rebuild(statements = listOf(bill))
        assertEquals(was, numbers())
        assertEquals(listOf("4321 -900", "4821 -450"), placed())   // and each payment is still on its own account
    }

    @Test fun theAccountsListedAreNumberedInTheOrderTheyAreWithNoStartDay() = runBlocking {
        // The HDFC account's February mail is the oldest there is. It is before the start day, and the account is listed for what
        // came since: it is first with a start day as it is without one, so choosing a day moves no account that stays listed.
        alert(feb(3), -200, "Green Leaf", "Eating out", last4 = "4321", sender = "alerts@hdfcbank.bank.in")
        twoAccountsHeardFromSinceTheStartDay()
        rebuild(from = null)
        val was = numbers()
        assertEquals(mapOf("HDFC Bank|4321" to 1L, "Axis Bank|4821" to 2L), was)
        rebuild()
        assertEquals(was, numbers())
        assertEquals(listOf("4321 -900", "4821 -450"), placed())
    }

    @Test fun withNoStartDayEveryAccountIsNumberedInTheOrderItsMailCame() = runBlocking {
        anAccountSeenOnlyBeforeTheStartDay(); twoAccountsHeardFromSinceTheStartDay()
        rebuild(from = null)
        assertEquals(mapOf("Axis Bank|0937" to 1L, "Axis Bank|4821" to 2L, "HDFC Bank|4321" to 3L), numbers())
        assertEquals(listOf("0937 -700", "4321 -900", "4821 -450"), placed())
    }
}

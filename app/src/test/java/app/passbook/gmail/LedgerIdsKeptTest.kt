package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.ai.Extracted
import app.passbook.ai.Verify
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * A transaction's id is made from its account, moment and amount, and the owner's notes, tags and one-off choices hang off it.
 * Settling a model's reading against the exact rules must not move any of them. [before] was printed by this same ledger built
 * with the app as it was before rules and models were first settled (1e72cb3^): every one of those ids must still be there.
 * Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LedgerIdsKeptTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun on(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun nov(day: Int) = LocalDate.of(2026, 11, day)

    /** An email and what the cloud said of it, stored as the reading pipeline stores it. */
    private suspend fun cloud(sender: String, received: Long, body: String, said: Extracted) {
        val e = Email("c${++n}", sender, "Bank", "Alert", received, body, false, "candidate", null, null)
        db.dao().insertEmails(listOf(e))
        val r = Verify.toReading(said, e, "cloud")!!
        db.dao().insertReadings(listOf(r.copy(agreesWithRules = Verify.agree(r, Verify.fromRules(e)))))
    }
    /** An alert the exact rules know nothing of (the end-to-end fixtures' plain wording), read by the cloud. */
    private suspend fun plain(day: Int, rupees: Long, payee: String, category: String?, hour: Int) {
        val e = Email("p${++n}", "alerts@axisbank.com", "Axis Bank", "Alert", on(nov(day), hour), "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.", false, "candidate", null, null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(EmailReading(e.id, "cloud", "txn", "Axis Bank", "bank", "4821", rupees * 100, nov(day).toString(), on(nov(day), hour), payee, payee, "UPI", null, category, source = "INR ${kotlin.math.abs(rupees)} $payee")))
    }

    private suspend fun fixture() {
        // HDFC UPI debit: no time printed; the cloud gave one anyway, and the ledger has always used it.
        cloud("alerts@hdfcbank.bank.in", on(nov(10), 13), "Rs.2500.00 is debited from your account ending 4321 towards VPA ******9@okbank (MEERA K) on 10-11-26. UPI transaction reference no.: 630177419824. If you did not",
            Extracted("transaction", direction = "out", amount = "2500.00", last4 = "4321", institution = "HDFC Bank", date = "2026-11-10", time = "14:05", payee = "Meera K", payeeRaw = "MEERA K", mode = "UPI", category = "People"))
        // HDFC UPI credit made late on the 11th, read just after midnight: the cloud took the arrival day.
        cloud("alerts@hdfcbank.bank.in", on(nov(12), 0, 20), "Rs.1200.00 has been successfully credited to your HDFC Bank account ending in 4321. Transaction Details: a. Date: 11-11-26 b. Sender: RAVI S (VPA: ravi@okaxis) c. UPI Reference No.: 631512345678. Thank you",
            Extracted("transaction", direction = "in", amount = "1200.00", last4 = "4321", institution = "HDFC Bank", date = "2026-11-12", payee = "Ravi S", payeeRaw = "RAVI S", mode = "UPI", category = "Other income"))
        // HDFC mandate (SIP).
        cloud("alerts@hdfcbank.bank.in", on(nov(5), 9), "Rs.5000.00 has been debited from HDFC Bank Account Number XXXXXXXXXX4321 towards ICICI Prudential MF/1234567890 with UMRN HDFC0000000012345678 on 05-Nov-2026. Assuring",
            Extracted("transaction", direction = "out", amount = "5000.00", last4 = "4321", institution = "HDFC Bank", date = "2026-11-05", payee = "ICICI Prudential MF", payeeRaw = "ICICI Prudential MF", mode = "MANDATE", category = "Investment"))
        // Axis account debit, the time printed to the second.
        cloud("alerts@axisbank.com", on(nov(3), 19, 45), "Amount Debited: INR 640.00 Account Number: XX0937 Date & Time: 03-11-26, 19:42:10 IST Transaction Info: UPI/P2M/630177419901/SWIGGY If this transaction was not done by you",
            Extracted("transaction", direction = "out", amount = "640.00", last4 = "0937", institution = "Axis Bank", date = "2026-11-03", time = "19:42", payee = "Swiggy", payeeRaw = "SWIGGY", mode = "UPI", category = "Eating out"))
        // SBI, whose wording only the cautious general reader knows: salary into the account, and a debit card purchase.
        cloud("alerts@sbi.co.in", on(nov(1), 11), "Dear Customer, Your A/c XX1234 is credited by Rs.30,000.00 on 01/11/26 by NEFT from ACME PAYROLL. Avl Bal Rs.52,000.00 -SBI",
            Extracted("transaction", direction = "in", amount = "30000.00", last4 = "1234", institution = "State Bank of India", date = "2026-11-01", payee = "Acme Payroll", payeeRaw = "ACME PAYROLL", mode = "NEFT", category = "Salary"))
        cloud("alerts@sbi.co.in", on(nov(14), 18), "Dear Customer, Rs.1,250.00 spent on your SBI Debit Card ending 4821 at AMAZON on 14/11/26. Not you? Call 1800 1234",
            Extracted("transaction", direction = "out", amount = "1250.00", last4 = "4821", accountKind = "card", institution = "State Bank of India", date = "2026-11-14", payee = "Amazon", payeeRaw = "AMAZON", mode = "CARD", category = "Shopping"))
        plain(10, -450, "Cafe Aroma", "Eating out", 10); plain(12, -900, "Corner Depot", "Groceries", 12); plain(13, 7000, "Self", null, 11)
    }

    /** Printed by `fixture(); rebuild()` at 1e72cb3^ (b0c5992), before any reading was settled against the rules. */
    private val before = setOf(
        -3915067067635337L, -2414273537823756L, -3541172412345765L, -3245249466733301L, -3311487214397719L,
        -4088518013980698L, -3321191017710733L, -914510850389663L, -3861285901480871L,
    )

    @Test fun everyTransactionKeepsTheIdItHadBeforeReadingsWereSettled() = runBlocking {
        fixture()
        Ingest.rebuild(db.dao())
        val now = db.dao().allTxns().first().map { it.id }.toSet()
        assertTrue("lost: ${before - now}", now.containsAll(before))
        assertEquals(before.size, now.size)
    }

    @Test fun anSbiDebitCardPurchaseStaysOnItsBankAccount() = runBlocking {
        fixture()
        Ingest.rebuild(db.dao())
        val sbi = db.dao().accounts().first().filter { it.name.startsWith("State Bank of India") }
        assertEquals(listOf("State Bank of India|1234"), sbi.map { "${it.name}|${it.masked}" })   // no account "SBI|4821" made up from the card's digits
        assertEquals(sbi.single().id, db.dao().allTxns().first().single { it.amountMinor == -125_000L }.let { r -> db.dao().accounts().first().single { it.name == r.accountName && it.masked == r.masked }.id })
    }

    @Test fun aTransactionKeepsItsIdWhenItsEmailIsReadAgainWithAnotherAmountOrTime() = runBlocking {
        plain(10, -450, "Cafe Aroma", "Eating out", 10); plain(12, -900, "Corner Depot", "Groceries", 12)
        Ingest.rebuild(db.dao())
        val was = db.dao().allTxns().first().associate { it.payee to it.id }
        // A better reader reads the Cafe Aroma email again: ₹455 at 10:07, not ₹450 at 10:00. It is the same email and the same payment.
        val old = db.dao().allReadings().single { it.payee == "Cafe Aroma" }
        db.dao().insertReadings(listOf(old.copy(amountMinor = -45_500, atMs = on(nov(10), 10, 7))))
        Ingest.rebuild(db.dao())
        val rows = db.dao().allTxns().first()
        assertEquals(-45_500L, rows.single { it.payee == "Cafe Aroma" }.amountMinor)
        assertEquals(was, rows.associate { it.payee to it.id })
        // And a ledger built for the first time from the corrected reading alone has no history to keep: it takes the id its facts give.
        db.clearAllTables(); n = 0
        plain(10, -455, "Cafe Aroma", "Eating out", 10)
        Ingest.rebuild(db.dao())
        assertTrue(db.dao().allTxns().first().single().id != was.getValue("Cafe Aroma"))
    }
}

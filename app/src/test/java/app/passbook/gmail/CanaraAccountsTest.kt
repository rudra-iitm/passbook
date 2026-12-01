package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/** One Canara account however its number is masked, and Canara mail first read by the general reader then by Canara's own. Invented values. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CanaraAccountsTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0
    private val d = LocalDate.of(2026, 12, 1)
    private val sender = "canarabank@canarabank.com"

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun at(h: Int) = d.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
    private val upi = "Dear Customer, Thanking you for banking with Canara Bank. An amount of INR 1,000.00 has been DEBITED on 01/12/26 from your account XXX148 to RAVI SO KU with UPI Ref No.:320434926234. Total Available Balance INR 54,958.25.To report fraud & stop further debit transaction, Call : 18001030."
    private val neft = "An amount of INR 14,000.00 has been credited to XXX148 on 01/12/2026 towards NEFT by Sender ACME SYSTEMS PVT LTD, IFSC HDFC0000240, Sender A/c XXXX5837, HDFC BANK, MUMBAI, UTR HDFCH01441428993, Total Avail. Bal INR 68958.25- Canara Bank"

    private suspend fun email(h: Int, subject: String, body: String) = Email("k${++n}", sender, "Canara Bank", subject, at(h), body, false, "candidate", null, null).also { db.dao().insertEmails(listOf(it)) }

    /** How the cautious general reader stored a Canara alert before Canara had a reader of its own. */
    private fun asGeneralRead(e: Email): EmailReading {
        val r = Readers.general("Canara Bank", (e.body).replace(Regex("\\s+"), " ")) as Readers.BankTxn
        return EmailReading(e.id, "rules", "txn", r.institution, r.accountKind, r.last4, r.amountMinor, r.day.toString(), r.at, r.payee, r.payee, r.mode, r.reference, null, source = r.source)
    }

    @Test fun anAlertAccountAndAStatementOfItAreOneAccountShownWithTheLongerNumber() = runBlocking {
        val e = email(9, "UPI Transaction Alert", upi)
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
        val statement = Ingest.Statement("s1", "Canara Bank", "bank", "5148", d.minusDays(30), d.minusDays(1), 5_595_825L, null, "pass sheet.pdf", at(8), "Nov 2026 statement",
            listOf(Ingest.StatementLine(d.minusDays(10), -50_000L, "UPI/ACME", null, null, "UPI", null, null, 1)))
        Ingest.rebuild(db.dao(), statements = listOf(statement))
        val a = db.dao().accounts().first().single()
        assertEquals("5148", a.masked)
        assertEquals(2, db.dao().allTxns().first().size)
    }

    @Test fun twoMasksOfOneAccountInAlertsMakeOneAccount() = runBlocking {
        val e = email(9, "UPI Transaction Alert", upi)
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
        val f = Email("other", sender, "Canara Bank", "Alert", at(15), "INR 300 was debited from your account XXXXXXXX5148 on 01/12/26.", false, "candidate", null, null)
        db.dao().insertEmails(listOf(f))
        db.dao().insertReadings(listOf(EmailReading(f.id, "cloud", "txn", "Canara Bank", "bank", "5148", -30_000L, d.toString(), null, "Corner Depot", "Corner Depot", "UPI", null, null, source = "INR 300")))
        Ingest.rebuild(db.dao())
        assertEquals(listOf("5148"), db.dao().accounts().first().map { it.masked })
    }

    @Test fun aCanaraEmailReadAgainByItsOwnReaderKeepsItsIdAndGainsPayeeAndBalance() = runBlocking {
        val e = email(9, "UPI Transaction Alert", upi)
        val g = email(11, "Incoming NEFT/RTGS Transaction", neft)
        // Whatever the general reader made of the NEFT (the sender's account, or nothing), it was stored, as the pipeline stores every email.
        val old = listOf(asGeneralRead(e), runCatching { asGeneralRead(g) }.getOrNull() ?: EmailReading(g.id, "rules", "none"))
        db.dao().insertReadings(old)
        Ingest.rebuild(db.dao())
        val before = db.dao().allTxns().first().single { it.amountMinor == -100_000L }
        assertEquals(null, before.payee)

        Readers.VERSION.let { assertTrue("the reader version must have been raised for Canara", it >= 2) }
        app.passbook.ai.Pipeline.readAgainByRules(db.dao())
        Ingest.rebuild(db.dao())
        val after = db.dao().allTxns().first()
        val upiTxn = after.single { it.amountMinor == -100_000L }
        assertEquals(before.id, upiTxn.id)
        assertEquals("Ravi So Ku", upiTxn.payee)
        val accounts = db.dao().accounts().first()
        assertEquals(listOf("148"), accounts.map { it.masked })            // no account for the NEFT sender
        assertEquals(6_895_825L, accounts.single().balanceMinor)
        assertTrue(after.any { it.amountMinor == 1_400_000L && it.payee == "Acme Systems Pvt Ltd" })
    }
}

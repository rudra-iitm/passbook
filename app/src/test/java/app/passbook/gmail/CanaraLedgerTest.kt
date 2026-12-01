package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Email
import app.passbook.data.PassbookDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Canara Bank mail through the whole ledger build. Every name, number and amount here is invented. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CanaraLedgerTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0
    private val d = LocalDate.of(2026, 12, 1)

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun at(day: LocalDate, h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun dmy(day: LocalDate) = "%02d/%02d/%02d".format(day.dayOfMonth, day.monthValue, day.year % 100)

    /** A Canara alert, read by the exact rules as the app reads it. */
    private suspend fun canara(received: Long, subject: String, body: String): Email {
        val e = Email(id = "k${++n}", sender = "canarabank@canarabank.com", senderName = "Canara Bank", subject = subject, receivedAt = received, body = body, hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)
        db.dao().insertEmails(listOf(e))
        db.dao().insertReadings(listOf(app.passbook.ai.Verify.fromRules(e)!!))
        return e
    }
    private suspend fun upiOut(received: Long, day: LocalDate, rupees: String, payee: String, ref: String, balance: String) = canara(received, "UPI Transaction Alert",
        "Dear Customer, Thanking you for banking with Canara Bank. An amount of INR $rupees has been DEBITED on ${dmy(day)} from your account XXX372 to $payee with UPI Ref No.:$ref. Total Available Balance INR $balance.To report fraud & stop further debit transaction, Call : 18001030.")

    @Test fun afterThreeAlertsOnOneDayTheBalanceIsWhatTheLastOneSaid() = runBlocking {
        upiOut(at(d, 9), d, "1,000.00", "RAVI SO KU", "320434926231", "61,327.40")
        upiOut(at(d, 12), d, "200.00", "Sandeep stor", "320434926232", "61,127.40")
        upiOut(at(d, 18), d, "58.25", "Bharat Conne", "320434926233", "61,069.15")
        Ingest.rebuild(db.dao())
        val a = db.dao().accounts().first().single()
        assertEquals("372", a.masked)
        assertEquals(6_106_915L, a.balanceMinor)            // not 54,700 less the same three payments again
        assertEquals("alert email", a.balanceSource)
        assertEquals(3, db.dao().allTxns().first().size)
    }

    @Test fun aLaterDayAlertWithItsOwnBalanceReplacesTheEarlierOne() = runBlocking {
        upiOut(at(d, 9), d, "1,000.00", "RAVI SO KU", "320434926231", "61,327.40")
        upiOut(at(d.plusDays(2), 11), d.plusDays(2), "500.00", "Sandeep stor", "320434926232", "60,827.40")
        Ingest.rebuild(db.dao())
        val a = db.dao().accounts().first().single()
        assertEquals(6_082_740L, a.balanceMinor); assertEquals("alert email", a.balanceSource)
    }

    @Test fun anIncomingNeftOpensNoAccountForTheSender() = runBlocking {
        canara(at(d, 10), "Incoming NEFT/RTGS Transaction", "An amount of INR 14,000.00 has been credited to XXX372 on ${dmy(d)} towards NEFT by Sender ACME SYSTEMS PVT LTD, IFSC HDFC0004417, Sender A/c XXXX2690, HDFC BANK, MUMBAI SOME HOUSE, UTR HDFCH07720915364, Total Avail. Bal INR 63327.40- Canara Bank")
        Ingest.rebuild(db.dao())
        val a = db.dao().accounts().first().single()
        assertEquals("372", a.masked); assertEquals(6_332_740L, a.balanceMinor)
        val t = db.dao().allTxns().first().single()
        assertEquals("Acme Systems Pvt Ltd", t.payeeRaw); assertEquals("NEFT", t.mode); assertEquals(1_400_000L, t.amountMinor)
    }
}

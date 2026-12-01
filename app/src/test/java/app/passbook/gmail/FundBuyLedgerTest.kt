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
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** A fund purchase is dated by the allotment day its email gives, and by the email's arrival otherwise. Invented names. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FundBuyLedgerTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private suspend fun fund(id: String, received: Long, day: String?, order: String) {
        db.dao().insertEmails(listOf(Email(id = id, sender = "noreply@groww.in", senderName = "Groww", subject = "Units allocated", receivedAt = received, body = "Units allocated",
            hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "fund", amountMinor = 5000_00, day = day, scheme = "Acme Flexi Cap Fund Direct Growth", units = "10.5", nav = "476.19", orderId = order, source = "Units allocated")))
    }

    @Test fun theAllotmentDayInTheReadingDatesThePurchase() = runBlocking {
        val received = LocalDate.of(2026, 4, 2).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        fund("f1", received, "2026-03-30", "G1"); fund("f2", received + 1000, null, "G2")
        Ingest.rebuild(db.dao())
        val buys = db.dao().fundBuys().first().associateBy { it.orderId }
        assertEquals(LocalDate.of(2026, 3, 30).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), buys.getValue("G1").at)
        assertEquals(received + 1000, buys.getValue("G2").at)
    }
}

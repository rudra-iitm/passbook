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

    private suspend fun fund(id: String, received: Long, day: String?, order: String, rupees: Long = 5000, scheme: String = "Acme Flexi Cap Fund Direct Growth") {
        db.dao().insertEmails(listOf(Email(id = id, sender = "noreply@groww.in", senderName = "Groww", subject = "Units allocated", receivedAt = received, body = "Units allocated",
            hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "fund", amountMinor = rupees * 100, day = day, scheme = scheme, units = "10.5", nav = "476.19", orderId = order, source = "Units allocated")))
    }
    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    /** A bank alert for money out, as a reader read it. */
    private suspend fun debit(id: String, day: LocalDate, hour: Int, rupees: Long, payee: String = "Meadow Invest") {
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = at(day, hour), body = "Dear Customer, INR $rupees was debited from your account.",
            hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", "bank", "4821", -rupees * 100, day.toString(), at(day, hour), payee, payee, "UPI", null, null, source = "INR $rupees $payee")))
    }

    @Test fun theAllotmentDayInTheReadingDatesThePurchase() = runBlocking {
        val received = LocalDate.of(2026, 4, 2).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        fund("f1", received, "2026-03-30", "G1"); fund("f2", received + 1000, null, "G2")
        Ingest.rebuild(db.dao())
        val buys = db.dao().fundBuys().first().associateBy { it.orderId }
        assertEquals(LocalDate.of(2026, 3, 30).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), buys.getValue("G1").at)
        assertEquals(received + 1000, buys.getValue("G2").at)
    }

    /**
     * Which payment paid for which purchase is decided once, when the ledger is built, and kept with the payment. A holding's page
     * reads it. It used to pair the two again from the stored rows, in another order, and could show a purchase another's payment.
     */
    @Test fun thePaymentThatPaidForAPurchaseIsWrittenDownWithIt() = runBlocking {
        val juniper = "Juniper Flexi Cap Fund Direct Growth"; val larch = "Larch Index Fund Direct Growth"
        debit("d1", LocalDate.of(2026, 3, 30), 10, 8_000)                               // one payment for two purchases made together
        fund("f1", at(LocalDate.of(2026, 4, 1), 9), null, "G1", 5_000, juniper); fund("f2", at(LocalDate.of(2026, 4, 1), 9) + 1000, null, "G2", 3_000, larch)
        debit("d2", LocalDate.of(2026, 4, 10), 10, 5_002)                               // its own purchase, with ₹2 of stamp duty
        fund("f3", at(LocalDate.of(2026, 4, 12), 9), null, "G3", 5_000, juniper)
        debit("d3", LocalDate.of(2026, 4, 11), 10, 450, "Cafe Aroma")                   // nothing to do with funds
        Ingest.rebuild(db.dao())
        val rows = db.dao().allTxns().first().associateBy { it.amountMinor }
        val both = rows.getValue(-800_000L).id; val one = rows.getValue(-500_200L).id
        assertEquals(setOf(both to "G1", both to "G2", one to "G3"), db.dao().paidFor().first().map { it.txnId to it.orderId }.toSet())
        // The payments a holding's page reads are those the pairing names and no others.
        assertEquals(listOf(one, both), db.dao().fundPayments().first().map { it.id })
        // The pairing is what the payment's own note says, purchase for purchase.
        assertEquals("Paid for $juniper and $larch (units allotted 1 Apr).", db.dao().txnNote(both).first())
        assertEquals("Paid for $juniper (units allotted 12 Apr).", db.dao().txnNote(one).first())
        // It is not a source of the payment: the payment's page lists the email it was read from and nothing else.
        assertEquals(listOf("email"), db.dao().records(both).first().map { it.kind })
    }

    /** Two purchases of one amount on one day, in two funds, and two payments of that amount: each purchase has one payment, and the pairing does not move between builds. */
    @Test fun twoLikePurchasesEachKeepTheirOwnPaymentFromOneBuildToTheNext() = runBlocking {
        val day = LocalDate.of(2026, 4, 6)
        debit("d1", day, 9, 5_000); debit("d2", day, 11, 5_000)
        fund("f1", at(day.plusDays(1), 9), null, "G1", 5_000, "Juniper Flexi Cap Fund Direct Growth"); fund("f2", at(day.plusDays(1), 9) + 1000, null, "G2", 5_000, "Larch Index Fund Direct Growth")
        Ingest.rebuild(db.dao())
        val first = db.dao().paidFor().first().associate { it.orderId to it.txnId }
        assertEquals(2, first.size); assertEquals(2, first.values.toSet().size)
        // What the page is given agrees with each payment's own note about which fund it paid for.
        for ((order, txn) in first) assertEquals(true, db.dao().txnNote(txn).first()!!.contains(if (order == "G1") "Juniper" else "Larch"))
        debit("d0", day.minusDays(20), 10, 700, "Cafe Aroma")                           // older mail turns up, and the ledger is built again
        Ingest.rebuild(db.dao())
        assertEquals(first, db.dao().paidFor().first().associate { it.orderId to it.txnId })
    }
}

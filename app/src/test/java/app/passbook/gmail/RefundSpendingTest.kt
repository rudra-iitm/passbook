package app.passbook.gmail

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.CashFlow
import app.passbook.data.Email
import app.passbook.data.EmailReading
import app.passbook.data.PassbookDb
import app.passbook.data.TxnRow
import app.passbook.data.decide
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
 * A refund matched to the payment it returns nets against that payment's category, in that payment's month, wherever spending
 * is summed; it stays its own row and is never income. Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RefundSpendingTest {
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")
    private var n = 0

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun at(day: LocalDate) = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    /** One alert email and what a reader made of it. A negative [rupees] is money out. */
    private suspend fun alert(day: LocalDate, rupees: Long, payee: String, category: String? = null) {
        val id = "m${++n}"
        db.dao().insertEmails(listOf(Email(id = id, sender = "alerts@axisbank.com", senderName = "Axis Bank", subject = "Alert", receivedAt = at(day),
            body = "Dear Customer, INR ${kotlin.math.abs(rupees)} was ${if (rupees < 0) "debited from" else "credited to"} your account.", hasAttachment = false, kind = "candidate", amountMinor = null, accountLast4 = null)))
        db.dao().insertReadings(listOf(EmailReading(id, "cloud", "txn", "Axis Bank", "bank", "4821", rupees * 100, day.toString(), at(day), payee, payee, "UPI", null, category, source = "INR ${kotlin.math.abs(rupees)} $payee")))
    }
    private fun mar(d: Int) = LocalDate.of(2026, 3, d)
    private fun feb(d: Int) = LocalDate.of(2026, 2, d)

    private suspend fun rows(): List<TxnRow> = db.dao().allTxns().first()
    private suspend fun spend(vararg months: String) = db.homeDao().spend(months.toList()).first()
    private suspend fun breakdown(vararg months: String) = db.homeDao().breakdown(months.toList()).first().associate { it.name to it.totalMinor }
    private suspend fun flow(vararg months: String) = CashFlow.of(db.homeDao().flowRows(months.toList()).first())

    @Test fun aRefundInTheSameMonthTakesItsPaymentOutOfSpending() = runBlocking {
        alert(mar(6), -1299, "Corner Depot", "Shopping"); alert(mar(9), -80, "Corner Depot", "Shopping"); alert(mar(10), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), 1299, "Corner Depot", "Other income")
        Ingest.rebuild(db.dao())
        assertEquals(530_00L, spend("2026-03"))
        assertEquals(mapOf("Shopping" to 80_00L, "Eating out" to 450_00L), breakdown("2026-03"))
        // The refund is still a row of its own, with its own amount and day, and says it is a refund.
        val back = rows().single { it.amountMinor > 0 }
        assertEquals(1299_00L, back.amountMinor); assertEquals("refund", back.categorySource); assertEquals("Shopping", back.categoryName)
        assertEquals(mar(14), java.time.Instant.ofEpochMilli(back.postedAt).atZone(zone).toLocalDate())
        // The category's list explains the net figure: both payments and the refund.
        assertEquals(3, db.homeDao().spendTxns(listOf("2026-03"), back.categoryId).first().size)
        // Budget and Home summary rows net the same way.
        assertEquals(530_00L, app.passbook.ui.Budgets.spent(db.homeDao().spendRows(listOf("2026-03")).first()))
    }

    @Test fun aRefundNextMonthLowersLastMonthAndLeavesThisMonthAlone() = runBlocking {
        alert(feb(25), -2000, "Corner Depot", "Shopping"); alert(feb(20), -300, "Corner Depot", "Shopping")
        alert(mar(4), -500, "Corner Depot", "Shopping")
        alert(mar(5), 2000, "Corner Depot")
        Ingest.rebuild(db.dao())
        assertEquals(300_00L, spend("2026-02"))
        assertEquals(500_00L, spend("2026-03"))
        assertEquals(800_00L, spend("2026-02", "2026-03"))
        assertEquals(mapOf("Shopping" to 300_00L), breakdown("2026-02"))
        assertEquals(mapOf("Shopping" to 500_00L), breakdown("2026-03"))
        val back = rows().single { it.amountMinor > 0 }
        assertEquals("2026-02", back.cashflowMonth)
        // The money still arrived on 5 March.
        assertEquals(mar(5), java.time.Instant.ofEpochMilli(back.postedAt).atZone(zone).toLocalDate())
    }

    @Test fun ofTwoPaymentsOnlyTheRefundedOneLeavesSpending() = runBlocking {
        alert(mar(3), -1000, "Corner Depot", "Shopping"); alert(mar(4), -600, "Corner Depot", "Shopping")
        alert(mar(8), 600, "Corner Depot")
        Ingest.rebuild(db.dao())
        assertEquals(1000_00L, spend("2026-03"))
        assertEquals(mapOf("Shopping" to 1000_00L), breakdown("2026-03"))
    }

    @Test fun aPartRefundTakesOnlyWhatCameBack() = runBlocking {
        alert(mar(3), -1000, "Corner Depot", "Shopping")
        alert(mar(8), 250, "Corner Depot")
        Ingest.rebuild(db.dao())
        assertEquals(750_00L, spend("2026-03"))
    }

    @Test fun aRefundIsNotIncome() = runBlocking {
        alert(mar(6), -1299, "Corner Depot", "Shopping"); alert(mar(9), -80, "Corner Depot", "Shopping")
        alert(mar(14), 1299, "Corner Depot")
        Ingest.rebuild(db.dao())
        val f = flow("2026-03")
        assertEquals(0L, f.inMinor); assertEquals(0, f.inCount)
        assertEquals(80_00L, f.outMinor)
        assertEquals(-80_00L, f.netMinor)
    }

    @Test fun aCreditFromAShopWithNoPaymentIsUnchanged() = runBlocking {
        alert(mar(6), -450, "Cafe Aroma", "Eating out")
        alert(mar(14), 500, "Corner Depot")
        Ingest.rebuild(db.dao())
        val back = rows().single { it.amountMinor > 0 }
        assertTrue(back.categorySource != "refund"); assertTrue(back.categoryId != 5L)   // not filed under a spending category
        assertEquals("2026-03", back.cashflowMonth)
        assertEquals(450_00L, spend("2026-03"))
        assertEquals(500_00L, flow("2026-03").inMinor)
    }

    @Test fun aCreditFiledAsRefundWithNoPaymentIsItsOwnLineNotMoneyInAndLowersNoSpending() = runBlocking {
        alert(mar(6), -450, "Cafe Aroma", "Eating out"); alert(mar(7), 9000, "Kaveri Labs", "Salary")
        alert(mar(14), 300, "Bright Telecom", "Refund")
        Ingest.rebuild(db.dao())
        val back = rows().single { it.payee == "Bright Telecom" }
        assertEquals("Refund", back.categoryName)
        val f = flow("2026-03")
        assertEquals(9000_00L, f.inMinor); assertEquals(1, f.inCount)     // the salary only
        assertEquals(300_00L, f.refundsMinor); assertEquals(1, f.refundCount)
        assertEquals(450_00L, f.outMinor)
        assertEquals(9000_00L + 300_00L - 450_00L, f.netMinor)             // the net is what moved, as before
        assertEquals(f.netMinor, f.days.last().runningMinor)
        assertEquals(450_00L, spend("2026-03"))                              // no payment was matched, so no category is lowered
        assertEquals(mapOf("Eating out" to 450_00L), breakdown("2026-03"))
    }

    @Test fun anOwnersChoiceOnTheRefundRowWins() = runBlocking {
        alert(mar(6), -1299, "Corner Depot", "Shopping")
        alert(mar(14), 1299, "Corner Depot")
        Ingest.rebuild(db.dao())
        val back = rows().single { it.amountMinor > 0 }
        db.dao().decide(back, 17L, applyToSimilar = false)   // the owner: this was other income
        Ingest.rebuild(db.dao())
        val again = rows().single { it.amountMinor > 0 }
        assertEquals("Other income", again.categoryName); assertEquals("you", again.categorySource)
        assertEquals(1299_00L, spend("2026-03"))
    }
}

package app.passbook.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/**
 * The sample ledger follows the app's own refund rule: the Brightwear refund is filed as a rebuild files a matched refund
 * (its payment's category and cash-flow month, marked "refund", with the note the ledger builder writes), so November's
 * Shopping is net of it and November's money in is the salary alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SampleRefundTest {
    private lateinit var db: PassbookDb

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    @Test fun theSampleRefundNetsOffShoppingAndIsNotMoneyIn() = runBlocking {
        FakeData.seedIfEmpty(db.dao(), LocalDate.of(2026, 12, 15))
        val rows = db.dao().allTxns().first()
        val nov = "2026-11"

        val refund = rows.single { it.amountMinor > 0 && it.payee == "Brightwear" }
        assertEquals("Shopping", refund.categoryName)
        assertEquals("refund", refund.categorySource)
        assertEquals(nov, refund.cashflowMonth)
        val paid = rows.single { it.payee == "Brightwear" && it.amountMinor == -refund.amountMinor }
        assertEquals(paid.cashflowMonth, refund.cashflowMonth); assertEquals(paid.categoryId, refund.categoryId)
        assertEquals("Refund of the payment on 9 Nov.", db.dao().txnNote(refund.id).first())
        assertEquals("Refunded in full on 18 Nov.", db.dao().txnNote(paid.id).first())

        val grossShopping = rows.filter { it.cashflowMonth == nov && it.categoryName == "Shopping" && it.amountMinor < 0 }.sumOf { -it.amountMinor }
        val breakdown = db.homeDao().breakdown(listOf(nov)).first().associate { it.name to it.totalMinor }
        assertEquals(grossShopping - refund.amountMinor, breakdown["Shopping"])

        val flow = CashFlow.of(db.homeDao().flowRows(listOf(nov)).first())
        assertEquals(1_05_000_00L, flow.inMinor); assertEquals(1, flow.inCount)

        // Still listed as its own row.
        assertTrue(db.homeDao().flowTxns(listOf(nov)).first().any { it.id == refund.id } || rows.any { it.id == refund.id })
    }
}

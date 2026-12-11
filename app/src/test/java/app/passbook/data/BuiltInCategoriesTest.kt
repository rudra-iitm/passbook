package app.passbook.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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

/**
 * A ledger kept by hand, with no Gmail and so no sync, opened the way the app opens it ([PassbookDb.open]).
 * Regression: the built-in categories were written only by the first rebuild after a sync. Before it a typed-in payment's category
 * had no name ("Add category") and no kind, and a payment of unknown kind is read as spending: an own transfer was counted as spent.
 * Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BuiltInCategoriesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val name = "built-in-test.db"
    private lateinit var db: PassbookDb
    private val zone = ZoneId.of("Asia/Kolkata")

    @Before fun open() { db = PassbookDb.open(context, name) }
    @After fun close() { db.close(); context.deleteDatabase(name) }

    private suspend fun typed(rupees: Long, payee: String, category: Long) {
        val at = LocalDate.of(2026, 12, 11).atTime(14, 30).atZone(zone).toInstant().toEpochMilli()
        db.manualDao().insert(ManualTxn(accountName = "Cash", accountKind = Manual.KIND_CASH, masked = "", postedAt = at, amountMinor = rupees * 100, payee = payee, categoryId = category, note = null, createdAt = at))
        Manual.apply(db.dao(), db.manualDao())
    }

    @Test fun aLedgerThatHasNeverSyncedHasEveryBuiltInCategory() = runBlocking {
        assertEquals(Seed.categories, db.dao().categories().first().sortedBy { it.id })
    }

    @Test fun aTypedInPaymentShowsItsCategoryAndAnOwnTransferIsNotSpending() = runBlocking {
        typed(-250, "Fruit Cart", 2)
        typed(-1_000, "Locker Shift", Seed.OWN_TRANSFER)
        val rows = db.dao().allTxns().first().associateBy { it.payee }
        assertEquals("Groceries", rows.getValue("Fruit Cart").categoryName)
        assertEquals("Own transfer", rows.getValue("Locker Shift").categoryName)
        assertEquals("transfer", rows.getValue("Locker Shift").categoryKind)
        assertEquals("only the fruit is spending", 250_00L, kotlin.math.abs(db.homeDao().spend(listOf("2026-12")).first()))
    }

    /** Opening a ledger that already has its categories changes none of them: a second open adds nothing and renames nothing. */
    @Test fun openingAgainLeavesTheCategoriesAsTheyAre() = runBlocking {
        db.dao().insertCategories(listOf(Category(101, "Pottery class", "expense")))
        db.close(); db = PassbookDb.open(context, name)
        assertEquals(Seed.categories + Category(101, "Pottery class", "expense"), db.dao().categories().first().sortedBy { it.id })
    }
}

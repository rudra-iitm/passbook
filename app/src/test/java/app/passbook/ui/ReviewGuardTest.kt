package app.passbook.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Account
import app.passbook.data.DecisionUndo
import app.passbook.data.Decisions
import app.passbook.data.PassbookDb
import app.passbook.data.PutBack
import app.passbook.data.Seed
import app.passbook.data.Txn
import app.passbook.data.TxnChoice
import app.passbook.data.TxnRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Review while other things happen: a filing that is still being saved, a sync writing to the ledger, the page being built again.
 * One payment is filed once however often it is tapped, and what Undo did is always said. On a real ledger held in memory, with
 * the filing and the undo held open by the test where the timing matters. Every name and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp-xhdpi", application = android.app.Application::class)
class ReviewGuardTest {
    @get:Rule val page = createComposeRule()
    private lateinit var db: PassbookDb
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build()
        runBlocking {
            dao.insertCategories(Seed.categories)
            dao.insertAccounts(listOf(Account(1, "Kaveri Bank", "bank", "4821", 1_00_000_00, 0, "statement", 0)))
            // Mega Mart: three payments waiting, the newest first in the queue, and one the reader had already filed under Shopping.
            txn(9, -1_240_00, "Mega Mart", null, null); txn(7, -310_00, "Mega Mart", null, null); txn(5, -95_00, "Mega Mart", null, null)
            txn(3, -2_000_00, "Mega Mart", 5, "cloud")
            txn(2, -450_00, "Asha Verma", null, null)
        }
    }
    @After fun close() { db.close() }

    private suspend fun txn(day: Int, amount: Long, payee: String?, category: Long?, source: String?) =
        dao.insertTxn(Txn(accountId = 1, postedAt = 1_780_000_000_000L + day * 86_400_000L, amountMinor = amount, payee = payee, payeeRaw = payee, categoryId = category,
            mode = "UPI", reference = "r$day", inStatement = false, cashflowMonth = "2026-06", categorySource = source))
    private fun megaMart() = runBlocking { dao.allTxns().first().filter { it.payee == "Mega Mart" }.map { it.categoryId } }

    /** How many times the page has been built: raised by a test to build it again in place, as a change of theme or font size does. */
    private var built by mutableIntStateOf(0)
    private fun show(
        file: (TxnRow, Long, Boolean, String?) -> Deferred<DecisionUndo> = { t, id, all, name -> Decisions.scope.async { Decisions.change(db, t, id, all, name) } },
        undo: (Deferred<DecisionUndo>) -> Deferred<PutBack> = { change -> Decisions.scope.async { Decisions.undo(db, change) } },
    ) = page.setContent {
        PassbookTheme(dark = true) { key(built) { ReviewScreen(dao, onBack = {}, file = file, undo = undo, openTxn = {}, openList = {}) } }
    }
    private fun seen(text: String) = page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = page.waitUntil(10_000) { seen(text) }

    /**
     * Regression: the guard against a second tap held only while the page had the very list the first tap was made on. A sync that
     * wrote a row before the filing was saved handed the page a new list; the second tap then filed the payment again, and its Undo
     * put back the first filing's result: "Put back." while the payment stayed filed.
     */
    @Test fun `a second tap while the filing is being saved files nothing more, though the list changed meanwhile`() {
        val asked = mutableListOf<Long>()
        val hold = CompletableDeferred<Unit>()
        show(file = { t, id, all, name -> asked += id; Decisions.scope.async { hold.await(); Decisions.change(db, t, id, all, name) } })
        waitFor("4 left")
        page.onNodeWithText("Groceries").performScrollTo().performClick()
        // A sync writes an older payment while the filing has not been saved: the page is handed a new list, the same payment on top.
        runBlocking { txn(0, -60_00, "Tea Stall", null, null) }
        waitFor("5 left")
        page.onNodeWithText("Shopping").performScrollTo().performClick()
        page.waitForIdle()
        assertEquals("the payment on screen was filed a second time", listOf(2L), asked)

        hold.complete(Unit)
        waitFor("2 left")
        page.waitUntil(10_000) { megaMart() == listOf(2L, 2L, 2L, 2L) }
        page.onNodeWithText("Undo").assertIsDisplayed().performClick()
        waitFor("Put back.")
        waitFor("5 left")
        assertEquals("Undo put back what was there before the one filing", listOf(null, null, null, 5L), megaMart())
    }

    /**
     * Regression: what Undo did was said by a job that belonged to the page. A change of theme or font size while the undo ran
     * built the page again and ended the job, so the payments came back with nothing said.
     */
    @Test fun `what Undo did is said even when the page was built again while it ran`() {
        val hold = CompletableDeferred<Unit>()
        show(undo = { change -> Decisions.scope.async { hold.await(); Decisions.undo(db, change) } })
        waitFor("4 left")
        page.onNodeWithText("Groceries").performScrollTo().performClick()
        waitFor("1 left")
        page.waitUntil(10_000) { megaMart() == listOf(2L, 2L, 2L, 2L) }
        page.onNodeWithText("Undo").assertIsDisplayed().performClick()
        page.runOnIdle { built++ }
        page.waitForIdle()

        hold.complete(Unit)
        waitFor("4 left")
        waitFor("Put back.")
        assertTrue(seen("4 payments are as they were."))
    }

    // ---- The rule itself ([ReviewSitting.busy]), without the page ----

    private fun row(payee: String) = runBlocking { dao.allTxns().first().first { it.payee == payee && it.amountMinor in listOf(-450_00L, -1_240_00L) } }
    private val told = ReviewQueue.Filed("Asha Verma", "Eating out", 0)
    /** What a filing of [t] under Eating out hands back once saved. */
    private fun saved(t: TxnRow) = DecisionUndo(emptyList(), listOf(TxnChoice(t.id, t.categoryId, t.categorySource, t.payee)), mapOf(t.id to TxnChoice(t.id, 3, "you", t.payee)))
    private fun settle() = org.robolectric.shadows.ShadowLooper.idleMainLooper()

    @Test fun `a payment is held from the tap until its filing is saved and the page shows it filed`() {
        val sitting = ReviewSitting()
        val t = row("Asha Verma"); val other = row("Mega Mart")
        assertFalse(sitting.busy(t))
        val change = CompletableDeferred<DecisionUndo>()
        sitting.filed(t, told, change)
        assertTrue("asked for and not saved yet", sitting.busy(t))
        assertTrue("whatever else the page is shown of it meanwhile", sitting.busy(t.copy(accountName = "Kaveri Bank Savings")))
        assertFalse("another payment is not held", sitting.busy(other))
        change.complete(saved(t)); settle()
        assertTrue("saved, and the page still shows it as it read when it was tapped", sitting.busy(t))
        assertFalse("the page has caught up: the payment reads as filed", sitting.busy(t.copy(categoryId = 3, categorySource = "you")))
    }

    // Held for good, a payment whose filing failed could not be filed again until Review was left.
    @Test fun `a payment whose filing was not saved can be filed again`() {
        val sitting = ReviewSitting()
        val t = row("Asha Verma")
        val change = CompletableDeferred<DecisionUndo>()
        sitting.filed(t, told, change)
        change.completeExceptionally(IllegalStateException("not saved")); settle()
        assertFalse(sitting.busy(t))
    }

    @Test fun `a filing that left the payment reading as it did does not hold it`() {
        val sitting = ReviewSitting()
        val t = row("Asha Verma")
        sitting.filed(t, told, CompletableDeferred(DecisionUndo(emptyList(), emptyList(), emptyMap()))); settle()
        assertFalse(sitting.busy(t))
    }

    // The payment can still be on screen when Undo is tapped (the list has not caught up with the filing). Filed again then, the
    // new filing would be saved before the undo of the first one ran.
    @Test fun `a payment is held while its undo runs, and what the undo did is said when it ends`() {
        val sitting = ReviewSitting()
        val t = row("Asha Verma")
        sitting.filed(t, told, CompletableDeferred(saved(t))); settle()
        val undone = CompletableDeferred<PutBack>()
        assertEquals("the filing is handed back, to be taken off the count", told, sitting.takeBack { undone }?.filed)
        assertEquals("the offer is gone once taken", null, sitting.last)
        assertTrue(sitting.busy(t)); assertEquals(null, sitting.told)
        undone.complete(PutBack(rows = 1)); settle()
        assertFalse("back in the queue, to be filed afresh", sitting.busy(t))
        assertEquals(ReviewQueue.Told("Put back.", "1 payment is as it was.", PillTone.Ok), sitting.told)
        assertEquals("nothing more to take back", null, sitting.takeBack { undone })
    }

    @Test fun `an undo that failed says so and lets the payment go`() {
        val sitting = ReviewSitting()
        val t = row("Asha Verma")
        sitting.filed(t, told, CompletableDeferred(saved(t))); settle()
        val undone = CompletableDeferred<PutBack>()
        sitting.takeBack { undone }
        undone.completeExceptionally(IllegalStateException("not undone")); settle()
        assertEquals(ReviewQueue.notPutBack, sitting.told)
        assertFalse(sitting.busy(t))
    }
}

package app.passbook.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Account
import app.passbook.data.decide
import app.passbook.data.Decisions
import app.passbook.data.PassbookDb
import app.passbook.data.PayeeRule
import app.passbook.data.RuleKeys
import app.passbook.data.Seed
import app.passbook.data.Txn
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Review, on a real ledger held in memory: one tap files a payment and every other payment to its payee, and writes a rule for
 * the payee. That tap can be taken back, and taking it back leaves the rules and every payment exactly as they were. The page is
 * wired as the app wires it ([Decisions]). Every name and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h2400dp-xhdpi", application = android.app.Application::class)
class ReviewUndoTest {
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
            // Someone else, waiting, and one payment long since filed by the owner, as its rule below left it. (A filing applies
            // every rule again, so a payment some rule had not reached yet would be moved, and put back, along with the rest.)
            txn(2, -450_00, "Asha Verma", null, null); txn(1, -180_00, "Cafe Aroma", 3, "you")
            // A rule the owner made earlier for another payee: it must come through untouched.
            dao.upsertRule(PayeeRule(RuleKeys.payee(true, "Cafe Aroma"), "Cafe Aroma", 3, "you"))
        }
    }
    @After fun close() { db.close() }

    private suspend fun txn(day: Int, amount: Long, payee: String?, category: Long?, source: String?) =
        dao.insertTxn(Txn(accountId = 1, postedAt = 1_780_000_000_000L + day * 86_400_000L, amountMinor = amount, payee = payee, payeeRaw = payee, categoryId = category,
            mode = "UPI", reference = "r$day", inStatement = false, cashflowMonth = "2026-06", categorySource = source))

    /** Every payment's category, who chose it and its payee, and every stored rule: all that a filing can change. */
    private data class State(val rows: List<Triple<Long?, String?, String?>>, val rules: List<PayeeRule>)
    private fun state() = runBlocking { State(dao.allTxns().first().sortedBy { it.id }.map { Triple(it.categoryId, it.categorySource, it.payee) }, dao.rules().sortedBy { it.toString() }) }
    private fun megaMart() = runBlocking { dao.allTxns().first().filter { it.payee == "Mega Mart" }.map { it.categoryId } }

    private fun show() = page.setContent {
        PassbookTheme(dark = true) {
            ReviewScreen(dao, onBack = {},
                file = { t, id, all, name -> Decisions.scope.async { Decisions.change(db, t, id, all, name) } },
                undo = { change -> Decisions.scope.async { Decisions.undo(db, change) } },
                openTxn = {}, openList = {})
        }
    }
    private fun seen(text: String) = page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(text: String) = page.waitUntil(10_000) { seen(text) }

    @Test fun `a filing of several payments can be put back exactly as it was`() {
        val before = state()
        show()
        waitFor("4 left")
        page.onNodeWithText("Groceries").performScrollTo().performClick()

        // Filed: the payment on screen and the two others that were waiting, by one rule; and the one the reader had filed follows it.
        waitFor("Asha Verma")
        waitFor("1 left")
        assertTrue(seen("Mega Mart under Groceries, with 2 other payments to the same payee that were waiting"))
        assertTrue(seen("3 transactions filed"))
        page.waitUntil(10_000) { megaMart() == listOf(2L, 2L, 2L, 2L) }
        assertTrue("a rule for the payee was written", runBlocking { dao.rule(RuleKeys.payee(true, "Mega Mart")) } != null)

        page.onNodeWithText("Undo").assertIsDisplayed().performClick()

        waitFor("4 left")
        page.waitUntil(10_000) { state() == before }
        assertEquals("the rules and every payment's category, who chose it and its payee", before, state())
        // The words come a moment after the ledger is back: the undo hands the page what it restored once it has finished.
        waitFor("Put back.")
        assertTrue("it says what came back: the three that were waiting and the one the rule had moved", seen("4 payments are as they were."))
        assertTrue("nothing is counted as filed any more", !seen("transactions filed") && !seen("transaction filed"))
        assertTrue("the offer is gone once taken", !seen("Undo"))
        // And the payment is on screen again, to be filed afresh.
        assertTrue(seen("What was this for?"))
    }

    @Test fun `the offer to undo stays until the next filing, which replaces it`() {
        show()
        waitFor("4 left")
        page.onNodeWithText("Groceries").performScrollTo().performClick()
        waitFor("1 left")
        assertTrue(seen("Undo"))
        // Well past the few seconds a passing message would last.
        page.mainClock.advanceTimeBy(60_000)
        assertTrue("still offered a minute later", seen("Undo") && seen("Mega Mart under Groceries"))

        page.onNodeWithText("Eating out").performScrollTo().performClick()
        waitFor("Nothing left to review")
        assertTrue("the offer is now for the last filing", seen("Asha Verma under Eating out") && !seen("Mega Mart under Groceries"))
        assertEquals("one Undo, for one filing", 1, page.onAllNodesWithText("Undo").fetchSemanticsNodes().size)
    }

    // ---- Undo after a later choice made somewhere else ----

    /** Each payment's category, who chose it and its payee, by id. */
    private fun choices() = runBlocking { dao.allTxns().first().associate { it.id to Triple(it.categoryId, it.categorySource, it.payee) } }
    /** The rules applied once more, as the next filing or sync does. */
    private fun rulePass() = runBlocking { db.withTransaction { dao.applyRules(); dao.applyTxnChoices(); dao.applyTxnIdChoices() } }
    private fun fileThreeUnderGroceries() {
        show()
        waitFor("4 left")
        page.onNodeWithText("Groceries").performScrollTo().performClick()
        waitFor("1 left")
        page.waitUntil(10_000) { megaMart() == listOf(2L, 2L, 2L, 2L) }
    }
    private fun undo() {
        page.onNodeWithText("Undo").assertIsDisplayed().performClick()
        page.waitUntil(10_000) { seen("Put back.") || seen("Nothing put back.") || seen("Not put back.") }
    }

    /**
     * Regression: one of the payments was filed again from its own page, "just this one". Undo set it back to uncategorised while
     * the rule for that one payment stayed, so it moved again at the next pass of the rules.
     */
    @Test fun `Undo leaves alone a payment filed again on its own page since, and says so`() {
        val before = state(); val was = choices()
        fileThreeUnderGroceries()
        val one = runBlocking { dao.allTxns().first().first { it.payee == "Mega Mart" && it.amountMinor == -310_00L } }
        runBlocking { Decisions.change(db, one, 14, applyToSimilar = false) }
        val own = PayeeRule(RuleKeys.txnId(one.id), "", 14, "you")

        undo()

        fun check(at: String) {
            assertEquals("$at: the later choice stands", Triple(14L, "you", "Mega Mart"), choices()[one.id])
            assertEquals("$at: the others are as they were", was - one.id, choices() - one.id)
            assertEquals("$at: the payee's rule is gone and the payment's own rule stays", (before.rules + own).sortedBy { it.toString() }, state().rules)
        }
        check("after Undo")
        rulePass()
        check("after the next pass of the rules")
        assertTrue(seen("Put back."))
        assertTrue("it says what came back and what was left", seen("3 payments are as they were. 1 payment was changed after this filing and is left as it is now."))
        waitFor("3 left")
    }

    /** Regression: the payee's rule was changed from Payees. Undo deleted the newer rule and uncategorised all three. */
    @Test fun `Undo leaves alone a payee whose rule was changed from Payees since, and says so`() {
        fileThreeUnderGroceries()
        // As Payees files a payee: a rule for it, in one transaction.
        runBlocking { db.withTransaction { dao.decide(dao.countedTxnsNow().first { it.payee == "Mega Mart" }, 5, true, null) } }
        page.waitUntil(10_000) { megaMart() == listOf(5L, 5L, 5L, 5L) }
        val later = state()

        undo()

        assertEquals("the newer rule and what it filed stand", later, state())
        rulePass()
        assertEquals("and the next pass of the rules changes nothing", later, state())
        assertTrue(seen("Nothing put back."))
        assertTrue(seen("4 payments and the rule this filing made were changed after it and are left as they are now."))
        assertTrue("nothing came back to the queue", seen("1 left"))
    }
}

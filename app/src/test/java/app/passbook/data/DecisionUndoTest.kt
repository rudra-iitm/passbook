package app.passbook.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Undo of a category change puts back exactly what was there: each row's category and who chose it, and the stored rules
 * (the one the change made is gone, one it replaced is back). Every name and amount here is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DecisionUndoTest {
    private lateinit var db: PassbookDb
    private val dao get() = db.dao()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build()
        runBlocking {
            dao.insertCategories(Seed.categories)
            dao.insertAccounts(listOf(Account(1, "Kaveri Bank Savings", "bank", "4821", 1_00_000_00, 0, "statement", 0)))
            txn(1, -1_299_00, "Corner Depot", 5, "cloud"); txn(2, -80_00, "Corner Depot", 5, "merchant")
            txn(3, -450_00, "Cafe Aroma", 3, "cloud"); txn(4, -200_00, null, null, null)
        }
    }
    @After fun close() { db.close() }

    private suspend fun txn(day: Int, amount: Long, payee: String?, category: Long?, source: String?) =
        dao.insertTxn(Txn(accountId = 1, postedAt = 1_780_000_000_000L + day * 86_400_000L, amountMinor = amount, payee = payee, payeeRaw = payee, categoryId = category,
            mode = "UPI", reference = "r$day", inStatement = false, cashflowMonth = "2026-06", categorySource = source))

    private data class State(val rows: List<Triple<Long?, String?, String?>>, val rules: List<PayeeRule>)
    private suspend fun state() = State(dao.allTxns().first().sortedBy { it.id }.map { Triple(it.categoryId, it.categorySource, it.payee) }, dao.rules())
    private suspend fun row(payee: String?) = dao.allTxns().first().first { it.payee == payee }

    @Test fun anAutomaticCategoryChangedForThePayeeComesBackAsItWas() = runBlocking {
        val before = state()
        val change = Decisions.change(db, row("Corner Depot"), 2)
        assertEquals(listOf(2L, 2L), dao.allTxns().first().filter { it.payee == "Corner Depot" }.map { it.categoryId })
        assertEquals("you", row("Corner Depot").categorySource)
        assertEquals("both payments are back, and nothing was left", PutBack(rows = 2), Decisions.undo(db, CompletableDeferred(change)))
        assertEquals(before, state())
    }

    @Test fun aOneOffChangeComesBackAsItWas() = runBlocking {
        val before = state()
        val change = Decisions.change(db, row("Cafe Aroma"), 14, applyToSimilar = false)
        assertEquals("you", row("Cafe Aroma").categorySource)
        Decisions.undo(db, CompletableDeferred(change))
        assertEquals(before, state())
    }

    @Test fun aOneOffNameAndCategoryForAnUnnamedPaymentComeBackAsTheyWere() = runBlocking {
        val before = state()
        val t = dao.allTxns().first().first { it.payee == null }
        val change = Decisions.change(db, t, 3, applyToSimilar = false, name = "Tea stall")
        assertEquals("Tea stall", dao.txn(t.id).first()?.payee)
        Decisions.undo(db, CompletableDeferred(change))
        assertEquals(before, state())
    }

    @Test fun aRuleThatWasThereBeforeIsPutBack() = runBlocking {
        dao.upsertRule(PayeeRule(RuleKeys.payee(true, "Corner Depot"), "Corner Depot", 13, "you")); dao.applyRules()
        val before = state()
        val change = Decisions.change(db, row("Corner Depot"), 2)
        Decisions.undo(db, CompletableDeferred(change))
        assertEquals(before, state())
        assertEquals(13L, dao.rules().single().categoryId)
    }

    @Test fun onlyThisPaymentToANamedPayeeLeavesItsOtherPaymentsAndRulesAlone() = runBlocking {
        val before = state()
        val t = dao.allTxns().first().first { it.payee == "Corner Depot" && it.amountMinor == -80_00L }
        val change = Decisions.change(db, t, 18, applyToSimilar = false)
        val depot = dao.allTxns().first().filter { it.payee == "Corner Depot" }.associate { it.amountMinor to it.categoryId }
        assertEquals(18L, depot[-80_00L]); assertEquals(5L, depot[-1_299_00L])
        assertEquals(listOf(RuleKeys.txnId(t.id)), dao.rules().map { it.key })
        Decisions.undo(db, CompletableDeferred(change))
        assertEquals(before, state())
    }

    // ---- An undo puts back only what still stands as its change left it. A later choice made elsewhere is not its to take away. ----

    private suspend fun depot(amount: Long) = dao.allTxns().first().first { it.payee == "Corner Depot" && it.amountMinor == amount }
    private suspend fun choice(id: Long) = dao.txn(id).first()!!.let { it.categoryId to it.categorySource }
    /** The rules applied once more, as the next change or sync does. */
    private suspend fun rulePass() { dao.applyRules(); dao.applyTxnChoices(); dao.applyTxnIdChoices() }

    /**
     * Regression: a payment the change had moved was filed again by itself, under another category. Undo put it back to what it
     * was before both, while the rule for that one payment stayed, so the next pass of the rules moved it once more.
     */
    @Test fun aPaymentFiledAloneSinceKeepsItsOwnChoiceAndRule() = runBlocking {
        val change = Decisions.change(db, depot(-80_00), 2)                      // both payments to the payee, by a rule
        val big = depot(-1_299_00)
        Decisions.change(db, big, 14, applyToSimilar = false)                    // then the other one alone, from its own page
        assertEquals("one put back, one left as it is now", PutBack(rows = 1, rowsLeft = 1), Decisions.undo(db, CompletableDeferred(change)))
        assertEquals("the later choice stands", 14L to "you", choice(big.id))
        assertEquals("the other payment is as it was", 5L to "merchant", choice(depot(-80_00).id))
        assertEquals("only the payee's rule is gone", listOf(RuleKeys.txnId(big.id)), dao.rules().map { it.key })
        val settled = state()
        rulePass()
        assertEquals("the next pass of the rules changes nothing", settled, state())
    }

    /** The same, when the later choice happens to be the category the change gave: the row reads as the change left it, but it has a rule of its own now. */
    @Test fun aPaymentFiledAloneSinceUnderTheSameCategoryKeepsItToo() = runBlocking {
        val change = Decisions.change(db, depot(-80_00), 2)
        val big = depot(-1_299_00)
        Decisions.change(db, big, 2, applyToSimilar = false)
        assertEquals(PutBack(rows = 1, rowsLeft = 1), Decisions.undo(db, CompletableDeferred(change)))
        assertEquals(2L to "you", choice(big.id))
        assertEquals(5L to "merchant", choice(depot(-80_00).id))
        val settled = state()
        rulePass()
        assertEquals("the next pass of the rules changes nothing", settled, state())
    }

    /** The payment the change was made on, filed alone afterwards: its own rule is under a key the change had looked at, and is not taken away. */
    @Test fun theVeryPaymentChangedForItsPayeeThenAloneKeepsItsOwnRule() = runBlocking {
        val small = depot(-80_00)
        val change = Decisions.change(db, small, 2)
        Decisions.change(db, small, 14, applyToSimilar = false)
        assertEquals(PutBack(rows = 1, rowsLeft = 1), Decisions.undo(db, CompletableDeferred(change)))
        assertEquals(14L to "you", choice(small.id))
        assertEquals(5L to "cloud", choice(depot(-1_299_00).id))
        assertEquals(listOf(RuleKeys.txnId(small.id)), dao.rules().map { it.key })
    }

    /** Regression: the payee's rule was replaced after the change. Undo deleted the newer rule and put every payment back. */
    @Test fun aPayeeRuleReplacedSinceStaysWithWhatItFiled() = runBlocking {
        val change = Decisions.change(db, depot(-80_00), 2)
        val again = depot(-80_00)
        db.withTransaction { dao.decide(again, 13) }                             // as Payees files a payee
        val later = state()
        assertEquals("nothing put back: both payments and the payee's rule are left", PutBack(rows = 0, rowsLeft = 2, ruleLeft = true), Decisions.undo(db, CompletableDeferred(change)))
        assertEquals(later, state())
        assertEquals(13L, dao.rules().single().categoryId)
    }

    @Test fun anUndoTappedBeforeTheChangeIsSavedStillUndoesIt() = runBlocking {
        val before = state()
        val t = row("Corner Depot")
        // The undo is asked for while the change is still on its way: it waits for the change, then puts everything back.
        val pending = async(start = kotlinx.coroutines.CoroutineStart.LAZY) { Decisions.change(db, t, 2) }
        val undo = launch { Decisions.undo(db, pending) }
        pending.start()
        undo.join()
        assertEquals(before, state())
    }
}

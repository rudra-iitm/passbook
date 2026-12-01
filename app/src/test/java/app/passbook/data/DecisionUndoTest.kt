package app.passbook.data

import androidx.room.Room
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
        Decisions.undo(db, CompletableDeferred(change))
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

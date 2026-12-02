package app.passbook.ask

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.Categories
import app.passbook.data.CategoryBook
import app.passbook.data.CategoryLedger
import app.passbook.data.FakeData
import app.passbook.data.PassbookDb
import app.passbook.data.decide
import app.passbook.data.rolledBreakdown
import app.passbook.data.rolledSpend
import app.passbook.data.rolledUp
import app.passbook.ui.Budgets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * With subcategories in the sample ledger, every figure agrees: Home's total, the breakdown's rows, the budget's spent and the chatbot's
 * total; a question naming a parent counts its subcategories, one naming a subcategory counts only it; and the owner's category names
 * never reach a model. Names are the sample's own and invented ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CategoryAskTest {
    private lateinit var db: PassbookDb
    private val today = LocalDate.of(2026, 12, 15)
    private val transport = 4L
    private val office = CategoryBook().add("Office travel", transport) as CategoryBook.Edit.Done
    private val home = office.book.add("Home office", null, "expense") as CategoryBook.Edit.Done
    private val book = home.book

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close(); Categories.book.value = CategoryBook() }

    private fun money(o: Outcome) = ((o as Outcome.Answered).answer.figure as Figure.Money).minor

    /** The sample ledger with every Auto ride filed under Office travel and one November payment under Home office. */
    private suspend fun ledger(): Ledger {
        FakeData.seedIfEmpty(db.dao(), today)
        CategoryLedger.sync(db.dao(), book)
        Categories.book.value = book
        val rows = db.dao().allTxns().first()
        db.dao().decide(rows.first { it.payee == "Auto ride" }, office.id, applyToSimilar = true)
        // A payment with no refund matched to it: moving a refunded one alone, without the rebuild that moves its refund too, is another matter.
        val refunded = rows.filter { it.categorySource == "refund" }.mapNotNull { it.payeeRaw }.toSet()
        db.dao().decide(rows.first { it.amountMinor < 0 && it.categoryKind == "expense" && it.categoryId != transport && it.payeeRaw != null && it.payeeRaw !in refunded && it.cashflowMonth == "2026-11" }, home.id, applyToSimilar = false)
        return Ledger(db.dao().everyTxn().first(), db.dao().accounts().first(), today, categories = book)
    }

    @Test fun homeTheBreakdownTheBudgetAndAskAgree() = runBlocking {
        val before = run { FakeData.seedIfEmpty(db.dao(), today); listOf("2026-12", "2026-11").associateWith { m -> db.homeDao().spend(listOf(m)).first() } }
        val l = ledger()
        assertTrue(l.rows.count { it.categoryId == office.id } >= 3)
        for (m in listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11))) {
            val months = listOf(m.toString()); val p = Period.Month(m)
            val total = db.homeDao().rolledSpend(months, flowOf(book)).first()
            // Filing payments under a subcategory did not change the month's spending.
            assertEquals("$m total as before", before.getValue(m.toString()), total)
            val breakdown = db.homeDao().rolledBreakdown(months, flowOf(book)).first()
            assertEquals("$m breakdown sum", total, breakdown.sumOf { it.totalMinor })
            assertFalse("no subcategory has a line of its own", breakdown.any { it.categoryId == office.id })
            assertEquals("$m budget", total, Budgets.spent(db.homeDao().spendRows(months).first()))
            assertEquals("$m Ask", total, money(Executor.run(AskQuery(Intent.Total, Measure.Spending, p), l)))
            // Each top-level category, its subcategories inside it, as Home has it; by category lists the same.
            for (c in breakdown) assertEquals("${c.name} $m", c.totalMinor, money(Executor.run(AskQuery(Intent.Total, Measure.Spending, p, filters = Filters(categories = listOf(c.name ?: "Uncategorised"))), l)))
            val top = (Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Category, n = 50), l) as Outcome.Answered).answer
            assertEquals(breakdown.map { (it.name ?: "Uncategorised") to it.totalMinor }.toSet(), top.items.map { it.label to it.minor }.toSet())
            // A subcategory alone: the figure of its own page.
            val line = db.homeDao().rolledUp(months, flowOf(book)).first().single { it.categoryId == transport }
            val part = line.parts.single { it.categoryId == office.id }
            assertEquals(part.totalMinor, money(Executor.run(AskQuery(Intent.Total, Measure.Spending, p, filters = Filters(categories = listOf("Office travel"))), l)))
            // Transport by subcategory: the split on its page.
            val split = (Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Subcategory, n = 50, filters = Filters(categories = listOf("Transport"))), l) as Outcome.Answered).answer
            assertEquals(line.parts.map { Categories.partName(it, book) to it.totalMinor }.toSet(), split.items.map { it.label to it.minor }.toSet())
        }
        // Rebuilding the table from the book changes no figure.
        CategoryLedger.sync(db.dao(), book)
        assertEquals(before.getValue("2026-12"), db.homeDao().rolledSpend(listOf("2026-12"), flowOf(book)).first())
    }

    @Test fun theRulesReadTheOwnersCategoriesOnThePhone() = runBlocking {
        val l = ledger()
        val known = Rules.Known.of(l)
        assertEquals(listOf("Office travel", "Home office"), known.categories)
        fun read(q: String) = (Rules.parse(q, today, known) as Rules.Understood).query
        // "office travel" is the subcategory, not Travel with "office" left over.
        val q = read("how much on office travel this month")
        assertEquals(listOf("Office travel"), q.filters.categories)
        val t = read("how much on transport this month")
        assertEquals(listOf("Transport"), t.filters.categories)
        val months = listOf("2026-12")
        val line = db.homeDao().rolledUp(months, flowOf(book)).first().single { it.categoryId == transport }
        assertEquals(line.totalMinor, money(Executor.run(t, l)))
        assertEquals(line.parts.single { it.categoryId == office.id }.totalMinor, money(Executor.run(q, l)))
        assertEquals(listOf("Home office"), read("spent on home office in november").filters.categories)
        val split = read("transport by subcategory this month")
        assertEquals(GroupBy.Subcategory, split.by); assertEquals(listOf("Transport"), split.filters.categories)
        // Without the owner's names known, the same words are not a category at all.
        assertTrue((Rules.parse("how much on office travel this month", today, Rules.Known()) as? Rules.Understood)?.query?.filters?.categories.orEmpty().none { it == "Office travel" })
    }

    @Test fun theOwnersCategoryNamesReachAModelOnlyAsPlaceholders() = runTest {
        val known = Rules.Known(categories = listOf("Office travel", "Home office"))
        val cloud = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"average","measure":"spending","period":{"named":"last_month"},"per":"week","filters":{"category":["CATEGORY_1"]}}"""))
        val r = Interpreter(listOf(cloud)).interpret("roughly what did office travel cost me each week last month, honestly", null, today, known)
        assertTrue(cloud.prompts.isNotEmpty())
        cloud.prompts.forEach { p -> listOf("office travel", "home office").forEach { w -> assertFalse("\"$w\" in prompt", p.contains(w, ignoreCase = true)) } }
        assertTrue(cloud.prompts.first().contains("CATEGORY_1"))
        // The placeholder comes back as the owner's name.
        assertEquals(listOf("Office travel"), ((r as Interpreter.Read).query.filters.categories))
        // A follow-up whose earlier query names one: scrubbed too.
        val again = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"unsupported":"test"}"""))
        Interpreter(listOf(again)).interpret("and what about it per day over the quarter, in a sentence", AskQuery(Intent.Total, Measure.Spending, filters = Filters(categories = listOf("Home office"))), today, known)
        again.prompts.forEach { p -> assertFalse(p.contains("home office", ignoreCase = true)) }
        // A model that writes an owner's name of its own is not believed: only names it was given as placeholders.
        val bold = FakeModel(Source.Cloud, mutableListOf("""{"v":1,"intent":"total","measure":"spending","filters":{"category":["Home office"]}}""", """{"v":1,"intent":"total","measure":"spending","filters":{"category":["Home office"]}}"""))
        val refused = Interpreter(listOf(bold)).interpret("what is the total for that thing i set up, approximately speaking", null, today, known)
        assertTrue(refused is Interpreter.NotRead)
    }
}

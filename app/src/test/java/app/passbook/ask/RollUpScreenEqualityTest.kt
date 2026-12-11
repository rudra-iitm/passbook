package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.Categories
import app.passbook.data.CategoryBook
import app.passbook.data.CategoryLedger
import app.passbook.data.rolledBreakdown
import app.passbook.data.rolledSpend
import app.passbook.data.rolledUp
import app.passbook.ui.Budgets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
 * Categories with the owner's own subcategories: a question naming the parent gives the rolled-up figure Home, the breakdown, the
 * category's page and the budget show, and a question naming the child gives the figure of its own page. The ledger is a small one
 * written by hand: a built-in category (Transport) with two subcategories, a category of the owner's own with one, a refund matched
 * inside a subcategory, a refund left in the parent after its payment was filed under a subcategory (so the split no longer adds up
 * to the parent, which every figure must agree about), a refund that came the month after, a row on an account left out of spending
 * and a row not counted. Invented names and amounts; today is 15 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RollUpScreenEqualityTest {
    private lateinit var b: ScreenBook
    private val today = LocalDate.of(2026, 12, 15)
    private val transport = 4L; private val shopping = 5L; private val salary = 8L; private val cardBill = 10L
    private val school = CategoryBook().add("School run", transport) as CategoryBook.Edit.Done
    private val cabs = school.book.add("Night cabs", transport) as CategoryBook.Edit.Done
    private val pottery = cabs.book.add("Pottery", null) as CategoryBook.Edit.Done
    private val clay = pottery.book.add("Clay and glaze", pottery.id) as CategoryBook.Edit.Done
    private val book = clay.book

    @Before fun open() { b = ScreenBook() }
    @After fun close() { b.close(); Categories.book.value = CategoryBook() }

    private fun dec(d: Int) = LocalDate.of(2026, 12, d)
    private fun nov(d: Int) = LocalDate.of(2026, 11, d)

    private suspend fun ledger(): Ledger {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(dec(14)), "alert email", null),
            Account(2, "Larch Card", "card", "8043", -6_420_50, b.at(dec(14)), "alert email", null),
            Account(3, "Pebble Wallet", "bank", "0077", 1_200_00, b.at(dec(1)), "you", null, countInSpend = false))
        CategoryLedger.sync(b.dao, book)
        Categories.book.value = book
        // December. Transport's own payments, with a refund left in Transport whose payment was since filed under School run.
        b.add(1, dec(1), -450_00, "Ferry Pass", transport); b.add(1, dec(9), -300_00, "Bus Card Top-up", transport)
        b.add(1, dec(8), 900_00, "Marigold Vans", transport, source = "refund")
        b.add(1, dec(3), -1_800_00, "Marigold Vans", school.id); b.add(1, dec(10), -1_800_00, "Marigold Vans", school.id); b.add(1, dec(7), -900_00, "Marigold Vans", school.id)
        b.add(2, dec(5), -640_50, "Lantern Cabs", cabs.id)
        b.refund(2, dec(14), 820_00, "Lantern Cabs", b.add(2, dec(12), -820_00, "Lantern Cabs", cabs.id))
        b.add(2, dec(6), -2_200_00, "Kiln Studio", pottery.id); b.add(2, dec(8), -760_25, "Slip and Wheel", clay.id)
        b.add(2, dec(2), -1_150_00, "Brindle Books", shopping); b.add(1, dec(11), -310_00, "Q-Mart 88", null)
        b.add(3, dec(4), -500_00, "Marigold Vans", school.id)                       // on the wallet, which is left out of spending
        b.notCounted(b.add(2, dec(13), -999_00, "Lantern Cabs", cabs.id))
        b.add(1, dec(1), 95_000_00, "Tidewater Works", salary, mode = "NEFT"); b.add(1, dec(10), -5_000_00, "Larch Card", cardBill)
        // November. A Night cabs payment refunded on 3 December: the refund is filed back in November.
        b.add(1, nov(4), -700_00, "Ferry Pass", transport)
        b.add(1, nov(5), -1_800_00, "Marigold Vans", school.id); b.add(1, nov(19), -1_800_00, "Marigold Vans", school.id)
        b.add(2, nov(21), -410_00, "Lantern Cabs", cabs.id)
        b.refund(2, dec(3), 1_300_00, "Lantern Cabs", b.add(2, nov(28), -1_300_00, "Lantern Cabs", cabs.id))
        b.add(2, nov(15), -540_00, "Slip and Wheel", clay.id); b.add(2, nov(20), -2_999_00, "Brindle Books", shopping)
        b.add(1, nov(1), 95_000_00, "Tidewater Works", salary, mode = "NEFT")
        return Ledger(b.rows(), b.accounts(), today, titles = emptyMap())
    }

    private fun spent(l: Ledger, p: Period, category: String? = null) = Executor.run(AskQuery(Intent.Total, Measure.Spending, p, filters = Filters(categories = listOfNotNull(category))), l)

    @Test fun aParentAndItsChildEachGiveTheirOwnPagesFigure() = runBlocking {
        val l = ledger()
        // The refund that came on 3 December was filed in November, under Night cabs, by the build's own update.
        assertEquals("2026-11" to cabs.id, l.rows.single { it.amountMinor == 1_300_00L }.let { it.cashflowMonth to it.categoryId })
        for (m in listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11))) {
            val months = listOf(m.toString()); val p = Period.Month(m)
            // Home's figure, the breakdown's rows added up, and the budget's "spent".
            val total = b.home.rolledSpend(months).first()
            assertTrue("$m spends something", total > 0)
            assertEquals("$m Ask", total, spent(l, p).paise)
            assertEquals("$m budget", total, Budgets.spent(b.home.spendRows(months).first()))
            val breakdown = b.home.rolledBreakdown(months).first()
            assertEquals("$m breakdown adds up", total, breakdown.sumOf { it.totalMinor })
            val top = Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Category, n = 50), l).answered
            assertEquals("$m by category", breakdown.map { (it.name ?: "Uncategorised") to it.totalMinor }, top.items.map { it.label to it.minor })

            val lines = b.home.rolledUp(months).first()
            assertTrue("$m has a split", lines.any { it.parts.isNotEmpty() })
            for (line in lines) {
                val name = line.name ?: "Uncategorised"
                // Asked at the parent: the category page's figure, its payments counted once each, and the very rows its page lists.
                val parent = spent(l, p, name)
                assertEquals("$name $m", line.totalMinor, parent.paise)
                assertEquals("$name $m payments", line.count, (Executor.run(AskQuery(Intent.Count, Measure.Spending, p, filters = Filters(categories = listOf(name))), l).answered.figure as Figure.Count).n)
                val ids = line.categoryId?.let { id -> listOf(id) + (if (book.parentOf(id) == null) book.children(id).map { it.id } else emptyList()) }
                val page = if (ids == null) b.home.spendTxns(months, null).first() else b.home.spendTxnsIn(months, ids).first()
                assertEquals("$name $m rows", page.map { it.id }.sorted(), parent.answered.rows.map { it.id }.sorted())
                // Asked at the child: the figure of the subcategory's own page, and its rows.
                for (part in line.parts.filter { !it.own }) {
                    val child = book.name(part.categoryId)!!
                    val asked = spent(l, p, child)
                    assertEquals("$child $m", part.totalMinor, asked.paise)
                    assertEquals("$child $m rows", b.home.spendTxnsIn(months, listOf(part.categoryId!!)).first().map { it.id }.sorted(), asked.answered.rows.map { it.id }.sorted())
                }
                // The parent split by subcategory: the parts its page draws, "Other <parent>" for its own payments.
                if (line.parts.isNotEmpty()) {
                    val split = Executor.run(AskQuery(Intent.Top, Measure.Spending, p, by = GroupBy.Subcategory, n = 50, filters = Filters(categories = listOf(name))), l).answered
                    assertEquals("$name $m split", line.parts.map { Categories.partName(it, book) to it.totalMinor }.toSet(), split.items.map { it.label to it.minor }.toSet())
                }
            }
        }
        // December's Transport is the case that matters: its split does not add up to it, and Ask says the parent's figure, not the parts'.
        val transportLine = b.home.rolledUp(listOf("2026-12")).first().single { it.categoryId == transport }
        assertFalse(Categories.splitAddsUp(transportLine))
        assertEquals(setOf("School run", "Night cabs"), transportLine.parts.map { Categories.partName(it, book) }.toSet())
    }

    @Test fun theBudgetsLinesAreTheFiguresAskGivesForEachCategory() = runBlocking {
        val l = ledger()
        val now = b.home.spendRows(listOf("2026-12")).first(); val last = b.home.spendRows(listOf("2026-11")).first()
        val lines = Budgets.lines(now, last, today, emptyMap())
        assertEquals(setOf("Transport", "Pottery", "Shopping", Budgets.UNSORTED), lines.map { it.name }.toSet())
        for (line in lines) {
            val name = if (line.name == Budgets.UNSORTED) "Uncategorised" else line.name
            assertEquals("${line.name} this month", line.now, spent(l, Period.Named(NamedPeriod.ThisMonth), name).paise)
            assertEquals("${line.name} last month", line.lastWhole, spent(l, Period.Named(NamedPeriod.LastMonth), name).paise)
        }
    }

    /** The same questions as they are typed, and as full context asks them through a tool. */
    @Test fun typedAndToolQuestionsAtTheParentAndTheChildAgreeToo() = runBlocking {
        val l = ledger()
        val known = Rules.Known.of(l)
        fun read(q: String) = (Rules.parse(q, today, known) as Rules.Understood).query
        val line = b.home.rolledUp(listOf("2026-12")).first().single { it.categoryId == transport }
        val part = line.parts.single { it.categoryId == school.id }
        assertEquals(line.totalMinor, Executor.ask(read("how much on transport this month"), l).paise)
        assertEquals(part.totalMinor, Executor.ask(read("how much on school run this month"), l).paise)
        val period = JSONObject().put("month", "2026-12")
        fun asked(category: String) = figureOf(tool(l, "query_total", JSONObject().put("period", period).put("filters", JSONObject().put("category", JSONArray().put(category)))))
        assertEquals(line.totalMinor, asked("Transport"))
        assertEquals(part.totalMinor, asked("School run"))
        val own = b.home.rolledUp(listOf("2026-12")).first().single { it.categoryId == pottery.id }
        assertEquals(own.totalMinor, asked("Pottery"))
        assertEquals(own.parts.single { it.categoryId == clay.id }.totalMinor, asked("Clay and glaze"))
        // The context pack's month figures are Home's, subcategories inside their parents.
        val pack = ContextPack.build(l).getJSONArray("months").getJSONObject(0)
        assertEquals("2026-12", pack.getString("month"))
        assertEquals(b.home.rolledSpend(listOf("2026-12")).first(), paiseOf(pack.get("spending")))
        val byCategory = pack.getJSONObject("spending_by_category")
        for (c in b.home.rolledBreakdown(listOf("2026-12")).first()) assertEquals(c.name, c.totalMinor, paiseOf(byCategory.get(c.name ?: "Uncategorised")))
    }
}

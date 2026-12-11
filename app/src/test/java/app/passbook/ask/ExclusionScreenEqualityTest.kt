package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.CashFlow
import app.passbook.data.rolledBreakdown
import app.passbook.data.rolledSpend
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/**
 * A payment left out of a question ("except the ₹4,500 at Saffron Feast") gives the figure the screens show once that payment is
 * left out of them: marked "Not counted", with the refund matched to it, which is the only way a screen leaves a payment out. Checked
 * for spending, for money in, money out and the net, and for one month compared with another, where the payment sits in one month and
 * part of it came back in the next. Each figure is worked out twice: by Ask on the whole ledger with the payment left out of the
 * question, and by Home's and the cash-flow page's own queries after the rows are taken out of the ledger. Invented names and
 * amounts; today is 15 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ExclusionScreenEqualityTest {
    private lateinit var b: ScreenBook
    private val today = LocalDate.of(2026, 12, 15)
    private val dec = YearMonth.of(2026, 12); private val nov = YearMonth.of(2026, 11)
    private val rent = 1L; private val eating = 3L; private val shopping = 5L; private val salary = 8L; private val otherIncome = 17L

    // The payments a question leaves out, and the refunds matched to them.
    private var feast = 0L; private var feastBack = 0L; private var supper = 0L; private var supperBack = 0L; private var gift = 0L

    @Before fun open() { b = ScreenBook() }
    @After fun close() { b.close() }

    private fun day(m: YearMonth, d: Int) = m.atDay(d)

    private suspend fun seed() {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 61_240_00, b.at(day(dec, 14)), "alert email", null),
            Account(2, "Larch Card", "card", "8043", -9_180_00, b.at(day(dec, 14)), "alert email", null))
        // November: a dinner of ₹4,500, of which ₹1,500 came back on 2 December and was filed in November with it.
        b.add(1, day(nov, 1), -22_000_00, "Maple Court", rent, mode = "NEFT"); b.add(1, day(nov, 1), 88_000_00, "Tidewater Works", salary, mode = "NEFT")
        b.add(2, day(nov, 6), -1_240_00, "Tamarind Table", eating); b.add(2, day(nov, 18), -860_00, "Tamarind Table", eating); b.add(1, day(nov, 20), -380_00, "Copper Kettle", eating)
        feast = b.add(2, day(nov, 22), -4_500_00, "Saffron Feast", eating)
        feastBack = b.refund(2, day(dec, 2), 1_500_00, "Saffron Feast", feast)
        gift = b.add(1, day(nov, 10), 2_000_00, "Ishaan P", otherIncome)
        b.add(2, day(nov, 25), -2_999_00, "Brindle Books", shopping)
        // December: a supper refunded in full six days later.
        b.add(1, day(dec, 1), -22_000_00, "Maple Court", rent, mode = "NEFT"); b.add(1, day(dec, 1), 88_000_00, "Tidewater Works", salary, mode = "NEFT")
        b.add(2, day(dec, 3), -990_00, "Tamarind Table", eating); b.add(1, day(dec, 9), -450_00, "Copper Kettle", eating)
        supper = b.add(2, day(dec, 5), -3_200_00, "Saffron Feast", eating)
        supperBack = b.refund(2, day(dec, 11), 3_200_00, "Saffron Feast", supper)
        b.add(2, day(dec, 4), -1_150_00, "Brindle Books", shopping)
    }

    private suspend fun ledger() = Ledger(b.rows(), b.accounts(), today, titles = emptyMap())
    /**
     * A month's figure with [x] left out. Run as a follow-up runs ([Executor.run]): asked outright of a month the payment is not in,
     * Ask asks back which payment was meant and gives no figure at all, which [aPaymentNamedInAMonthItIsNotInIsAskedBack] checks.
     */
    private fun total(l: Ledger, m: Measure, p: Period, x: Exclude = Exclude(), f: Filters = Filters()) = Executor.run(AskQuery(Intent.Total, m, p, filters = f, exclude = x), l).paise

    /** What Ask says about each month with [x] left out of the question, before anything is taken out of the ledger. */
    private class Asked(val spent: Map<YearMonth, Long>, val moneyIn: Map<YearMonth, Long>, val net: Map<YearMonth, Long>, val eatingOut: Map<YearMonth, Long>, val compare: Answer, val changes: Map<String, Pair<Long, Long>>)

    private fun asked(l: Ledger, x: Exclude, json: JSONObject): Asked {
        val months = listOf(dec, nov)
        val cmp = tool(l, "query_compare", JSONObject().put("period", JSONObject().put("month", "2026-12")).put("compare_to", JSONObject().put("month", "2026-11")).also { if (json.length() > 0) it.put("exclude", json) })
        val changes = cmp.optJSONArray("changes_by_category")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.associate { it.getString("category") to (paiseOf(it.get("now")) to paiseOf(it.get("before"))) } }.orEmpty()
        return Asked(months.associateWith { total(l, Measure.Spending, Period.Month(it), x) }, months.associateWith { total(l, Measure.Income, Period.Month(it), x) },
            months.associateWith { total(l, Measure.Net, Period.Month(it), x) },
            months.associateWith { total(l, Measure.Spending, Period.Month(it), x, Filters(categories = listOf("Eating out"))) },
            Executor.ask(AskQuery(Intent.Compare, Measure.Spending, Period.Month(dec), compareTo = Period.Month(nov), exclude = x), l).answered, changes)
    }

    /** The screens' figures for the ledger as it now stands, checked against what Ask said with the rows left out of the question. */
    private suspend fun assertScreensSay(a: Asked, what: String) {
        val spend = listOf(dec, nov).associateWith { b.home.rolledSpend(listOf(it.toString())).first() }
        val flow = listOf(dec, nov).associateWith { CashFlow.of(b.home.flowRows(listOf(it.toString())).first()) }
        for (m in listOf(dec, nov)) {
            assertEquals("$what: spending $m", spend.getValue(m), a.spent.getValue(m))
            assertEquals("$what: money in $m", flow.getValue(m).inMinor, a.moneyIn.getValue(m))
            assertEquals("$what: net $m", flow.getValue(m).netMinor, a.net.getValue(m))
            // Money out, as Home's cash-flow card has it: here every payment out is spending, so it is the month's spending.
            assertEquals("$what: money out $m", flow.getValue(m).outMinor, a.spent.getValue(m))
            val eating = b.home.rolledBreakdown(listOf(m.toString())).first().firstOrNull { it.name == "Eating out" }?.totalMinor ?: 0L
            assertEquals("$what: eating out $m", eating, a.eatingOut.getValue(m))
        }
        // December compared with November: both months' figures, and the difference said in words.
        assertEquals("$what: compare, this month", spend.getValue(dec), (a.compare.figure as Figure.Money).minor)
        assertEquals("$what: compare, both months", listOf(spend.getValue(dec), spend.getValue(nov)), a.compare.items.map { it.minor })
        assertEquals("$what: compare, difference", kotlin.math.abs(spend.getValue(dec) - spend.getValue(nov)), a.compare.stated.first().minor)
        // What full context is told changed, category by category: each is the breakdown's figure for that month.
        val now = b.home.rolledBreakdown(listOf("2026-12")).first().associate { (it.name ?: "Uncategorised") to it.totalMinor }
        val before = b.home.rolledBreakdown(listOf("2026-11")).first().associate { (it.name ?: "Uncategorised") to it.totalMinor }
        val changed = (now.keys + before.keys).filter { now[it] != before[it] }.associateWith { (now[it] ?: 0L) to (before[it] ?: 0L) }
        assertEquals("$what: changes by category", changed, a.changes)
    }

    @Test fun aPaymentLeftOutOfAQuestionIsThatPaymentAndItsRefundTakenOutOfTheScreens() = runBlocking {
        seed()
        val l = ledger()
        // With nothing left out, Ask and the screens agree to begin with.
        assertScreensSay(asked(l, Exclude(), JSONObject()), "nothing left out")
        val whole = total(l, Measure.Spending, Period.Month(nov))

        // Left out by id (what a tapped row or a tool result gives), and by payee with its amount (what is typed).
        val byId = asked(l, Exclude(ids = listOf(feast)), JSONObject().put("id", JSONArray().put(feast)))
        val bySize = asked(l, Exclude(payees = listOf("saffron feast"), minMinor = 4_500_00, maxMinor = 4_500_00), JSONObject().put("payee", JSONArray().put("Saffron Feast")).put("amount", 4500))
        // Leaving the payment out and keeping its refund would take ₹1,500 off the rest of November's eating out: it must not.
        assertEquals(whole - 3_000_00, byId.spent.getValue(nov))
        // Asked outright, as typed or as a tool asks, November's figure is the same one.
        assertEquals(byId.spent.getValue(nov), Executor.ask(AskQuery(Intent.Total, Measure.Spending, Period.Month(nov), exclude = Exclude(ids = listOf(feast))), l).paise)
        assertEquals(bySize.spent.getValue(nov), figureOf(tool(l, "query_total", JSONObject().put("period", JSONObject().put("month", "2026-11")).put("exclude", JSONObject().put("payee", JSONArray().put("Saffron Feast")).put("amount", 4500)))))
        b.notCounted(feast, feastBack)
        assertScreensSay(byId, "the dinner, by id")
        assertScreensSay(bySize, "the dinner, by payee and amount")
        // The ledger now holds the dinner as "Not counted": asked plainly, Ask agrees with the screens again.
        assertScreensSay(asked(ledger(), Exclude(), JSONObject()), "the dinner not counted")
    }

    @Test fun twoPaymentsInTwoMonthsLeftOutTogetherAndMoneyInLeftOutToo() = runBlocking {
        seed()
        val l = ledger()
        // Both Saffron Feast payments, named by the payee alone: the payments and what came back from them.
        val both = asked(l, Exclude(payees = listOf("saffron feast")), JSONObject().put("payee", JSONArray().put("Saffron Feast")))
        val ids = asked(l, Exclude(ids = listOf(feast, supper)), JSONObject().put("id", JSONArray().put(feast).put(supper)))
        // Money in, leaving out what a friend sent: asked of money in, the amount names the payment in.
        val income = Executor.ask(AskQuery(Intent.Total, Measure.Income, Period.Month(nov), exclude = Exclude(payees = listOf("ishaan"), minMinor = 2_000_00, maxMinor = 2_000_00)), l).paise
        assertNotEquals(total(l, Measure.Income, Period.Month(nov)), income)

        b.notCounted(feast, feastBack, supper, supperBack)
        assertScreensSay(both, "both payments, by payee")
        assertScreensSay(ids, "both payments, by id")
        // December's supper came back in full, so leaving it out with its refund leaves December as it was; leaving out the supper alone would not.
        assertTrue(both.eatingOut.getValue(dec) > 0)

        b.notCounted(gift)
        assertEquals(CashFlow.of(b.home.flowRows(listOf("2026-11")).first()).inMinor, income)
    }

    /** No figure is given as though something had been left out when the payment named is not in the month asked about. */
    @Test fun aPaymentNamedInAMonthItIsNotInIsAskedBack() = runBlocking {
        seed()
        val l = ledger()
        assertTrue(Executor.ask(AskQuery(Intent.Total, Measure.Spending, Period.Month(dec), exclude = Exclude(ids = listOf(feast))), l) is Outcome.Clarify)
        assertTrue(Executor.ask(AskQuery(Intent.Total, Measure.Spending, Period.Month(dec), exclude = Exclude(payees = listOf("saffron feast"), minMinor = 4_500_00, maxMinor = 4_500_00)), l) is Outcome.Clarify)
        // The refund of November's dinner arrived in December but is November's: December, asked plainly, is Home's December.
        assertEquals(b.home.rolledSpend(listOf("2026-12")).first(), total(l, Measure.Spending, Period.Month(dec)))
    }
}

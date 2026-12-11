package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.CashFlow
import app.passbook.data.MoneyTime
import app.passbook.data.TxnRow
import app.passbook.ui.Budgets
import app.passbook.ui.DayHeader
import app.passbook.ui.LedgerQuery
import app.passbook.ui.Tags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.TimeZone

/**
 * A stretch of days ("today", "this week", "last week", "the last 7 days", two dates either side of a month's end) is the
 * Transactions list's days: the rows the list files under those days, in Indian time, and what its day headers come to. The ledger
 * has a row on the first second and on the last second of every day a stretch begins or ends on, and one a second outside each, so
 * an end that is off by a day, or a day cut in another time zone, shows. The test runs with the phone set to Los Angeles time, where
 * midnight in India is the morning before. Also in the ledger: a payment and its refund both inside a stretch, a refund filed in
 * the month before the day it arrived, money back with no payment matched, a card bill and an investment (neither is cash flow),
 * a row not counted, and a payment from a wallet the owner keeps out of spending (the list shows it; no figure counts it). Two days
 * hold nothing but a refund of a payment made on an earlier day: those days' headers say the money came back, and so must Ask.
 * Invented names and amounts; today is Thursday 10 December 2026.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DayRangeScreenEqualityTest {
    private lateinit var b: ScreenBook
    private lateinit var was: TimeZone
    private val today = LocalDate.of(2026, 12, 10)
    private val first = LocalTime.MIDNIGHT; private val last = LocalTime.of(23, 59, 59)
    private val rent = 1L; private val groceries = 2L; private val eating = 3L; private val transport = 4L; private val shopping = 5L; private val health = 6L
    private val salary = 8L; private val cardBill = 10L; private val refundCategory = 11L; private val cinema = 14L; private val investment = 15L; private val otherIncome = 17L

    @Before fun open() { was = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles")); b = ScreenBook() }
    @After fun close() { b.close(); TimeZone.setDefault(was) }

    private fun nov(d: Int) = LocalDate.of(2026, 11, d)
    private fun dec(d: Int) = LocalDate.of(2026, 12, d)

    // Rows a second inside and a second outside the last 7 days, and the one not counted.
    private var justBefore = 0L; private var firstSecond = 0L; private var lastSecond = 0L; private var notCounted = 0L; private var lateRefund = 0L

    private suspend fun ledger(): Ledger {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 71_450_00, b.at(dec(10), last), "alert email", null),
            Account(2, "Larch Card", "card", "8043", -7_905_25, b.at(dec(10), last), "alert email", null),
            Account(3, "Pebble Wallet", "bank", "9920", 1_200_00, b.at(dec(1)), "you", null, countInSpend = false))
        b.add(1, nov(25), -410_00, "Greenleaf Mart", groceries, last)
        b.add(2, nov(26), -275_50, "Copper Kettle", eating, first)
        // ₹2,500 of books on 28 November; ₹700 of it came back on 2 December and was filed in November with the payment.
        lateRefund = b.refund(2, dec(2), 700_00, "Brindle Books", b.add(2, nov(28), -2_500_00, "Brindle Books", shopping, LocalTime.of(14, 10)), LocalTime.of(9, 30))
        b.add(2, nov(29), -320_00, "Lantern Cabs", transport, last)
        b.add(1, nov(30), -1_115_25, "Greenleaf Mart", groceries, first)
        b.add(2, nov(30), -640_00, "Tamarind Table", eating, last)
        b.add(1, dec(1), 91_000_00, "Tidewater Works", salary, first, mode = "NEFT")
        b.add(1, dec(1), -24_000_00, "Maple Court", rent, LocalTime.of(10, 0), mode = "NEFT")
        justBefore = b.add(2, dec(3), -455_00, "Lantern Cabs", transport, last)
        firstSecond = b.add(1, dec(4), -980_75, "Greenleaf Mart", groceries, first)
        b.add(1, dec(4), -6_000_00, "Card bill", cardBill, LocalTime.of(13, 0), mode = "NEFT")
        b.add(2, dec(4), -1_320_00, "Tamarind Table", eating, last)
        b.add(1, dec(5), -5_000_00, "Banyan Flexi Cap Fund", investment, first, mode = "MANDATE")
        b.refund(2, dec(8), 1_200_00, "Driftwood Crafts", b.add(2, dec(5), -1_200_00, "Driftwood Crafts", shopping, LocalTime.of(16, 20)), LocalTime.of(11, 0))
        b.add(1, dec(6), 2_000_00, "Kabir N", otherIncome)
        b.add(2, dec(6), -560_00, "Lumen Cinema", cinema, last)
        b.add(2, dec(7), -290_00, "Lantern Cabs", transport, first)
        // ₹150 of pay handed back, filed under Other income: money out on the cash-flow page, and not spending.
        b.add(1, dec(7), -150_00, "Tidewater Works", otherIncome, LocalTime.of(15, 0), mode = "NEFT")
        b.add(1, dec(9), 350_00, "Greenleaf Mart", refundCategory, LocalTime.of(8, 15))        // money back, no payment matched to it
        notCounted = b.add(2, dec(9), -845_50, "Copper Kettle", eating, LocalTime.of(20, 40)).also { b.notCounted(it) }
        b.add(1, dec(9), -1_400_00, "Paws Clinic", health, last)
        b.add(3, dec(9), -300_00, "Lantern Cabs", transport, LocalTime.of(18, 5))        // from the wallet: on the list, in no figure
        b.add(2, dec(10), -515_00, "Tamarind Table", eating, first)
        lastSecond = b.add(1, dec(10), -730_25, "Greenleaf Mart", groceries, last)
        return Ledger(b.rows(), b.accounts(), today, titles = emptyMap())
    }

    /**
     * The Transactions list as it is drawn with nothing narrowed: every row kept, under its cash-flow month and then under the day it
     * was posted on in Indian time, exactly as the list groups them. One entry per day card.
     */
    private suspend fun dayCards(): List<Pair<LocalDate, List<TxnRow>>> = b.rows().filter { LedgerQuery().matches(it) }.groupBy { it.cashflowMonth }.toSortedMap(compareByDescending<String> { it })
        .flatMap { (_, list) -> list.groupBy { Instant.ofEpochMilli(it.postedAt).atZone(MoneyTime.zone).toLocalDate() }.toList() }

    private fun LocalDate.within(from: LocalDate, to: LocalDate) = !isBefore(from) && !isAfter(to)
    private fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(MoneyTime.zone).toLocalDate()

    /** One stretch of days: Ask's answers against the list's day cards, the budget's rows and the cash-flow page's rows of those days. */
    private suspend fun assertIsTheListsDays(l: Ledger, p: Period, from: LocalDate, to: LocalDate) {
        val span = Periods.resolve(p, today)
        assertEquals("$p begins", from, span.from); assertEquals("$p ends", to, span.to)
        val cards = dayCards().filter { it.first.within(from, to) }
        val counted = cards.flatMap { it.second }.filter { !it.excluded }
        // The rows: every counted row the list shows on those days, and no other.
        val listed = Executor.ask(AskQuery(Intent.List, period = p), l).answered
        assertEquals("$p rows", counted.map { it.id }.sorted(), listed.rows.map { it.id }.sorted())
        assertEquals("$p count", counted.size, (listed.figure as Figure.Count).n)
        // Net cash flow: the day headers of those days added up, each leaving out the accounts cash flow leaves out.
        val outOfSpend = Tags.outOfSpend(b.accounts())
        assertEquals("$p net", cards.sumOf { DayHeader.net(it.second, outOfSpend) }, Executor.ask(AskQuery(Intent.Total, Measure.Net, p), l).paise)
        // Spending: the budget's own rows of those days, summed by the budget's own rule. Money in: the cash-flow page's rows of those days, by its rule.
        val months = listOf("2026-11", "2026-12")
        assertEquals("$p spending", Budgets.spent(b.home.spendRows(months).first().filter { dayOf(it.postedAt).within(from, to) }), Executor.ask(AskQuery(Intent.Total, Measure.Spending, p), l).paise)
        assertEquals("$p money in", CashFlow.of(b.home.flowRows(months).first().filter { dayOf(it.postedAt).within(from, to) }).inMinor, Executor.ask(AskQuery(Intent.Total, Measure.Income, p), l).paise)
        // Money out: the cash-flow page's own figure for the rows of those days, which is not always what was spent.
        assertEquals("$p money out", CashFlow.of(b.home.flowRows(months).first().filter { dayOf(it.postedAt).within(from, to) }).outMinor, Executor.ask(AskQuery(Intent.Total, Measure.MoneyOut, p), l).paise)
    }

    @Test fun aStretchOfDaysIsTheTransactionsListsDaysAtBothEnds() = runBlocking {
        val l = ledger()
        assertIsTheListsDays(l, Period.Named(NamedPeriod.Today), dec(10), dec(10))
        assertIsTheListsDays(l, Period.Named(NamedPeriod.Yesterday), dec(9), dec(9))
        // A week starts on Monday: 7 December. Last week ran from Monday 30 November to Sunday 6 December, over the month's end.
        assertIsTheListsDays(l, Period.Named(NamedPeriod.ThisWeek), dec(7), dec(10))
        assertIsTheListsDays(l, Period.Named(NamedPeriod.LastWeek), nov(30), dec(6))
        // The last 7 days are today and the six before it.
        assertIsTheListsDays(l, Period.LastDays(7), dec(4), dec(10))
        assertIsTheListsDays(l, Period.LastDays(1), dec(10), dec(10))
        // Two dates either side of the end of November, and a single day.
        assertIsTheListsDays(l, Period.Range(nov(26), dec(4)), nov(26), dec(4))
        assertIsTheListsDays(l, Period.Range(nov(30), nov(30)), nov(30), nov(30))
        // A day with nothing on it but money back for a payment made days before: 2 December (₹700 of November's books) and
        // 8 December (the ₹1,200 paid on the 5th). The day's header says +₹700 and +₹1,200, and Ask's net for the day is the same.
        assertIsTheListsDays(l, Period.Range(dec(2), dec(2)), dec(2), dec(2))
        assertIsTheListsDays(l, Period.Range(dec(8), dec(8)), dec(8), dec(8))
        assertEquals(700_00L, Executor.ask(AskQuery(Intent.Total, Measure.Net, Period.Range(dec(2), dec(2))), l).paise)
        assertEquals(1_200_00L, Executor.ask(AskQuery(Intent.Total, Measure.Net, Period.Range(dec(8), dec(8))), l).paise)
        // Monday the 7th: ₹290 for a cab and ₹150 of pay handed back. Both went out; only the cab was spent.
        assertIsTheListsDays(l, Period.Range(dec(7), dec(7)), dec(7), dec(7))
        assertEquals(440_00L, Executor.ask(AskQuery(Intent.Total, Measure.MoneyOut, Period.Range(dec(7), dec(7))), l).paise)
        assertEquals(290_00L, Executor.ask(AskQuery(Intent.Total, Measure.Spending, Period.Range(dec(7), dec(7))), l).paise)
        // Yesterday held ₹1,400 to the clinic, ₹350 back, a payment not counted and ₹300 from the wallet: the header and Ask both say −₹1,050.
        assertEquals(-1_050_00L, Executor.ask(AskQuery(Intent.Total, Measure.Net, Period.Named(NamedPeriod.Yesterday)), l).paise)
        assertEquals(-1_050_00L, DayHeader.net(dayCards().single { it.first == dec(9) }.second, Tags.outOfSpend(b.accounts())))

        // Both ends, said outright: the first second of 4 December and the last of 10 December are in the last 7 days; the last second of 3 December is not.
        val week = Executor.ask(AskQuery(Intent.List, period = Period.LastDays(7)), l).answered.rows.map { it.id }.toSet()
        assertTrue(firstSecond in week && lastSecond in week)
        assertFalse(justBefore in week)
        assertFalse("a row not counted is in no answer", notCounted in week)
        // The refund that arrived on 2 December is among last week's rows, as the list shows it on that day, though it is November's.
        assertTrue(lateRefund in Executor.ask(AskQuery(Intent.List, period = Period.Named(NamedPeriod.LastWeek)), l).answered.rows.map { it.id })
    }

    /** Whole months, even given as two dates, are the list's month groups: a refund filed in the month before is under that month. */
    @Test fun aWholeMonthSoFarIsTheTransactionsListsMonthGroup() = runBlocking {
        val l = ledger()
        val december = b.rows().filter { LedgerQuery(months = setOf("2026-12")).matches(it) && !it.excluded }
        assertFalse(lateRefund in december.map { it.id })
        // Home's cash-flow card for December: its three figures.
        val flow = CashFlow.of(b.home.flowRows(listOf("2026-12")).first())
        for (p in listOf(Period.Range(dec(1), today), Period.Named(NamedPeriod.ThisMonth), Period.Range(dec(1), dec(31)))) {
            assertEquals("$p", december.map { it.id }.sorted(), Executor.ask(AskQuery(Intent.List, period = p), l).answered.rows.map { it.id }.sorted())
            assertEquals("$p money out", flow.outMinor, Executor.ask(AskQuery(Intent.Total, Measure.MoneyOut, p), l).paise)
            assertEquals("$p money in", flow.inMinor, Executor.ask(AskQuery(Intent.Total, Measure.Income, p), l).paise)
            assertEquals("$p net", flow.netMinor, Executor.ask(AskQuery(Intent.Total, Measure.Net, p), l).paise)
        }
        // The same two dates a day short are days again: 1 to 9 December holds the refund that arrived on the 2nd.
        assertTrue(lateRefund in Executor.ask(AskQuery(Intent.List, period = Period.Range(dec(1), dec(9))), l).answered.rows.map { it.id })
    }

    /** The same stretches as they are typed. */
    @Test fun typedStretchesOfDaysAreReadAsTheSameDays() = runBlocking {
        val l = ledger()
        val known = Rules.Known.of(l)
        for ((text, p) in listOf(
            "how much did I spend in the last 7 days" to Period.LastDays(7), "how much did I spend this week" to Period.Named(NamedPeriod.ThisWeek),
            "how much did I spend last week" to Period.Named(NamedPeriod.LastWeek), "how much did I spend from 26 Nov to 4 Dec" to Period.Range(nov(26), dec(4)),
            "how much did I spend today" to Period.Named(NamedPeriod.Today),
        )) {
            // The same stretch asked as "money out" is the cash-flow page's figure for it.
            val out = (Rules.parse(text.replace("how much did I spend", "how much money went out"), today, known) as Rules.Understood).query
            val span = Periods.resolve(p, today)
            assertEquals(text, Measure.MoneyOut, out.measure); assertEquals(text, p, out.period)
            assertEquals(text, CashFlow.of(b.home.flowRows(listOf("2026-11", "2026-12")).first().filter { dayOf(it.postedAt).within(span.from!!, span.to!!) }).outMinor, Executor.ask(out, l).paise)

            val q = (Rules.parse(text, today, known) as Rules.Understood).query
            assertEquals(text, p, q.period)
            assertEquals(text, Executor.ask(AskQuery(Intent.Total, Measure.Spending, p), l).paise, Executor.ask(q, l).paise)
        }
    }
}

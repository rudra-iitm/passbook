package app.passbook.ask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * A [Period] made into dates, in Indian time. A stretch made of whole months ([Span.months]) is counted the way Home, the
 * breakdown and the budget count it, by each row's cash-flow month, so a refund filed under its payment's month is netted there and
 * "this month" here is exactly Home's figure. Anything finer (today, a week, the last 7 days, two dates) is counted by the day each
 * row was posted. A period that reaches past today stops at today.
 */
object Periods {
    data class Span(val from: LocalDate?, val to: LocalDate?, val months: List<YearMonth>?, val label: String) {
        val monthKeys: Set<String>? = months?.map { it.toString() }?.toSet()
        val all: Boolean get() = from == null && to == null && months == null
        fun holds(cashflowMonth: String, day: LocalDate): Boolean = when {
            monthKeys != null -> cashflowMonth in monthKeys
            from == null || to == null -> true
            else -> !day.isBefore(from) && !day.isAfter(to)
        }
    }

    private val en = Locale.ENGLISH
    private val dmy = DateTimeFormatter.ofPattern("d MMM yyyy", en)
    private val dm = DateTimeFormatter.ofPattern("d MMM", en)
    private val my = DateTimeFormatter.ofPattern("MMM yyyy", en)
    private val mOnly = DateTimeFormatter.ofPattern("MMM", en)

    /** "2 Dec 2026", "1–30 Nov 2026", "26 Nov – 2 Dec 2026", "18 Dec 2025 – 16 Jan 2026". */
    fun range(from: LocalDate, to: LocalDate): String = when {
        from == to -> from.format(dmy)
        from.year != to.year -> "${from.format(dmy)} – ${to.format(dmy)}"
        from.month == to.month -> "${from.dayOfMonth}–${to.format(dmy)}"
        else -> "${from.format(dm)} – ${to.format(dmy)}"
    }

    fun fyLabel(start: Int) = "FY $start-%02d".format((start + 1) % 100)

    /** The months from [a] to [b], both included. */
    private fun months(a: YearMonth, b: YearMonth): List<YearMonth> = generateSequence(a) { it.plusMonths(1) }.takeWhile { !it.isAfter(b) }.toList()

    /** Whole months [a]..[b] as one span; the open month stops at today. */
    private fun monthSpan(a: YearMonth, b: YearMonth, today: LocalDate, prefix: String? = null): Span {
        val end = if (!today.isBefore(a.atDay(1)) && today.isBefore(b.atEndOfMonth())) today else b.atEndOfMonth()
        val label = range(a.atDay(1), end)
        return Span(a.atDay(1), end, months(a, b), if (prefix != null) "$prefix, $label" else label)
    }

    private fun daySpan(from: LocalDate, to: LocalDate, prefix: String?): Span =
        Span(from, to, null, if (prefix != null) "$prefix, ${range(from, to)}" else range(from, to))

    fun resolve(p: Period, today: LocalDate): Span {
        val ym = YearMonth.from(today)
        return when (p) {
            is Period.Named -> when (p.name) {
                NamedPeriod.Today -> daySpan(today, today, "today")
                NamedPeriod.Yesterday -> today.minusDays(1).let { daySpan(it, it, "yesterday") }
                NamedPeriod.ThisWeek -> daySpan(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today, "this week")
                NamedPeriod.LastWeek -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1).let { daySpan(it, it.plusDays(6), "last week") }
                NamedPeriod.ThisMonth -> monthSpan(ym, ym, today)
                NamedPeriod.LastMonth -> monthSpan(ym.minusMonths(1), ym.minusMonths(1), today)
                NamedPeriod.ThisYear -> monthSpan(YearMonth.of(today.year, 1), ym, today)
                NamedPeriod.LastYear -> monthSpan(YearMonth.of(today.year - 1, 1), YearMonth.of(today.year - 1, 12), today)
                NamedPeriod.ThisFy -> fy(app.passbook.data.TaxYear.of(today), today)
                NamedPeriod.LastFy -> fy(app.passbook.data.TaxYear.of(today) - 1, today)
                NamedPeriod.All -> Span(null, null, null, "all time")
            }
            is Period.LastDays -> daySpan(today.minusDays(p.n - 1L), today, "last ${p.n} day${if (p.n == 1) "" else "s"}")
            is Period.LastMonths -> monthSpan(ym.minusMonths(p.n - 1L), ym, today, "last ${p.n} month${if (p.n == 1) "" else "s"}")
            is Period.Month -> monthSpan(p.month, p.month, today)
            is Period.FinancialYear -> fy(p.startYear, today)
            is Period.Year -> monthSpan(YearMonth.of(p.year, 1), YearMonth.of(p.year, 12), today)
            is Period.Range -> {
                // Two dates that are whole months (the 1st to a month's last day, or to today in the open month) are counted as months.
                val whole = p.from.dayOfMonth == 1 && (p.to == YearMonth.from(p.to).atEndOfMonth() || p.to == today)
                if (whole) monthSpan(YearMonth.from(p.from), YearMonth.from(p.to), today) else daySpan(p.from, p.to, null)
            }
        }
    }

    private fun fy(start: Int, today: LocalDate): Span = monthSpan(YearMonth.of(start, 4), YearMonth.of(start + 1, 3), today, fyLabel(start))

    /** "Oct", "Oct 2025" when the year is not the one of [today]: a bar's label in a trend. */
    fun monthShort(m: YearMonth, today: LocalDate): String = if (m.year == today.year) m.format(mOnly) else m.format(my)
    fun monthLong(m: YearMonth): String = m.format(my)

    /** The period a question means when it names none, said in the restatement so it is never hidden. */
    fun default(q: AskQuery): Period? = when (q.intent) {
        Intent.Total, Intent.Count, Intent.List, Intent.Top, Intent.Average, Intent.Largest, Intent.Smallest, Intent.Compare ->
            // A question about one payee or tag is about all of it; a question about spending in general is about this month, as Home is.
            if (q.filters.payees.isNotEmpty() || q.filters.tags.isNotEmpty()) Period.Named(NamedPeriod.All) else Period.Named(NamedPeriod.ThisMonth)
        Intent.Trend -> Period.LastMonths(6)
        Intent.When, Intent.Review -> Period.Named(NamedPeriod.All)
        else -> null
    }
}

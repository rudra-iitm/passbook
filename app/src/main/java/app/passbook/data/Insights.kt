package app.passbook.data

import app.passbook.gmail.PayeeKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow

/** Money that comes or goes on a rhythm: subscriptions on one side, salary and other regular income on the other. Pure. */
object Recurring {
    /**
     * A named rhythm a detected gap is snapped to when it falls within [days]. [perYear] is how many payments a year it means,
     * so a year of a ₹1,05,000 monthly salary is twelve of them, not 365 days over a 31-day gap.
     */
    enum class Cadence(val label: String, val perYear: Int, val days: IntRange) {
        WEEKLY("every week", 52, 6..8), FORTNIGHTLY("every two weeks", 26, 13..16), MONTHLY("every month", 12, 26..35),
        QUARTERLY("every three months", 4, 80..100), HALF_YEARLY("every six months", 2, 170..195), YEARLY("every year", 1, 350..380);

        /** One cycle after [d], on the calendar: a month after the 1st is the 1st, whatever the month's length. */
        fun after(d: LocalDate): LocalDate = when (this) {
            WEEKLY -> d.plusWeeks(1); FORTNIGHTLY -> d.plusWeeks(2); MONTHLY -> d.plusMonths(1)
            QUARTERLY -> d.plusMonths(3); HALF_YEARLY -> d.plusMonths(6); YEARLY -> d.plusYears(1)
        }

        companion object {
            /** The cadence a gap of [everyDays] days fits, or null when it fits none (an irregular rhythm). */
            fun of(everyDays: Int): Cadence? = entries.firstOrNull { everyDays in it.days }
        }
    }

    /**
     * One payment of a series, enough to find it again: among a tracked bill's payments by [id], among a month's spending by when
     * it was made and for how much. [spending]: it counts as spending, which a card bill or an investment made on a rhythm does not.
     */
    data class Paid(val id: Long, val at: Long, val minor: Long, val spending: Boolean)

    /** [everyDays] is the usual gap between payments; [nextDue] is one cycle after the last. [late]: due more than five days ago. */
    data class Series(val key: String, val name: String, val typicalMinor: Long, val count: Int, val everyDays: Int, val lastAt: Long, val nextDue: LocalDate, val late: Boolean,
        /** Known to recur because the bank took it under a standing instruction, not from its dates and amounts. */
        val autopay: Boolean = false,
        /** The payments it was found from, oldest first. */
        val payments: List<Paid> = emptyList()) {
        /** With fewer than three payments the gap between them says nothing reliable about how often it recurs. */
        val rhythmKnown: Boolean get() = !autopay || count >= 3
        /** The named rhythm the usual gap fits; null when it fits none and the payments are irregular. */
        val cadence: Cadence? get() = Cadence.of(everyDays)
        /** What a year of it comes to at the usual amount and rhythm; null for an irregular rhythm, which is not annualised. */
        val yearlyMinor: Long? get() = cadence?.let { typicalMinor * it.perYear }
    }

    /** The yearly cost of the series with a known, named rhythm; an irregular one or an autopay seen too few times is left out. */
    fun yearlyTotal(series: List<Series>): Long = series.filter { it.rhythmKnown }.sumOf { it.yearlyMinor ?: 0L }

    /** One cycle after [last] on the calendar when the gap fits a cadence; otherwise the usual gap in days after it. */
    private fun dueAfter(last: LocalDate, everyDays: Int): LocalDate = Cadence.of(everyDays)?.after(last) ?: last.plusDays(everyDays.toLong())

    /**
     * Payees paid (or paying) at least three times, a steady number of days apart (within a fifth of the usual gap) and for a
     * steady amount (within [amountSlack] of the usual one). Weekly to yearly rhythms count. The steadiest come first.
     */
    fun find(rows: List<TxnRow>, outgoing: Boolean, today: LocalDate, zone: ZoneId = MoneyTime.zone, amountSlack: Double = 0.15): List<Series> =
        rows.filter { (it.amountMinor < 0) == outgoing && it.categoryKind != "transfer" && it.categorySource != "transfer" && !Spending.isRefund(it) && (it.payeeRaw ?: it.payee) != null }
            // One payee under every spelling: a name the bank cut short is joined to its full form before the payments are counted.
            .let { mine -> val same = PayeeKey.merge(mine.mapNotNull { PayeeKey.of(it.payeeRaw ?: it.payee) }.toSet()); mine.groupBy { r -> PayeeKey.of(r.payeeRaw ?: r.payee)?.let { same[it] ?: it } } }
            .mapNotNull { (key, list) ->
                if (key == null) return@mapNotNull null
                val byDate = list.sortedBy { it.postedAt }
                // Taken under a standing instruction at least twice: the bank itself says it recurs, so the amount may vary and two is enough.
                val standing = outgoing && list.count { it.mode == "MANDATE" } >= 2
                if (standing) {
                    val d = byDate.map { Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() }
                    val every = d.zipWithNext { x, y -> ChronoUnit.DAYS.between(x, y).toInt() }.filter { it > 0 }.sorted().let { g -> if (g.isEmpty()) 30 else g[g.size / 2] }.coerceIn(6, 380)
                    val usual = byDate.last().let { kotlin.math.abs(it.amountMinor) }
                    val due = dueAfter(d.last(), every)
                    return@mapNotNull Series(key, list.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, usual, list.size, every, byDate.last().postedAt, due, list.size >= 3 && Cadence.of(every) != null && due.plusDays(5).isBefore(today), autopay = true, payments = paid(byDate))
                }
                if (list.size < 3) return@mapNotNull null
                val days = byDate.map { Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() }
                val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.filter { it > 0 }
                if (gaps.size < 2) return@mapNotNull null
                val every = gaps.sorted()[gaps.size / 2]
                if (every !in 6..380 || gaps.count { abs(it - every) <= maxOf(3, every / 5) } * 10 < gaps.size * 7) return@mapNotNull null
                val amounts = byDate.map { abs(it.amountMinor) }.sorted()
                val typical = amounts[amounts.size / 2]
                if (amounts.count { abs(it - typical) <= typical * amountSlack } * 10 < amounts.size * 7) return@mapNotNull null
                val next = dueAfter(days.last(), every)
                // An irregular rhythm gives no date to be late against.
                Series(key, list.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, typical, list.size, every, byDate.last().postedAt, next, Cadence.of(every) != null && next.plusDays(5).isBefore(today), payments = paid(byDate))
            }.sortedWith(compareByDescending<Series> { it.rhythmKnown }.thenByDescending { it.cadence != null }.thenByDescending { it.yearlyMinor ?: it.typicalMinor })

    private fun paid(byDate: List<TxnRow>): List<Paid> = byDate.map { Paid(it.id, it.postedAt, abs(it.amountMinor), it.amountMinor < 0 && (it.categoryKind == null || it.categoryKind == "expense")) }

    /** The named rhythm a gap fits, or "irregular" when it fits none. */
    fun rhythm(everyDays: Int): String = Cadence.of(everyDays)?.label ?: "irregular"
}

/** The yearly rate of return that makes a set of dated payments worth what they are worth now (XIRR). Pure arithmetic. */
object Xirr {
    /**
     * [flows]: each purchase as a day and the amount put in (positive). [valueMinor] is what it is all worth on [today].
     * Returns the rate as a fraction (0.12 is 12% a year), or null when it cannot be worked out: nothing invested, a first
     * purchase less than a month old (a rate over so short a time means nothing), or no rate between -99% and +1000% fits.
     */
    fun rate(flows: List<Pair<LocalDate, Long>>, valueMinor: Long, today: LocalDate): Double? {
        val paid = flows.filter { it.second > 0 }
        val first = paid.minOfOrNull { it.first } ?: return null
        if (ChronoUnit.DAYS.between(first, today) < 30 || valueMinor <= 0) return null
        fun worth(r: Double) = paid.sumOf { (day, amount) -> amount * (1.0 + r).pow(ChronoUnit.DAYS.between(day, today) / 365.0) } - valueMinor
        var lo = -0.99; var hi = 10.0
        if (worth(lo) > 0 || worth(hi) < 0) return null
        repeat(80) { val mid = (lo + hi) / 2; if (worth(mid) > 0) hi = mid else lo = mid }
        return (lo + hi) / 2
    }
}

/** What kind of fund a scheme is, from its name alone. A name that says nothing is "Equity", the commonest kind. */
object FundKinds {
    private val debt = Regex("(?i)\\b(liquid|debt|bond|gilt|money market|overnight|ultra short|low duration|short duration|corporate|credit risk|banking and psu|floater|income fund|fixed maturity|arbitrage)\\b")
    private val gold = Regex("(?i)\\b(gold|silver|commodit)")
    private val hybrid = Regex("(?i)\\b(hybrid|balanced|multi asset|asset allocation|equity savings|retirement|children)\\b")
    private val taxSaver = Regex("(?i)\\b(elss|tax saver|tax saving|taxsaver|long term equity)\\b")

    fun of(scheme: String): String = when { gold.containsMatchIn(scheme) -> "Gold and silver"; debt.containsMatchIn(scheme) -> "Debt"; hybrid.containsMatchIn(scheme) -> "Hybrid"; else -> "Equity" }
    fun isTaxSaver(scheme: String): Boolean = taxSaver.containsMatchIn(scheme)

    /**
     * A fund bought at least three times for the same amount, those purchases about a month apart: a monthly instalment plan.
     * Returns scheme to instalment. A purchase of another amount beside the plan (a lump sum put in between instalments) is not
     * one of its instalments and does not hide it: the rhythm is looked for among the purchases of the plan's own amount.
     */
    fun sips(buys: List<FundBuy>, zone: ZoneId = MoneyTime.zone): Map<String, Long> = buys.groupBy { it.scheme }.mapNotNull { (scheme, list) ->
        if (list.size < 3) return@mapNotNull null
        val amount = list.groupingBy { it.amountMinor }.eachCount().maxBy { it.value }
        if (amount.value < 3) return@mapNotNull null
        val days = list.filter { it.amountMinor == amount.key }.sortedBy { it.at }.map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }
        if (gaps.count { it in 25..36 } * 10 >= gaps.size * 7) scheme to amount.key else null
    }.toMap()
}

/** Totals for an Indian financial year (1 April to 31 March) that are commonly needed at tax time. Sums only; no advice. */
object TaxYear {
    data class Line(val title: String, val about: String, val totalMinor: Long, val count: Int)

    private val insurer = Regex("(?i)\\b(lic|life insurance|hdfc life|icici prudential|sbi life|max life|tata aia|bajaj allianz|star health|niva bupa|care health|hdfc ergo|icici lombard|digit insurance|go digit|acko|policybazaar|insurance|assurance)\\b")
    private val nps = Regex("(?i)\\b(nps|national pension|pension fund)\\b")
    private val interest = Regex("(?i)\\b(interest|int\\.? ?pd|int\\.? ?cr)\\b")
    private val dividend = Regex("(?i)\\bdividend\\b")

    /** The financial year [day] falls in, as its first calendar year: 15 Feb 2026 is in the year that began in 2025. */
    fun of(day: LocalDate): Int = if (day.monthValue >= 4) day.year else day.year - 1
    fun label(start: Int): String = "April $start to March ${start + 1}"

    /** The year as it is written on a form, "2025-26": short enough for two to sit side by side at any text size. */
    fun short(start: Int): String = "$start-" + ((start + 1) % 100).toString().padStart(2, '0')

    /** A line's caption: what was looked for, and how many were found. */
    fun found(l: Line): String = l.about + if (l.count > 0) " ${l.count} found." else " None found."

    fun lines(rows: List<TxnRow>, buys: List<FundBuy>, start: Int, zone: ZoneId = MoneyTime.zone): List<Line> {
        fun inYear(ms: Long) = of(Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()) == start
        // A refund of a payment belongs to the year of that payment (its cash-flow month), is taken off it, and is never income; nor is one with no payment matched.
        val mine = rows.filter { if (Spending.nets(it)) runCatching { of(java.time.YearMonth.parse(it.cashflowMonth).atDay(1)) == start }.getOrDefault(false) else inYear(it.postedAt) }
        fun out(title: String, about: String, test: (TxnRow) -> Boolean) = mine.filter { (it.amountMinor < 0 || Spending.nets(it)) && test(it) }
            .let { l -> Line(title, about, l.sumOf { r -> -r.amountMinor }.coerceAtLeast(0), l.count { it.amountMinor < 0 }) }
        // Money back, matched to a payment or not, is never income.
        fun inn(title: String, about: String, test: (TxnRow) -> Boolean) = mine.filter { it.amountMinor > 0 && !Spending.isRefund(it) && test(it) }.let { Line(title, about, it.sumOf { r -> r.amountMinor }, it.size) }
        val saver = buys.filter { inYear(it.at) && FundKinds.isTaxSaver(it.scheme) }
        return listOf(
            Line("Tax-saving funds (ELSS)", "Fund purchases whose scheme name says ELSS or tax saver.", saver.sumOf { it.amountMinor }, saver.size),
            out("Insurance premiums", "Payments to a payee whose name is an insurer's.") { insurer.containsMatchIn(it.payeeRaw ?: it.payee ?: "") },
            out("Pension (NPS)", "Payments to the National Pension System.") { nps.containsMatchIn(it.payeeRaw ?: it.payee ?: "") },
            out("Rent paid", "Payments you have filed under Rent.") { Categories.current.rootName(it.categoryId, it.categoryName) == "Rent" },
            out("Health costs", "Payments filed under Health.") { Categories.current.rootName(it.categoryId, it.categoryName) == "Health" && !insurer.containsMatchIn(it.payeeRaw ?: it.payee ?: "") },
            inn("Interest received", "Money in whose description says interest.") { interest.containsMatchIn(it.payeeRaw ?: it.payee ?: "") },
            inn("Dividends received", "Money in whose description says dividend.") { dividend.containsMatchIn(it.payeeRaw ?: it.payee ?: "") },
            inn("Salary", "Money in filed under Salary.") { Categories.current.rootName(it.categoryId, it.categoryName) == "Salary" },
        )
    }
}

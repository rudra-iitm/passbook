package app.passbook.data

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/**
 * Everything a tag's page says, worked out from the rows carrying the tag. Pure, so every figure is tested.
 *
 * What is counted, the same as everywhere else and as the chatbot counts it ([app.passbook.ask.Measures]):
 *  - Spent: payments that are spending ([Spending.isSpend]), less refunds matched to them, netted per category and cash-flow month and
 *    never below nothing ([Spending.ofRows]). A month is the ledger's cash-flow month, which is the Indian calendar month the payment was
 *    made in ([MoneyTime]); a matched refund is filed in its payment's month.
 *  - Received: money in carrying the tag, as the cash-flow page counts money in: not a refund, matched to a payment or not, and not
 *    money moved between the owner's own accounts. It is shown on its own line and in a net; it is never taken off what was spent.
 *  - Money back with no payment matched to it ([Spending.isUnmatchedRefund]) is neither: nothing was earned and no payment is lowered.
 *    It is a figure of its own ([Figures.backMinor]) and is in the net, since it did arrive, as cash flow has it.
 *  - A payment: one spending row, money out. Refunds are not payments.
 * Only rows the ledger counts, on accounts that count towards spending, are passed in ([input]); the rest are counted in [Input.leftOut]
 * so the page can say so.
 */
object TagAnalysis {
    private val en = Locale.ENGLISH

    // ---- which rows ----

    /** [rows]: counted rows on counted accounts that carry the tag. [leftOut]: rows carrying it that the ledger does not count, or on an account left out of spending. */
    data class Input(val rows: List<TxnRow>, val leftOut: Int)

    /**
     * The rows carrying [tag] (any case). [all] may hold rows the ledger does not count; they are only counted in [Input.leftOut].
     * [outOfSpend] names the accounts ("name" to "masked") whose money is not counted as spending, as Home leaves them out.
     */
    fun input(all: List<TxnRow>, tags: Map<Long, List<String>>, tag: String, outOfSpend: Set<Pair<String, String>> = emptySet()): Input {
        val mine = all.filter { r -> tags[r.id].orEmpty().any { it.equals(tag, ignoreCase = true) } }
        val (kept, out) = mine.partition { !it.excluded && (it.accountName to it.masked) !in outOfSpend }
        return Input(kept.sortedByDescending { it.postedAt }, out.size)
    }

    fun isPayment(r: TxnRow): Boolean = Spending.isSpend(r)
    /** A row that counts in Spent: a payment, or a refund matched to one. */
    fun isSpent(r: TxnRow): Boolean = Spending.isSpend(r) || Spending.nets(r)
    /** Money in, as cash flow counts it ([CashFlow.inMinor]): never a refund, whether or not a payment was matched to it, and never a transfer. */
    fun isReceived(r: TxnRow): Boolean = r.amountMinor > 0 && !Spending.nets(r) && !Spending.isUnmatchedRefund(r) &&
        r.categoryKind != "transfer" && r.categorySource != "transfer" && r.categoryName != "Own transfer"

    // ---- periods ----

    enum class Period(val key: String, val label: String) {
        ThisMonth("this_month", "This month"), LastMonth("last_month", "Last month"), ThreeMonths("three_months", "3 months"),
        ThisYear("this_year", "This year"), All("all", "All");
        companion object { fun of(key: String?): Period = entries.firstOrNull { it.key == key } ?: ThisMonth }
    }

    /** The months a choice covers, oldest first, or null for all of them; and how a sentence names it ("this month", "October 2026"). */
    data class Range(val months: List<YearMonth>?, val words: String) {
        val keys: Set<String>? = months?.map { it.toString() }?.toSet()
        fun holds(r: TxnRow): Boolean = keys == null || r.cashflowMonth in keys
    }

    /** [month], when given, is a single month picked on the chart, and wins over [p]. "3 months" is this month and the two before it, as the Transactions filter counts. "This year" is the calendar year. */
    fun range(p: Period, today: LocalDate, month: YearMonth? = null): Range {
        val now = YearMonth.from(today)
        if (month != null) return Range(listOf(month), if (month == now) "this month" else month.format(DateTimeFormatter.ofPattern("MMMM yyyy", en)))
        return when (p) {
            Period.ThisMonth -> Range(listOf(now), "this month")
            Period.LastMonth -> Range(listOf(now.minusMonths(1)), "last month")
            Period.ThreeMonths -> Range((2 downTo 0).map { now.minusMonths(it.toLong()) }, "in the last 3 months")
            Period.ThisYear -> Range((1..now.monthValue).map { now.withMonth(it) }, "this year")
            Period.All -> Range(null, "in all")
        }
    }

    // ---- the hero ----

    /**
     * [refundsMinor]: refunds matched to payments, already taken off [spentMinor]. [backMinor]: money back with no payment matched to
     * it, which is not in [receivedMinor] (cash flow keeps it out of money in) and not taken off what was spent. [netMinor] is spent
     * less received and less that money back, and may be below nothing: the cash-flow page's net of the same rows, the other way up.
     * [payments] counts payments, not refunds.
     */
    data class Figures(val spentMinor: Long, val receivedMinor: Long, val payments: Int, val refundsMinor: Long, val backMinor: Long = 0) {
        val netMinor: Long get() = spentMinor - receivedMinor - backMinor
    }

    fun figures(rows: List<TxnRow>, range: Range): Figures {
        val mine = rows.filter(range::holds)
        return Figures(Spending.ofRows(mine.filter(::isSpent)), mine.filter(::isReceived).sumOf { it.amountMinor }, mine.count(::isPayment),
            mine.filter { Spending.nets(it) }.sumOf { it.amountMinor }, mine.filter { Spending.isUnmatchedRefund(it) }.sumOf { it.amountMinor })
    }

    /** What the period is set against, and the words for it after "more than" / "less than". */
    data class Comparison(val beforeMinor: Long, val words: String)

    /**
     * One honest comparison, like with like. This month so far: last month up to the same day (the last day of a short month standing
     * for later days, as the budget page does; a refund that came after that day is not in it). Last month: the month before it. Three
     * months: the three before them. This year so far: last year up to the same day. A month picked on the chart: the month before it.
     * All: nothing to compare with, so null.
     */
    fun comparison(rows: List<TxnRow>, p: Period, today: LocalDate, month: YearMonth? = null, zone: ZoneId = MoneyTime.zone): Comparison? {
        val now = YearMonth.from(today)
        fun spent(keys: Set<String>, keep: (TxnRow) -> Boolean = { true }) = Spending.ofRows(rows.filter { it.cashflowMonth in keys && isSpent(it) && keep(it) })
        fun day(r: TxnRow) = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
        fun name(ym: YearMonth) = ym.format(DateTimeFormatter.ofPattern("MMMM", en)) + if (ym.year != today.year) " ${ym.year}" else ""
        if (month != null && month != now) return Comparison(spent(setOf(month.minusMonths(1).toString())), "in " + name(month.minusMonths(1)))
        return when (if (month == now) Period.ThisMonth else p) {
            Period.ThisMonth -> {
                val last = now.minusMonths(1)
                val upTo = if (today.dayOfMonth == now.lengthOfMonth()) last.lengthOfMonth() else minOf(today.dayOfMonth, last.lengthOfMonth())
                Comparison(spent(setOf(last.toString())) { day(it).let { d -> YearMonth.from(d) == last && d.dayOfMonth <= upTo } }, "by this day last month")
            }
            Period.LastMonth -> now.minusMonths(2).let { Comparison(spent(setOf(it.toString())), "in " + name(it)) }
            Period.ThreeMonths -> Comparison(spent((3..5).map { now.minusMonths(it.toLong()).toString() }.toSet()), "in the 3 months before")
            Period.ThisYear -> {
                val then = today.minusYears(1)
                val keys = (1..then.monthValue).map { YearMonth.of(then.year, it).toString() }.toSet()
                val open = YearMonth.from(then).toString()
                Comparison(spent(keys) { it.cashflowMonth != open || day(it).let { d -> YearMonth.from(d) == YearMonth.from(then) && !d.isAfter(then) } }, "by this day last year")
            }
            Period.All -> null
        }
    }

    /** "₹1,240 more than by this day last month". Spending is never coloured, so the direction is said in words. */
    fun against(nowMinor: Long, c: Comparison): String = when {
        nowMinor == c.beforeMinor && nowMinor == 0L -> "Nothing, nor ${c.words}"
        c.beforeMinor == 0L -> "Nothing ${c.words}"
        nowMinor == c.beforeMinor -> "The same as ${c.words}"
        nowMinor > c.beforeMinor -> app.passbook.ui.Money.plain(nowMinor - c.beforeMinor) + " more than ${c.words}"
        else -> app.passbook.ui.Money.plain(c.beforeMinor - nowMinor) + " less than ${c.words}"
    }

    // ---- month by month ----

    /** One month. [partial]: the month is still going. [perPaymentMinor] is null with no payments. */
    data class MonthLine(val month: YearMonth, val spentMinor: Long, val payments: Int, val receivedMinor: Long, val partial: Boolean) {
        val perPaymentMinor: Long? get() = if (payments == 0) null else div(spentMinor, payments.toLong())
    }

    /** The [count] months up to and including today's, oldest first, each with what was spent; months with nothing are there as nothing. */
    fun months(rows: List<TxnRow>, today: LocalDate, count: Int = 12): List<MonthLine> {
        val now = YearMonth.from(today)
        val byMonth = rows.groupBy { it.cashflowMonth }
        return (count - 1 downTo 0).map { back ->
            val ym = now.minusMonths(back.toLong())
            val list = byMonth[ym.toString()].orEmpty()
            MonthLine(ym, Spending.ofRows(list.filter(::isSpent)), list.count(::isPayment), list.filter(::isReceived).sumOf { it.amountMinor }, ym == now)
        }
    }

    /** The months for the table under the chart: the chart's months from the first one with anything tagged, newest first. */
    fun table(lines: List<MonthLine>, rows: List<TxnRow>): List<MonthLine> {
        val first = rows.minOfOrNull { it.cashflowMonth } ?: return emptyList()
        return lines.filter { it.month.toString() >= first }.reversed()
    }

    // ---- averages and the stats row ----

    /**
     * Two averages a month, both over whole months only (the month still going is left out, since it would pull either down).
     * [perMonth]: over every month from the first with a tagged payment to last month, a month with nothing counting as nothing: what the
     * tag costs a month, so the one to set a budget against. [perActiveMonth]: over only the months in which something was spent.
     * Each is null when there is no whole month yet.
     */
    data class Averages(val since: YearMonth?, val months: Int, val perMonth: Long?, val activeMonths: Int, val perActiveMonth: Long?)

    fun averages(rows: List<TxnRow>, today: LocalDate): Averages {
        val now = YearMonth.from(today)
        val since = rows.filter(::isPayment).minOfOrNull { it.cashflowMonth }?.let(YearMonth::parse) ?: return Averages(null, 0, null, 0, null)
        val whole = generateSequence(since) { it.plusMonths(1) }.takeWhile { it.isBefore(now) }.map { it.toString() }.toList()
        val byMonth = rows.filter(::isSpent).groupBy { it.cashflowMonth }.mapValues { Spending.ofRows(it.value) }
        val totals = whole.map { byMonth[it] ?: 0L }
        val active = totals.filter { it > 0 }
        return Averages(since, whole.size, if (whole.isEmpty()) null else div(totals.sum(), whole.size.toLong()),
            active.size, if (active.isEmpty()) null else div(active.sum(), active.size.toLong()))
    }

    /**
     * For the period: [perPaymentMinor] is what was spent over the number of payments. A working day is Monday to Friday (no holiday
     * list is kept). The days counted run from the later of the period's first day and the first tagged payment, to the earlier of the
     * period's last day and today. [perWorkingDay] is payments made on working days over the working days; [perWeek] is all payments
     * over the days, times seven. [mostlyWorkingDays] when at least four in five payments fell on working days, and then the page
     * shows per working day; otherwise per week.
     */
    data class Stats(
        val perPaymentMinor: Long?, val largest: TxnRow?, val days: Int, val workingDays: Int, val weekdayPayments: Int, val payments: Int,
    ) {
        val perWorkingDay: Double? get() = if (workingDays == 0) null else weekdayPayments.toDouble() / workingDays
        val perWeek: Double? get() = if (days == 0) null else payments * 7.0 / days
        val mostlyWorkingDays: Boolean get() = payments > 0 && weekdayPayments * 5 >= payments * 4
    }

    fun stats(rows: List<TxnRow>, range: Range, today: LocalDate, zone: ZoneId = MoneyTime.zone): Stats {
        val mine = rows.filter(range::holds)
        val payments = mine.filter(::isPayment)
        val f = figures(rows, range)
        fun day(r: TxnRow) = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
        val firstEver = rows.filter(::isPayment).minOfOrNull { it.postedAt }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val from = listOfNotNull(range.months?.first()?.atDay(1), firstEver).maxOrNull()
        val to = minOf(range.months?.last()?.atEndOfMonth() ?: today, today)
        val (days, working) = if (from == null || from.isAfter(to)) 0 to 0 else {
            val n = java.time.temporal.ChronoUnit.DAYS.between(from, to).toInt() + 1
            n to (0 until n).count { from.plusDays(it.toLong()).dayOfWeek.value <= 5 }
        }
        return Stats(if (payments.isEmpty()) null else div(f.spentMinor, payments.size.toLong()),
            payments.maxWithOrNull(compareBy<TxnRow> { -it.amountMinor }.thenBy { it.postedAt }), days, working,
            payments.count { day(it).dayOfWeek.value <= 5 }, payments.size)
    }

    /** "1.9" — one decimal, half up. */
    fun oneDecimal(x: Double): String = BigDecimal(x).setScale(1, RoundingMode.HALF_UP).toPlainString()

    // ---- the weekday and time-of-day pattern ----

    /** Parts of the day, as routines name them ([Routines.partOfDay]): morning 4 am to noon, afternoon to 5 pm, evening to 9 pm, night to 4 am. */
    enum class DayPart(val label: String, val span: String) { Morning("Morning", "4 am–noon"), Afternoon("Afternoon", "noon–5 pm"), Evening("Evening", "5–9 pm"), Night("Night", "9 pm–4 am") }

    fun partOf(minute: Int): DayPart = when (Routines.partOfDay(minute)) { "Morning" -> DayPart.Morning; "Afternoon" -> DayPart.Afternoon; "Evening" -> DayPart.Evening; else -> DayPart.Night }

    /** How few payments a pattern needs before it says anything. */
    const val PATTERN_MIN = 10

    data class Cell(val day: DayOfWeek, val part: DayPart, val minor: Long, val count: Int)

    /** 7 × 4 cells, Monday first and morning first. [unknownTime]: payments left out because their time of day is not known. */
    data class Pattern(val cells: List<Cell>, val unknownTime: Int) {
        val peakMinor: Long get() = cells.maxOfOrNull { it.minor } ?: 0L
        fun cell(d: DayOfWeek, p: DayPart): Cell = cells.first { it.day == d && it.part == p }
        /** The pattern in words, for a screen reader and for anyone who would rather read it: the busiest parts of the week first. */
        fun words(): String {
            val busy = cells.filter { it.count > 0 }.sortedWith(compareByDescending<Cell> { it.count }.thenByDescending { it.minor }.thenBy { it.day }.thenBy { it.part })
            if (busy.isEmpty()) return "No payment with a known time of day."
            val byPart = DayPart.entries.map { p -> p to cells.filter { it.part == p }.sumOf { it.count } }.filter { it.second > 0 }
            val weekdays = cells.filter { it.day.value <= 5 }.sumOf { it.count }; val all = cells.sumOf { it.count }
            return "By part of day: " + byPart.joinToString(", ") { (p, n) -> "${p.label.lowercase()} $n" } + ". " +
                "$weekdays of $all on Monday to Friday. Busiest: " +
                busy.take(3).joinToString("; ") { "${it.day.getDisplayName(TextStyle.FULL, en)} ${it.part.label.lowercase()}, ${it.count} payment${if (it.count == 1) "" else "s"}, ${app.passbook.ui.Money.plain(it.minor)}" } + "." +
                if (unknownTime > 0) " $unknownTime left out, time not known." else ""
        }
    }

    /**
     * A row's time is the payment's own when an alert gave it. A row filed at exactly 12:00:00.000 is the ledger's placeholder for a
     * payment whose day alone is known (see [Routines.timeKnown]), so it is not put in a part of the day.
     */
    fun placeholderTime(r: TxnRow, zone: ZoneId = MoneyTime.zone): Boolean = Instant.ofEpochMilli(r.postedAt).atZone(zone).let { it.hour == 12 && it.minute == 0 && it.second == 0 && it.nano == 0 }

    /** Null below [PATTERN_MIN] payments. */
    fun pattern(rows: List<TxnRow>, range: Range, zone: ZoneId = MoneyTime.zone, timeKnown: (TxnRow) -> Boolean = { !placeholderTime(it, zone) }): Pattern? {
        val payments = rows.filter { range.holds(it) && isPayment(it) }
        if (payments.size < PATTERN_MIN) return null
        val (known, unknown) = payments.partition(timeKnown)
        val at = known.groupBy { Instant.ofEpochMilli(it.postedAt).atZone(zone).let { t -> t.dayOfWeek to partOf(t.hour * 60 + t.minute) } }
        val cells = DayOfWeek.entries.flatMap { d -> DayPart.entries.map { p -> val l = at[d to p].orEmpty(); Cell(d, p, l.sumOf { -it.amountMinor }, l.size) } }
        return Pattern(cells, unknown.size)
    }

    // ---- breakdowns ----

    /** One payee, category, account or way of paying: what was spent there (refunds matched to its payments taken off) and how many payments. */
    data class Share(val name: String, val minor: Long, val count: Int)

    /** Largest first; a tie goes to more payments, then to the name. Nothing-spent groups are left out. */
    fun breakdown(rows: List<TxnRow>, range: Range, keyOf: (TxnRow) -> String): List<Share> {
        val mine = rows.filter { range.holds(it) && isSpent(it) }
        val totals = Spending.net(mine.map { Triple(it.cashflowMonth, keyOf(it), -it.amountMinor) })
        val counts = mine.filter(::isPayment).groupingBy(keyOf).eachCount()
        return totals.map { (k, v) -> Share(k, v, counts[k] ?: 0) }.filter { it.minor > 0 || it.count > 0 }
            .sortedWith(compareByDescending<Share> { it.minor }.thenByDescending { it.count }.thenBy { it.name.lowercase() })
    }

    /** The first [n], and the rest as one share named by how many there are ("4 others"), or null when there is no rest. */
    fun top(list: List<Share>, n: Int = 8): Pair<List<Share>, Share?> =
        if (list.size <= n) list to null else list.take(n) to list.drop(n).let { r -> Share("${r.size} other${if (r.size == 1) "" else "s"}", r.sumOf { it.minor }, r.sumOf { it.count }) }

    fun payeeOf(r: TxnRow): String = r.payee ?: r.payeeRaw ?: "Unknown payee"
    /** A row's category as the tag's figures count it: its top-level category, a subcategory counted inside its parent. */
    fun categoryOf(r: TxnRow): String = Categories.current.rootName(r.categoryId, r.categoryName) ?: "Not categorised"
    fun accountOf(r: TxnRow): String = if (r.masked.isEmpty()) r.accountName else r.accountName + " " + app.passbook.ui.Masked.digits(r.masked)
    fun modeOf(r: TxnRow): String = when (r.mode.uppercase()) { "UPI" -> "UPI"; "CARD" -> "Card"; "ATM" -> "Cash machine"; "MANDATE" -> "Autopay"; "NEFT", "IMPS", "RTGS" -> "Bank transfer"; "CASH" -> "Cash"; "CHEQUE" -> "Cheque"; else -> "Other" }

    // ---- the list ----

    data class MonthGroup(val month: YearMonth, val spentMinor: Long, val receivedMinor: Long, val rows: List<TxnRow>)

    /** The period's rows by cash-flow month, newest month first and newest row first, each month with its own subtotal. */
    fun groups(rows: List<TxnRow>, range: Range): List<MonthGroup> =
        rows.filter(range::holds).groupBy { it.cashflowMonth }.toSortedMap(compareByDescending { it }).map { (k, list) ->
            MonthGroup(YearMonth.parse(k), Spending.ofRows(list.filter(::isSpent)), list.filter(::isReceived).sumOf { it.amountMinor }, list.sortedByDescending { it.postedAt })
        }

    // ---- the spreadsheet ----

    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

    /** One line per row, newest first: date, time (empty when not known), payee, amount in rupees with its sign, category, account, mode, month. */
    fun csv(rows: List<TxnRow>, zone: ZoneId = MoneyTime.zone): String = app.passbook.backup.BackupFormat.csv(
        listOf("date", "time", "payee", "amount_rupees", "category", "account", "mode", "month"),
        rows.sortedByDescending { it.postedAt }.map { r ->
            val t = Instant.ofEpochMilli(r.postedAt).atZone(zone)
            listOf(t.format(dateFmt), if (placeholderTime(r, zone)) "" else t.format(timeFmt), payeeOf(r), BigDecimal(r.amountMinor).movePointLeft(2).toPlainString(),
                Categories.current.let { b -> b.parentOf(r.categoryId)?.let { b.label(r.categoryId) } } ?: r.categoryName ?: "Not categorised", accountOf(r), r.mode, r.cashflowMonth)
        })

    // ---- the list of tags ----

    /** One tag on the list of tags. [spark] is spent in each of the last six months, oldest first. [count] is every counted row carrying it. */
    data class Summary(val name: String, val thisMonth: Long, val lastMonth: Long, val spark: List<Long>, val count: Int, val lastUsed: Long?)

    enum class Order(val label: String) { ThisMonth("This month"), Name("A–Z"), MostUsed("Most used") }

    /** [rows]: counted rows on counted accounts. Every tag in [tags] is listed, with the first spelling seen. */
    fun summaries(rows: List<TxnRow>, tags: Map<Long, List<String>>, today: LocalDate, skip: Set<String> = emptySet()): List<Summary> {
        val names = LinkedHashMap<String, String>()
        tags.values.forEach { l -> l.forEach { names.putIfAbsent(it.lowercase(), it) } }
        val byTag = HashMap<String, MutableList<TxnRow>>()
        rows.forEach { r -> tags[r.id].orEmpty().map { it.lowercase() }.distinct().forEach { byTag.getOrPut(it) { ArrayList() } += r } }
        return names.filterValues { it !in skip }.map { (k, name) ->
            val mine = byTag[k].orEmpty()
            val m = months(mine, today, 6)
            Summary(name, m.last().spentMinor, m[m.size - 2].spentMinor, m.map { it.spentMinor }, mine.size, mine.maxOfOrNull { it.postedAt })
        }
    }

    fun sort(list: List<Summary>, order: Order): List<Summary> = when (order) {
        Order.ThisMonth -> list.sortedWith(compareByDescending<Summary> { it.thisMonth }.thenByDescending { it.lastMonth }.thenByDescending { it.lastUsed ?: 0 }.thenBy { it.name.lowercase() })
        Order.Name -> list.sortedBy { it.name.lowercase() }
        Order.MostUsed -> list.sortedWith(compareByDescending<Summary> { it.count }.thenBy { it.name.lowercase() })
    }

    /** One month against a tag's limit. [overMinor] is spent less the limit: above nothing when over, below when under. */
    data class LimitMonth(val month: YearMonth, val spentMinor: Long, val limitMinor: Long, val partial: Boolean) {
        val overMinor: Long get() = spentMinor - limitMinor
    }

    /**
     * The last [n] months, newest first, against [limitMinor] (the limit as set now: earlier limits are not kept), from the first month with
     * anything tagged; the month still going is marked partial.
     */
    fun limitHistory(rows: List<TxnRow>, limitMinor: Long, today: LocalDate, n: Int = 6): List<LimitMonth> =
        table(months(rows, today, n), rows).map { LimitMonth(it.month, it.spentMinor, limitMinor, it.partial) }

    /** Paise divided and rounded half up, once. */
    fun div(a: Long, b: Long): Long = BigDecimal(a).divide(BigDecimal(b), 0, RoundingMode.HALF_UP).toLong()
}

/**
 * "Find more like these": payments not yet tagged that look like the ones that are. Suggestions only: nothing here tags anything.
 * The pattern is a [Routines.Routine] made from the tagged payments, so the matching is exactly the routines' own ([Routines.check]).
 */
object TagSuggest {
    /** Fewer tagged payments than this say too little about a pattern to suggest from. */
    const val MIN_TAGGED = 5
    /** How many similar payments make the quiet prompt after tagging one by hand worth showing. */
    const val PROMPT_MIN = 3
    private const val CLUSTER_GAP = 90      // minutes between two tagged times that start a new window
    private const val CLUSTER_SPAN = 120    // minutes from a window's first tagged time to its last, at most
    private const val MARGIN = 30           // minutes either side of a window's earliest and latest payment
    private val en = Locale.ENGLISH

    /** [from]: how many tagged payments the pattern was made from. */
    data class Derived(val routine: Routines.Routine, val from: Int) {
        val words: String get() = words(routine)
    }

    /**
     * The pattern of [tagged] (the tag's rows as the routines see them), or null with fewer than [MIN_TAGGED] payments out.
     * Amount: the smallest to the largest payment, widened by 15% each way and rounded out to whole ₹10. Time of day: the known times,
     * sorted and split wherever two are more than 90 minutes apart or a group would span more than two hours; each group of two or more becomes a window from 30 minutes before its
     * first to 30 after its last, out to five minutes; with no such group, any time. Days: the weekdays seen. Mode: the one mode every
     * payment shares, else any. People only: when none of them went to a known shop. Any account.
     */
    fun derive(tagged: List<Routines.Facts>, zone: ZoneId = MoneyTime.zone): Derived? {
        val pay = tagged.filter { it.amountMinor < 0 }
        if (pay.size < MIN_TAGGED) return null
        val amounts = pay.map { abs(it.amountMinor) }
        val lo = amounts.min() * 85 / 100 / 1000 * 1000
        val hi = (amounts.max() * 115 + 99_999) / 100_000 * 1000
        val minutes = pay.filter { it.timeKnown }.map { Instant.ofEpochMilli(it.postedAt).atZone(zone).let { t -> t.hour * 60 + t.minute } }.sorted()
        val clusters = ArrayList<MutableList<Int>>()
        // A group never spans more than two hours, so times that merely follow one another through the day are not chained into one long window.
        minutes.forEach { m -> if (clusters.isEmpty() || m - clusters.last().last() > CLUSTER_GAP || m - clusters.last().first() > CLUSTER_SPAN) clusters += mutableListOf(m) else clusters.last() += m }
        // Windows that overlap once widened are one window.
        val windows = clusters.filter { it.size >= 2 }.map { c -> Routines.Window(maxOf(0, (c.first() - MARGIN) / 5 * 5), minOf(1439, (c.last() + MARGIN + 4) / 5 * 5)) }
            .fold(mutableListOf<Routines.Window>()) { acc, w -> val last = acc.lastOrNull(); if (last != null && w.from <= last.to) acc[acc.lastIndex] = Routines.Window(last.from, maxOf(last.to, w.to)) else acc += w; acc }
        val days = pay.map { Instant.ofEpochMilli(it.postedAt).atZone(zone).dayOfWeek }.toSet()
        val mode = pay.map { it.mode.uppercase() }.distinct().singleOrNull()?.takeIf { it.isNotBlank() && it != "OTHER" }
        val people = pay.none { it.shop || it.ownerRule }
        return Derived(Routines.Routine(0, "", 0, lo, maxOf(lo, hi), windows, days, true, mode, null, people), pay.size)
    }

    /**
     * A narrower pattern made from one payment, for the prompt after tagging it by hand: its amount 15% either way out to ₹10, 45
     * minutes either side of its time when known, Monday to Friday for a weekday payment (the weekend for a weekend one), its mode,
     * people only unless it went to a known shop.
     */
    fun single(f: Routines.Facts, zone: ZoneId = MoneyTime.zone): Derived {
        val a = abs(f.amountMinor)
        val t = Instant.ofEpochMilli(f.postedAt).atZone(zone)
        val m = t.hour * 60 + t.minute
        val windows = if (f.timeKnown) listOf(Routines.Window(Math.floorMod(m - 45, 1440), Math.floorMod(m + 45, 1440))) else emptyList()
        val days = if (t.dayOfWeek.value <= 5) Routines.WEEKDAYS else setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val lo = a * 85 / 100 / 1000 * 1000; val hi = (a * 115 + 99_999) / 100_000 * 1000
        return Derived(Routines.Routine(0, "", 0, lo, maxOf(lo, hi), windows, days, f.amountMinor < 0, f.mode.uppercase().takeIf { it.isNotBlank() && it != "OTHER" }, null, !(f.shop || f.ownerRule)), 1)
    }

    /** A payment that could ever be suggested: counted, money out, not money moved between the owner's accounts, not a refund, not cash from a machine. */
    fun eligible(f: Routines.Facts): Boolean = !f.excluded && f.amountMinor < 0 && f.categoryKind != "transfer" && f.categorySource != "transfer" &&
        f.categorySource != Spending.REFUND_SOURCE && f.categoryId != Seed.OWN_TRANSFER && !f.mode.equals("ATM", ignoreCase = true)

    data class Suggestion(val f: Routines.Facts, val reason: String)
    /** [fits]: payments that fit every part of the pattern, newest first, offered ticked. [timeUnknown]: they fit but for a time of day nobody knows, offered unticked. */
    data class Found(val fits: List<Suggestion>, val timeUnknown: List<Suggestion>)

    /**
     * Payments in [all] that fit [d] and do not carry the tag yet ([taggedIds]). A category the owner chose, or a rule's, does not keep
     * a payment out: a tag is not a category.
     */
    fun find(d: Derived, all: List<Routines.Facts>, taggedIds: Set<Long>, zone: ZoneId = MoneyTime.zone): Found {
        val fits = ArrayList<Suggestion>(); val unknown = ArrayList<Suggestion>()
        for (f in all) {
            if (f.id in taggedIds || !eligible(f)) continue
            val misses = Routines.check(d.routine, f.copy(categorySource = null), zone)
            if (misses.isEmpty()) fits += Suggestion(f, reason(f, zone))
            else if (misses == listOf(Routines.Miss.TimeUnknown)) unknown += Suggestion(f, reason(f, zone))
        }
        return Found(fits.sortedByDescending { it.f.postedAt }, unknown.sortedByDescending { it.f.postedAt })
    }

    /** "₹120 · Tue 3 Nov, 10:52 am · UPI to a person". */
    fun reason(f: Routines.Facts, zone: ZoneId = MoneyTime.zone): String {
        val t = Instant.ofEpochMilli(f.postedAt).atZone(zone)
        val day = t.format(DateTimeFormatter.ofPattern("EEE d MMM", en))
        val time = if (f.timeKnown) ", " + t.format(DateTimeFormatter.ofPattern("h:mm a", en)).replace("AM", "am").replace("PM", "pm") else ", time not known"
        // A card is paid at a till: such a payment is to a business the merchant list does not know, not to a person.
        val how = when {
            f.mode.equals("CARD", true) -> if (f.shop) "Card at a shop" else "Card, not a known shop"
            f.mode.isBlank() || f.mode.equals("OTHER", true) -> if (f.shop) "Paid to a shop" else "Paid to a person"
            else -> f.mode.uppercase() + if (f.shop) " to a shop" else " to a person"
        }
        return "${app.passbook.ui.Money.plain(abs(f.amountMinor), abs(f.amountMinor) % 100 != 0L)} · $day$time · $how"
    }

    /** The pattern in a sentence: "Payments of ₹70 to ₹180 by UPI, to people rather than shops, on Mon–Fri, between 8:30 and 11:35 am or 6:15 and 8:30 pm." */
    fun words(r: Routines.Routine): String {
        fun rs(m: Long) = app.passbook.ui.Money.plain(m, m % 100 != 0L)
        fun clock(m: Int): String { val h = m / 60; val mm = m % 60; val h12 = if (h % 12 == 0) 12 else h % 12; return if (mm == 0) "$h12" else "$h12:%02d".format(mm) }
        fun half(m: Int) = if (m < 720) "am" else "pm"
        fun window(w: Routines.Window) = if (half(w.from) == half(w.to)) "${clock(w.from)} and ${clock(w.to)} ${half(w.to)}" else "${clock(w.from)} ${half(w.from)} and ${clock(w.to)} ${half(w.to)}"
        return "Payments of ${rs(r.minMinor)} to ${rs(r.maxMinor)}" + (r.mode?.let { " by $it" } ?: "") + (if (r.peopleOnly) ", to people rather than shops" else "") +
            ", on " + Routines.daysText(r.days).let { if (it == "Every day") "any day" else it } +
            (if (r.windows.isEmpty()) ", at any time of day" else ", between " + r.windows.joinToString(" or ") { window(it) }) + "."
    }
}

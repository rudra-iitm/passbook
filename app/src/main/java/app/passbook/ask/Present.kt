package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.TxnRow
import app.passbook.ui.Masked
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/**
 * How an answer is laid out on the page: a list of typed blocks, made from the [Answer] and the ledger by fixed rules here. Pure, so
 * the same answer is always set out the same way, and nothing in a block is written by a model: every word is a template, every
 * figure is the executor's or worked out here with the executor's own definitions.
 */
sealed interface Block {
    /** The figure and the one sentence that says it, with what it is about ([label]) when that is a name. */
    data class Headline(val figure: Figure, val sentence: String, val label: String?) : Block
    /** Something notable a rule found, said in one line. */
    data class Callout(val text: String, val kind: CalloutKind) : Block
    data class Chart(val chart: AskChart, val alt: String) : Block
    /** Ranked or listed things: payees, categories, months, bills, accounts, holdings. */
    data class Table(val rows: List<TableRow>) : Block
    /** The transactions behind the figure, newest first; [total] is how many there are in all. */
    data class Txns(val rows: List<TxnRow>, val total: Int) : Block
    data class Note(val text: String) : Block
    /** One person counted under several spellings: said under the answer, with a way to split them ([split] asks again, apart). */
    data class SamePerson(val text: String, val keys: Set<String>, val split: AskQuery) : Block
    data class Sources(val chips: List<SourceChip>) : Block
    data class FollowUps(val chips: List<FollowUp>) : Block
    /** Under a full-context answer that names no one result as the answer: what was worked out for it, in words, quietly. */
    data class Used(val lines: List<String>) : Block
}

enum class CalloutKind { VsLast, Large, Share, NotCounted, Statements }

data class TableRow(val rank: Int?, val label: String, val detail: String?, val minor: Long?, val ask: AskQuery?, val mark: RowMark = RowMark.None) {
    /** Drawn with a payee's, fund's or bank's logo (or its monogram while there is none). */
    val logo: Boolean get() = mark is RowMark.Payee || mark is RowMark.Fund || mark is RowMark.Bank
}

/**
 * The mark at the start of a row of an answer, chosen here so it is tested: a payee's logo, a fund house's, a bank's (each its coloured
 * monogram when there is no logo or logos are off), a category's own glyph on its colour, a tag's, or a neutral glyph. Never blank.
 */
sealed interface RowMark {
    data class Payee(val name: String) : RowMark
    data class Fund(val name: String) : RowMark
    /** [account] is the account's name as the ledger has it ("Kaveri Bank Savings"). */
    data class Bank(val account: String) : RowMark
    data class Category(val name: String) : RowMark
    data class Tag(val name: String) : RowMark
    /** A neutral mark: "since" for money bought after the last statement. */
    data class Neutral(val key: String) : RowMark
    data object None : RowMark
}

/** The chart an answer gets, chosen by what was asked ([Present.chart]). Values are the executor's, in paise. */
sealed interface AskChart {
    /** A trend: one bar a month, the month still running marked [MonthBar.partial]. */
    data class Months(val bars: List<MonthBar>) : AskChart
    data class MonthBar(val label: String, val minor: Long, val partial: Boolean, val ask: AskQuery?)
    /** A comparison: two bars and the difference between them in words. */
    data class Versus(val a: Side, val b: Side, val difference: String) : AskChart
    data class Side(val label: String, val minor: Long, val count: Int)
    /**
     * A top-N: one bar per thing, longest first, as a share of the first. [donut]: the things are parts of one whole (categories of
     * spending), so their shares are also drawn as the app's ring.
     */
    data class Ranked(val bars: List<RankBar>, val donut: Boolean = false) : AskChart
    data class RankBar(val label: String, val detail: String?, val minor: Long, val fraction: Float, val ask: AskQuery?, val mark: RowMark = RowMark.None) {
        val logo: Boolean get() = mark is RowMark.Payee
    }
    /** A month's total as it built up day by day, against the month before ([before]) over the same days of the month. */
    data class Cumulative(val now: List<Long>, val before: List<Long>?, val days: Int, val nowLabel: String, val beforeLabel: String?) : AskChart
    /** Net worth as its parts, each opening the page that explains it. */
    data class Split(val parts: List<Part>) : AskChart
    data class Part(val label: String, val minor: Long, val route: String)
}

enum class SourceKind { Rows, Statement, Account, Email }

/** Where an answer's figures come from. [route] opens the page that holds it; a [SourceKind.Rows] chip opens the rows themselves. */
data class SourceChip(val label: String, val kind: SourceKind, val route: String?,
    /** The account's name, for its bank's logo on an account or statement chip. */
    val bank: String? = null)

/** A next question. [query] is what the rules parser makes of [question] after the answer it follows; tapping runs exactly it. */
data class FollowUp(val label: String, val question: String, val query: AskQuery)

object Present {
    /** Fewer days than this into a month and its build-up is not drawn. */
    const val MIN_DAYS = 5
    fun blocks(a: Answer, ledger: Ledger, known: Rules.Known = Rules.Known()): List<Block> {
        val out = mutableListOf<Block>()
        out += Block.Headline(a.figure, a.sentence, a.heroLabel)
        Callouts.of(a, ledger).forEach { out += it }
        a.note?.let { out += Block.Note(it) }
        samePerson(a, ledger)?.let { out += it }
        val chart = chart(a, ledger)
        chart?.let { out += Block.Chart(it, alt(it, a)) }
        // A ranked chart already lists its things with their figures; a trend's or a comparison's items are its bars.
        if (chart == null || chart is AskChart.Cumulative || chart is AskChart.Split && a.items.size > 3) {
            if (a.items.isNotEmpty() && chart !is AskChart.Split) out += Block.Table(a.items.mapIndexed { i, it ->
                TableRow(if (a.query.intent == Intent.Top) i + 1 else null, it.label, it.detail, it.minor, it.ask, mark = markOf(a, it, ledger))
            })
        }
        val shown = rowsShown(a)
        if (shown.isNotEmpty()) out += Block.Txns(shown.take(AskFlow.SHOWN), shown.size)
        val sources = Sources.of(a, ledger)
        if (sources.isNotEmpty()) out += Block.Sources(sources)
        val next = FollowUps.of(a.query, ledger.today, known, a.rows.size)
        if (next.isNotEmpty()) out += Block.FollowUps(next)
        return out
    }

    /** The label "Bought since the statement" gives the funds bought after the last holdings statement. */
    const val SINCE = "Bought since the statement"

    /** The mark a row of [a] carries: see [RowMark]. */
    fun markOf(a: Answer, item: Item, ledger: Ledger): RowMark {
        val q = a.query
        fun bank(label: String) = ledger.accounts.firstOrNull { Resolver.label(it) == label }?.let { RowMark.Bank(it.name) }
        return when (q.intent) {
            Intent.Top -> when (q.by) {
                GroupBy.Payee -> RowMark.Payee(item.label)
                GroupBy.Tag -> RowMark.Tag(item.label)
                GroupBy.Category, GroupBy.Subcategory, null -> RowMark.Category(item.label.removePrefix("Other "))
            }
            Intent.Holdings -> if (item.label == SINCE) RowMark.Neutral("since") else RowMark.Fund(item.label)
            Intent.Balance -> bank(item.label) ?: RowMark.None
            Intent.Coverage -> bank(item.label) ?: RowMark.None
            Intent.Bills, Intent.Recurring -> RowMark.Payee(item.label)
            else -> RowMark.None
        }
    }

    /** "Counting 4 spellings as one person", when the answer counted one person under several spellings. */
    fun samePerson(a: Answer, ledger: Ledger): Block.SamePerson? {
        val f = a.query.filters
        if (f.payees.size < 2 && !(f.payees.size == 1 && !f.payeeExact)) return null
        val r = (Resolver.resolve(a.query, ledger) { emptyList() } as? Resolver.Ok)?.r ?: return null
        if (r.spellings < 2 || r.payeeKeys == null) return null
        val first = Spellings.words(r.person ?: return null).firstOrNull() ?: return null
        return Block.SamePerson("Counting ${r.spellings} spellings as one person: " + r.payeeNames.joinToString(", "), r.payeeKeys,
            a.query.copy(filters = f.copy(payees = listOf(first), payeeExact = false)))
    }

    /** The rows listed under an answer: none for a comparison (they mix two periods) or a trend (its bars open each month). */
    fun rowsShown(a: Answer): List<TxnRow> = when (a.query.intent) {
        Intent.Compare, Intent.Trend, Intent.Top -> emptyList()
        else -> a.rows
    }

    /** The chart for what was asked, or none. */
    fun chart(a: Answer, ledger: Ledger): AskChart? {
        val q = a.query
        return when (q.intent) {
            Intent.Trend -> if (a.bars.size < 2) null else {
                val months = a.items.reversed()
                AskChart.Months(a.bars.mapIndexed { i, b -> AskChart.MonthBar(b.label, b.minor, partial = i == a.bars.lastIndex && months.getOrNull(i)?.label?.endsWith("so far") == true, ask = months.getOrNull(i)?.ask) })
            }
            Intent.Compare -> if (a.items.size != 2) null else {
                val (x, y) = a.items
                fun count(i: Item) = i.detail?.substringBefore(' ')?.toIntOrNull() ?: 0
                val d = (x.minor ?: 0) - (y.minor ?: 0)
                AskChart.Versus(AskChart.Side(a.bars.getOrNull(0)?.label ?: x.label, x.minor ?: 0, count(x)), AskChart.Side(a.bars.getOrNull(1)?.label ?: y.label, y.minor ?: 0, count(y)),
                    if (d == 0L) "The same" else "${Executor.rs(abs(d))} ${if (d > 0) "more" else "less"}")
            }
            Intent.Top -> {
                val peak = a.items.maxOfOrNull { abs(it.minor ?: 0) }?.takeIf { it > 0 } ?: return null
                // A ring only when the things listed are the whole: every category of the period's spending, none left out of the top N.
                val parts = q.by == GroupBy.Category && (q.measure == null || q.measure == Measure.Spending) && a.items.size >= 2 && a.items.all { (it.minor ?: 0) > 0 } &&
                    ((Executor.run(AskQuery(Intent.Total, Measure.Spending, q.period, filters = q.filters), ledger) as? Outcome.Answered)?.answer?.figure as? Figure.Money)?.minor == a.items.sumOf { it.minor ?: 0 }
                AskChart.Ranked(a.items.map { AskChart.RankBar(it.label, it.detail, it.minor ?: 0, abs(it.minor ?: 0).toFloat() / peak, it.ask, mark = markOf(a, it, ledger)) }, donut = parts)
            }
            Intent.Total -> cumulative(a, ledger)
            // Home's tiles ([app.passbook.ui.NetWorth.tiles]): the same figures to the rupee. A tile Home gives no figure for (funds held
            // and none valued, no balance known) is left out, never drawn as ₹0; with no balance known at all there are no tiles.
            // What cards hold for the owner comes last, so the three tiles keep their colours and the parts add up to the answer.
            Intent.Balance -> if (q.balance == BalanceOf.NetWorth) ledger.netWorth?.takeUnless { it.balanceUnknown }?.let { n ->
                val routes = mapOf(app.passbook.ui.NetWorthShown.IN_BANK to "accounts", app.passbook.ui.NetWorthShown.INVESTED to "networth", app.passbook.ui.NetWorthShown.ON_CARDS to "cards")
                AskChart.Split(n.tiles().mapNotNull { (label, minor) -> minor?.let { AskChart.Part(label, if (label == app.passbook.ui.NetWorthShown.ON_CARDS) -it else it, routes.getValue(label)) } } +
                    listOfNotNull(n.shown.heldOnCardsMinor.takeIf { it != 0L }?.let { AskChart.Part(app.passbook.ui.NetWorthShown.HELD_ON_CARDS, it, "cards") }))
            } else null
            else -> null
        }
    }

    /** A total over one month gets its build-up day by day, against the month before; any other total gets no chart. */
    private fun cumulative(a: Answer, ledger: Ledger): AskChart.Cumulative? {
        val q = a.query
        val span = q.period?.let { Periods.resolve(it, ledger.today) } ?: return null
        val month = span.months?.singleOrNull() ?: return null
        if (q.measure != Measure.Spending || a.rows.isEmpty()) return null
        val zone = ledger.zone
        fun day(r: TxnRow) = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
        val lastDay = if (YearMonth.from(ledger.today) == month) ledger.today.dayOfMonth else month.lengthOfMonth()
        // A line needs days to be a line: in a month's first days the figure and its callout say it all.
        if (lastDay < MIN_DAYS) return null
        // Each day's figure is the month's rows posted by then; a row posted before the month counts from its first day, one
        // posted after it (a refund that came later) only at its end, so the last point is the month's own total.
        fun build(rows: List<TxnRow>, m: YearMonth, upTo: Int): List<Long> {
            val dated = rows.map { it to day(it) }
            return (1..upTo).map { d ->
                if (d == upTo) Measures.total(q.measure, rows)
                else Measures.total(q.measure, dated.filter { (_, x) -> YearMonth.from(x) < m || YearMonth.from(x) == m && x.dayOfMonth <= d }.map { it.first }).coerceAtLeast(0)
            }
        }
        val now = build(a.rows, month, lastDay)
        val prev = month.minusMonths(1)
        val before = (Executor.run(q.copy(period = Period.Month(prev)), ledger) as? Outcome.Answered)?.answer?.rows?.takeIf { it.isNotEmpty() }
            ?.let { build(it, prev, prev.lengthOfMonth()) }
        return AskChart.Cumulative(now, before, month.lengthOfMonth(), month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), before?.let { prev.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) })
    }

    /** What a screen reader says for a chart, in place of the drawing. */
    fun alt(c: AskChart, a: Answer): String = when (c) {
        is AskChart.Months -> "Bar chart, ${Measures.title(a.query.measure).lowercase()} by month: " + c.bars.joinToString(", ") { "${it.label} ${Executor.rs(it.minor)}${if (it.partial) " so far" else ""}" } + "."
        is AskChart.Versus -> "Two bars: ${c.a.label} ${Executor.rs(c.a.minor)}, ${c.b.label} ${Executor.rs(c.b.minor)}. ${c.difference}."
        is AskChart.Ranked -> "Ranked bars: " + c.bars.joinToString(", ") { "${it.label} ${Executor.rs(it.minor)}" } + "."
        is AskChart.Cumulative -> "Line chart of ${c.nowLabel} day by day, reaching ${Executor.rs(c.now.lastOrNull() ?: 0)} on day ${c.now.size}" +
            (c.before?.let { b -> ", against ${c.beforeLabel}, which was ${Executor.rs(b.getOrNull(c.now.size - 1) ?: b.last())} by the same day" } ?: "") + "."
        is AskChart.Split -> "Net worth in parts: " + c.parts.joinToString(", ") { "${it.label} ${Executor.rs(it.minor)}" } + "."
    }
}

/**
 * The rules that find something worth saying about an answer. Each is a pure function returning one line or none; [of] keeps at
 * most two, in a fixed order of how much they tell.
 */
object Callouts {
    const val MAX = 2

    fun of(a: Answer, ledger: Ledger): List<Block.Callout> =
        listOfNotNull(vsLast(a, ledger), large(a, ledger), share(a, ledger), notCounted(a, ledger), statements(a)).take(MAX)

    /** A month's total against the month before: by this day of it while the month runs, or whole when it is over. */
    fun vsLast(a: Answer, ledger: Ledger): Block.Callout? {
        val q = a.query
        if (q.intent != Intent.Total || q.measure !in setOf(Measure.Spending, Measure.Income, Measure.Invested)) return null
        val total = (a.figure as? Figure.Money)?.minor ?: return null
        val span = q.period?.let { Periods.resolve(it, ledger.today) } ?: return null
        val month = span.months?.singleOrNull() ?: return null
        val prev = month.minusMonths(1)
        val running = YearMonth.from(ledger.today) == month
        val before = if (running) {
            val end = prev.atDay(minOf(ledger.today.dayOfMonth, prev.lengthOfMonth()))
            // A day span, never read as the whole month: the 1st to the same day of last month.
            if (end == prev.atEndOfMonth()) Period.Month(prev) else Period.Range(prev.atDay(1), end)
        } else Period.Month(prev)
        if (ledger.firstDay?.let { it.isAfter(prev.atDay(1)) } == true) return null   // the records do not reach back that far
        val then = ((Executor.run(q.copy(period = before), ledger) as? Outcome.Answered)?.answer?.figure as? Figure.Money)?.minor ?: return null
        val d = total - then
        val whenWords = if (running) "by this day last month" else "in ${prev.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
        val text = if (d == 0L) "The same as $whenWords" else "${Executor.rs(abs(d))} ${if (d > 0) "more" else "less"} than $whenWords"
        return Block.Callout(text, CalloutKind.VsLast)
    }

    /** A filtered spending total as a share of all spending in the same period. */
    fun share(a: Answer, ledger: Ledger): Block.Callout? {
        val q = a.query
        if (q.intent != Intent.Total || q.measure != Measure.Spending || q.filters.empty) return null
        val total = (a.figure as? Figure.Money)?.minor?.takeIf { it > 0 } ?: return null
        val all = ((Executor.run(AskQuery(Intent.Total, Measure.Spending, q.period), ledger) as? Outcome.Answered)?.answer?.figure as? Figure.Money)?.minor ?: return null
        if (all <= 0 || total >= all) return null
        // Half up, by the one rule the card pages use: 64.9 percent is 65, never cut down to 64.
        val pct = app.passbook.ui.percentHalfUp(total, all)
        if (pct < 1) return null
        val whose = when ((q.period as? Period.Named)?.name) {
            NamedPeriod.ThisMonth -> "this month's spending"; NamedPeriod.LastMonth -> "last month's spending"; NamedPeriod.ThisYear -> "this year's spending"
            NamedPeriod.LastYear -> "last year's spending"; NamedPeriod.ThisWeek -> "this week's spending"; NamedPeriod.All -> "all your spending"
            else -> "all spending in the same period"
        }
        return Block.Callout("$pct% of $whose", CalloutKind.Share)
    }

    /** One payment at least twice what is usually paid to the same payee (three payments or more to go on). */
    fun large(a: Answer, ledger: Ledger): Block.Callout? {
        val row = a.rows.singleOrNull()?.takeIf { it.amountMinor < 0 } ?: return null
        val key = Resolver.payeeKey(row) ?: return null
        val others = ledger.rows.filter { it.id != row.id && it.amountMinor < 0 && Resolver.payeeKey(it) == key }.map { -it.amountMinor }.sorted()
        if (others.size < 3) return null
        val median = if (others.size % 2 == 1) others[others.size / 2] else (others[others.size / 2 - 1] + others[others.size / 2]) / 2
        if (median <= 0 || -row.amountMinor < median * 2) return null
        val times = Math.round(-row.amountMinor.toDouble() / median).toInt()
        return Block.Callout("About $times× what you usually pay ${row.payee ?: "them"} (typically ${Executor.rs(median)})", CalloutKind.Large)
    }

    /** How many of the rows a bank or card statement holds. */
    fun statements(a: Answer): Block.Callout? {
        val rows = a.rows.filter { it.amountMinor != 0L }
        if (rows.size < 2 || a.query.intent == Intent.Review) return null
        val held = rows.count { it.inStatement }
        val month = rows.map { it.cashflowMonth }.distinct().singleOrNull()?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        val which = month?.let { "your ${it.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} statements" } ?: "a statement"
        val text = when (held) {
            0 -> "None of these ${rows.size} is in a statement yet"
            rows.size -> "All ${rows.size} are in $which"
            else -> "$held of ${rows.size} are in $which"
        }
        return Block.Callout(text, CalloutKind.Statements)
    }

    /** Rows the ledger keeps but does not count that the question would otherwise have picked up. */
    fun notCounted(a: Answer, ledger: Ledger): Block.Callout? {
        if (a.query.intent !in QueryJson.rowIntents || a.query.intent == Intent.Review) return null
        val n = Executor.matching(a.query, ledger, ledger.notCounted).size
        if (n == 0) return null
        return Block.Callout(if (n == 1) "1 row marked Not counted is left out" else "$n rows marked Not counted are left out", CalloutKind.NotCounted)
    }
}

/** Where an answer's figures come from, as chips built from the rows' own provenance. */
object Sources {
    const val MAX_EACH = 3

    fun of(a: Answer, ledger: Ledger): List<SourceChip> {
        val rows = a.rows
        if (rows.isEmpty()) return emptyList()
        val out = mutableListOf<SourceChip>()
        out += SourceChip(if (rows.size == 1) "1 transaction" else "${rows.size} transactions", SourceKind.Rows, null)
        val byKey = ledger.accounts.associateBy { it.name to it.masked }
        val zone = ledger.zone
        // Each statement that holds some of the rows, with how many.
        val held = rows.filter { it.inStatement }.mapNotNull { r ->
            val acc = byKey[r.accountName to r.masked] ?: return@mapNotNull null
            val day = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
            val s = ledger.statements.filter { it.accountId == acc.id && !day.isBefore(it.from) && !day.isAfter(it.to) }.maxByOrNull { it.to } ?: return@mapNotNull null
            s to acc
        }.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Pair<StatementSpan, Account>, Int>> { it.value }.thenByDescending { it.key.first.to })
        val many = held.map { it.key.second.id }.distinct().size > 1
        held.take(MAX_EACH).forEach { (k, n) ->
            val (s, acc) = k
            val mon = s.to.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            out += SourceChip((if (many) short(acc) + " · " else "") + "$mon statement · $n ${if (n == 1) "row" else "rows"}", SourceKind.Statement, "proof/${acc.id}", bank = acc.name)
        }
        rows.map { it.accountName to it.masked }.distinct().mapNotNull { byKey[it] }.take(MAX_EACH).forEach { acc ->
            out += SourceChip(short(acc), SourceKind.Account, if (acc.kind == "card") "card/${acc.id}" else "account/${acc.id}", bank = acc.name)
        }
        rows.singleOrNull()?.let { out += SourceChip("Open the email it came from", SourceKind.Email, "txn/${it.id}") }
        return out
    }

    /** "Teal ··3141": the account's first word and its last digits. */
    fun short(a: Account): String = listOf(a.name.substringBefore(' '), Masked.digits(a.masked)).filter { it.isNotEmpty() }.joinToString(" ")
}

/**
 * The next questions offered under an answer. Each is a question the rules parser reads, on its own or as a follow-up of the answer
 * it sits under; a candidate it does not read, or reads as something other than what the chip says, is not offered at all.
 */
object FollowUps {
    const val MAX = 6
    const val INCLUDE = "Include it"

    /** Words the parser reads for [p], or null when it has none to offer. */
    fun words(p: Period?): String? = when (p) {
        is Period.Named -> when (p.name) {
            NamedPeriod.Today -> "today"; NamedPeriod.Yesterday -> "yesterday"; NamedPeriod.ThisWeek -> "this week"; NamedPeriod.LastWeek -> "last week"
            NamedPeriod.ThisMonth -> "this month"; NamedPeriod.LastMonth -> "last month"; NamedPeriod.ThisYear -> "this year"; NamedPeriod.LastYear -> "last year"
            NamedPeriod.ThisFy -> "this financial year"; NamedPeriod.LastFy -> "last financial year"; NamedPeriod.All -> null
        }
        is Period.LastDays -> "last ${p.n} days"
        is Period.LastMonths -> "last ${p.n} months"
        is Period.Month -> p.month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + p.month.year
        else -> null
    }

    /** What the parser makes of [question] after [previous]: as a follow-up first, then on its own. */
    fun read(question: String, previous: AskQuery?, today: LocalDate, known: Rules.Known): AskQuery? =
        previous?.let { Rules.followUp(question, it, today, known) } ?: (Rules.parse(question, today, known) as? Rules.Understood)?.query

    fun of(q: AskQuery, today: LocalDate, known: Rules.Known, rows: Int = 0): List<FollowUp> {
        val period = q.period ?: Periods.default(q)
        val cands = mutableListOf<Triple<String, String, (AskQuery) -> Boolean>>()
        fun add(label: String, question: String = label, ok: (AskQuery) -> Boolean) { cands += Triple(label, question, ok) }
        val f = q.filters
        val sameWho: (AskQuery) -> Boolean = { it.filters.categories == f.categories && it.filters.payees == f.payees && it.filters.tags == f.tags && it.filters.routine == f.routine && it.filters.text == f.text }
        // The one thing the question was about, by the owner's own name for it: a tag, a title, a payee or a category.
        val who = f.tags.singleOrNull() ?: f.text?.takeIf { t -> known.titles.any { it.equals(t, ignoreCase = true) } }
            ?: f.payees.singleOrNull() ?: f.categories.singleOrNull()?.takeIf { it != "Uncategorised" }
        val onlyWho = who != null && f.copy(categories = if (f.categories.size == 1) emptyList() else f.categories, payees = if (f.payees.size == 1) emptyList() else f.payees,
            payeeExact = false, tags = if (f.tags.size == 1) emptyList() else f.tags, tagExact = false, text = null).empty
        when (q.intent) {
            Intent.Total, Intent.List, Intent.Count, Intent.Average, Intent.Largest, Intent.Smallest, Intent.Top, Intent.Compare -> {
                val named = (period as? Period.Named)?.name
                if (named != NamedPeriod.LastMonth) add("Last month") { it.intent == q.intent && it.period == Period.Named(NamedPeriod.LastMonth) && sameWho(it) }
                if (named != NamedPeriod.ThisMonth) add("This month") { it.intent == q.intent && it.period == Period.Named(NamedPeriod.ThisMonth) && sameWho(it) }
                if (named != NamedPeriod.ThisYear && q.intent != Intent.Compare) add("This year") { it.intent == q.intent && it.period == Period.Named(NamedPeriod.ThisYear) && sameWho(it) }
                val pw = words(period)
                val spending = q.measure == null || q.measure == Measure.Spending
                if (q.intent == Intent.Total && named == NamedPeriod.ThisMonth && spending) {
                    val cat = f.categories.singleOrNull()
                    if (f.empty) add("Compare with last month", "Compare this month with last month") { it.intent == Intent.Compare && it.filters.empty }
                    else if (cat != null && f.copy(categories = emptyList()).empty) add("Compare with last month", "Compare $cat this month with last month") { it.intent == Intent.Compare && it.filters.categories == listOf(cat) }
                }
                if (q.intent != Intent.Top && spending && f.categories.isEmpty() && f.payees.isEmpty() && f.tags.isEmpty() && f.routine == null && f.empty && pw != null) {
                    add("By category", "Top categories $pw") { it.intent == Intent.Top && it.by == GroupBy.Category }
                    add("By payee", "Top payees $pw") { it.intent == Intent.Top && it.by == GroupBy.Payee }
                }
                if (q.intent == Intent.Top && pw != null) {
                    if (q.by != GroupBy.Category) add("By category", "Top categories $pw") { it.intent == Intent.Top && it.by == GroupBy.Category }
                    if (q.by != GroupBy.Payee) add("By payee", "Top payees $pw") { it.intent == Intent.Top && it.by == GroupBy.Payee }
                }
                if (who != null && onlyWho && spending && q.intent != Intent.Compare) {
                    add("By month", "$who by month") { it.intent == Intent.Trend && sameWho(it) }
                    if (f.payees.isEmpty() && q.intent != Intent.Top) add("Its payees", "Top payees for $who" + (pw?.let { " $it" } ?: "")) { it.intent == Intent.Top && it.by == GroupBy.Payee && sameWho(it) && it.period == q.period }
                }
                if (q.intent != Intent.Compare && q.intent != Intent.Top && f.account == null && spending) add("Only cards", "Only on cards") { it.filters.account == "card" && sameWho(it) && it.intent == q.intent }
                if (q.intent != Intent.Compare && q.intent != Intent.Top && f.modes.isEmpty() && spending) add("Only UPI") { it.filters.modes == listOf("UPI") && sameWho(it) && it.intent == q.intent }
            }
            Intent.Trend -> if (who != null && onlyWho) {
                add("This month", "How much on $who this month") { it.intent == Intent.Total && it.period == Period.Named(NamedPeriod.ThisMonth) && sameWho(it) }
                if (f.payees.isEmpty()) add("Its payees", "Top payees for $who") { it.intent == Intent.Top && it.by == GroupBy.Payee && sameWho(it) }
            } else {
                if (period != Period.Named(NamedPeriod.ThisYear)) add("This year", "Spending by month this year") { it.intent == Intent.Trend && it.period == Period.Named(NamedPeriod.ThisYear) }
                add("Top categories", "Top categories this month") { it.intent == Intent.Top }
            }
            Intent.Balance -> {
                if (q.balance != BalanceOf.NetWorth) add("Net worth", "What's my net worth?") { it.intent == Intent.Balance && it.balance == BalanceOf.NetWorth }
                if (q.balance != BalanceOf.CardOwed) add("Owed on cards", "How much do I owe on cards?") { it.intent == Intent.Balance && it.balance == BalanceOf.CardOwed }
                add("Investments", "What are my investments worth?") { it.intent == Intent.Holdings }
            }
            Intent.Bills -> {
                if (q.bills != BillsShow.Overdue) add("Overdue", "Which bills are overdue?") { it.intent == Intent.Bills && it.bills == BillsShow.Overdue }
                add("Regular payments", "What are my regular payments?") { it.intent == Intent.Recurring }
            }
            Intent.Holdings -> add("Net worth", "What's my net worth?") { it.intent == Intent.Balance && it.balance == BalanceOf.NetWorth }
            else -> add("Spending this month", "How much did I spend this month?") { it.intent == Intent.Total }
        }
        // A question that left something out offers it back first: the same question with nothing left out.
        val include = if (q.exclude.empty) emptyList() else listOf(FollowUp(INCLUDE, "Include what was left out", q.copy(exclude = Exclude())))
        return (include + cands.mapNotNull { (label, question, ok) ->
            val parsed = read(question, q, today, known) ?: return@mapNotNull null
            if (!ok(parsed) || parsed == q) null else FollowUp(label, question, parsed)
        }).distinctBy { it.query }.take(MAX)
    }
}

/** The plain words of a structured query, for "How I got this": one line per thing it says. */
object QueryWords {
    fun lines(q: AskQuery, today: LocalDate): List<Pair<String, String>> {
        val f = q.filters
        val period = (q.period ?: Periods.default(q))?.let { Periods.resolve(it, today).label }
        return listOfNotNull(
            "Asked for" to q.intent.key.replace('_', ' '),
            q.measure?.let { "Counting" to Measures.title(it).lowercase() },
            period?.let { "Over" to it },
            q.compareTo?.let { "Against" to Periods.resolve(it, today).label },
            f.categories.takeIf { it.isNotEmpty() }?.let { "Categories" to it.joinToString(", ") },
            f.payees.takeIf { it.isNotEmpty() }?.let { "Payee words" to it.joinToString(", ") },
            f.tags.takeIf { it.isNotEmpty() }?.let { "Tags" to it.joinToString(", ") },
            f.routine?.let { "Routine" to it },
            f.account?.let { "Account" to it },
            f.modes.takeIf { it.isNotEmpty() }?.let { "Paid by" to it.joinToString(", ") },
            f.direction?.let { "Direction" to it.key },
            if (f.minMinor != null || f.maxMinor != null) "Amount" to listOfNotNull(f.minMinor?.let { "from ${Executor.rs(it)}" }, f.maxMinor?.let { "up to ${Executor.rs(it)}" }).joinToString(" ") else null,
            f.times.takeIf { it.isNotEmpty() }?.let { "Time of day" to it.joinToString(", ") { w -> Restate.window(w) } },
            f.weekdays.takeIf { it.isNotEmpty() }?.let { "Days" to it.sortedBy { d -> d.value }.joinToString(", ") { d -> d.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) } },
            f.inStatement?.let { "Statement" to if (it) "in a statement" else "not in a statement yet" },
            f.text?.let { "Matching" to it },
            q.exclude.takeIf { !it.empty }?.let { "Leaving out" to leaving(it) },
            q.by?.let { "Grouped by" to it.key },
            q.rank?.let { "Ranked by" to it.key },
            q.n?.let { "How many" to "$it" },
            q.per?.let { "Per" to it.key },
            q.balance?.let { "Balance" to it.key.replace('_', ' ') },
            q.bills?.let { "Bills" to it.key },
            q.holdings?.let { "Holdings" to it.key.replace('_', ' ') },
        )
    }
}

/** What [x] leaves out, in a few words: "payments to mammy of ₹30,000 · category Rent". */
private fun leaving(x: Exclude): String = listOfNotNull(
    x.payees.takeIf { it.isNotEmpty() }?.let { p -> "payments to " + p.joinToString(" or ") + when {
        x.minMinor != null && x.minMinor == x.maxMinor -> " of ${Executor.rs(x.minMinor)}"
        x.sized -> " of " + listOfNotNull(x.minMinor?.let { "from ${Executor.rs(it)}" }, x.maxMinor?.let { "up to ${Executor.rs(it)}" }).joinToString(" ")
        else -> ""
    } },
    x.ids.takeIf { it.isNotEmpty() }?.let { "${it.size} picked payment${if (it.size == 1) "" else "s"}" },
    x.categories.takeIf { it.isNotEmpty() }?.let { "category " + it.joinToString(", ") },
    x.tags.takeIf { it.isNotEmpty() }?.let { "tag " + it.joinToString(", ") },
    x.titles.takeIf { it.isNotEmpty() }?.let { "title " + it.joinToString(", ") { t -> "“$t”" } },
).joinToString(" · ")

/** An answer as plain text, for Copy and Share: the question, the sentence with its figure, what was counted, and how it was read. */
object AnswerText {
    fun of(question: String, outcome: Outcome, source: Source?, callouts: List<String> = emptyList()): String {
        val body = when (outcome) {
            is Outcome.Answered -> listOf(outcome.answer.sentence) + callouts + listOf(outcome.answer.restatement) + listOfNotNull(outcome.answer.note)
            is Outcome.Clarify -> listOf(outcome.question, outcome.choices.joinToString(" · ") { it.label })
            is Outcome.CantAnswer -> listOfNotNull(outcome.message, outcome.note)
            is Outcome.Advice -> listOfNotNull(outcome.message, outcome.facts?.sentence)
            is Outcome.Help -> listOf(outcome.lead) + outcome.groups.map { g -> g.title + ": " + g.chips.joinToString(" · ") } + outcome.limits
            is Outcome.Said -> listOf(outcome.text)
            is Outcome.Composed -> listOf(outcome.text) + listOfNotNull(outcome.answer?.restatement, outcome.note)
        }
        val foot = (source?.footer ?: Source.Rules.footer) + ", worked out by Passbook from my own records."
        return (listOf("Q: ${question.trim()}", "") + body + listOf("", foot)).joinToString("\n")
    }
}

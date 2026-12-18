package app.passbook.ask

import app.passbook.data.CashFlow
import app.passbook.data.FlowRow
import app.passbook.data.Recurring
import app.passbook.data.Spending
import app.passbook.data.TxnRow
import app.passbook.ui.CardBalance
import app.passbook.ui.Dates
import app.passbook.ui.LedgerQuery
import app.passbook.ui.Money
import app.passbook.ui.NetWorth
import app.passbook.ui.NetWorthShown
import app.passbook.ui.needsAttention
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * What each measure counts, defined once and the same as the screens: spending as Home, the breakdown and the budget sum it
 * ([Spending.ofRows]: matched refunds netted per category and cash-flow month, never below nothing); money in and net cash flow as
 * the cash-flow page does ([CashFlow]); money out as that page and Home's "Money out" do ([CashFlow.outMinor]), which is not
 * always what was spent; invested as Home's "Invested this month" does; refunds as [Spending.isRefund].
 * Only counted rows on counted accounts are ever passed in.
 */
object Measures {
    fun rows(m: Measure?, rows: List<TxnRow>, ledger: Ledger): List<TxnRow> = when (m) {
        null -> rows
        Measure.Spending -> rows.filter { ledger.counts(it) && (Spending.isSpend(it) || Spending.nets(it)) }
        // Every payment that counts towards cash flow, whatever it is filed under, and the matched refunds that lower what went out.
        Measure.MoneyOut -> rows.filter { flows(it, ledger) && (it.amountMinor < 0 || Spending.nets(it)) }
        Measure.Income -> rows.filter { flows(it, ledger) && it.amountMinor > 0 && !Spending.nets(it) && !Spending.isUnmatchedRefund(it) }
        Measure.Invested -> rows.filter { it.amountMinor < 0 && it.categoryName == "Investment" }
        Measure.Refunds -> rows.filter { ledger.counts(it) && Spending.isRefund(it) }
        Measure.Net -> rows.filter { flows(it, ledger) }
        // Both ways with someone: every counted payment to or from them, never a move between the owner's own accounts.
        Measure.Exchange -> rows.filter { ledger.counts(it) && it.categoryKind != "transfer" && it.categorySource != "transfer" && it.categoryName != "Own transfer" }
    }

    /** Cash flow's rule: on a counted account and not a transfer (Home's IS_FLOW). */
    private fun flows(r: TxnRow, ledger: Ledger) = ledger.counts(r) && r.categoryKind != "transfer"

    private fun flowRow(r: TxnRow) = FlowRow(r.postedAt, r.amountMinor, refund = Spending.nets(r), month = r.cashflowMonth, unmatchedRefund = Spending.isUnmatchedRefund(r))

    /** The figure of [rows] already chosen by [rows]. Spending and money in are positive. */
    fun total(m: Measure?, chosen: List<TxnRow>): Long = when (m) {
        Measure.Spending -> Spending.ofRows(chosen)
        Measure.MoneyOut -> CashFlow.of(chosen.map(::flowRow)).outMinor
        Measure.Income -> CashFlow.of(chosen.map(::flowRow)).inMinor
        Measure.Invested -> chosen.sumOf { -it.amountMinor }
        Measure.Refunds -> chosen.sumOf { it.amountMinor }
        Measure.Net -> CashFlow.of(chosen.map(::flowRow)).netMinor
        Measure.Exchange, null -> chosen.sumOf { it.amountMinor }
    }

    /** The rows counted one by one: payments, not the refunds netted off them. */
    fun counted(m: Measure?, chosen: List<TxnRow>): List<TxnRow> = when (m) {
        Measure.Spending, Measure.MoneyOut -> chosen.filter { it.amountMinor < 0 }
        else -> chosen
    }

    fun noun(m: Measure?, n: Int): String {
        val (one, many) = when (m) {
            Measure.Spending -> "payment" to "payments"
            Measure.Income -> "payment in" to "payments in"
            Measure.MoneyOut -> "payment out" to "payments out"
            Measure.Invested -> "investment" to "investments"
            Measure.Refunds -> "refund" to "refunds"
            Measure.Net, Measure.Exchange, null -> "transaction" to "transactions"
        }
        return if (n == 1) one else many
    }

    fun title(m: Measure?): String = when (m) {
        Measure.Spending -> "Spending"; Measure.Income -> "Money in"; Measure.MoneyOut -> "Money out"; Measure.Invested -> "Invested"; Measure.Refunds -> "Refunds"; Measure.Net -> "Net cash flow"; Measure.Exchange -> "Money both ways"; null -> "Transactions"
    }
}

/**
 * Runs a query on the ledger. Pure: the same query on the same lists always gives the same answer, worked out with the app's own
 * definitions. Every sentence comes from a template here; nothing is phrased by a model.
 */
object Executor {
    fun rs(minor: Long): String = Money.plain(minor, paise = minor % 100 != 0L)

    private val dayMonth = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    /** "1 Dec": the day a row was posted, in the ledger's time. */
    fun day(t: TxnRow, ledger: Ledger): String = Instant.ofEpochMilli(t.postedAt).atZone(ledger.zone).toLocalDate().format(dayMonth)

    /**
     * A question the owner asked (typed, read by a model, or a tool call): as [run], except that a payment it names to leave out (a payee
     * with an amount, or ids) that is not among its rows is asked back, never answered as though something had been left out.
     */
    fun ask(q0: AskQuery, ledger: Ledger): Outcome = run(q0, ledger, strict = true)

    fun run(q0: AskQuery, ledger: Ledger): Outcome = run(q0, ledger, strict = false)

    private fun run(q0: AskQuery, ledger: Ledger, strict: Boolean): Outcome {
        val q = q0.copy(period = q0.period ?: Periods.default(q0), compareTo = q0.compareTo ?: if (q0.intent == Intent.Compare) Period.Named(NamedPeriod.LastMonth) else null)
        val resolved = when (val r = Resolver.resolve(q, ledger) { Suggest.near(q) }) {
            is Resolver.Ok -> r.r
            is Resolver.Ask -> return r.outcome
            is Resolver.Missing -> return r.outcome
        }
        val ctx = Ctx(resolved.exclude?.let { q.copy(exclude = it) } ?: q, ledger, resolved)
        if (strict) unmatched(ctx)?.let { return it }
        val out = answer(ctx)
        return if (ctx.q.exclude.empty) out else excluding(out, ctx)
    }

    private fun answer(ctx: Ctx): Outcome {
        val q = ctx.q
        return when (q.intent) {
            Intent.Total -> total(ctx)
            Intent.List -> list(ctx)
            Intent.Count -> count(ctx)
            Intent.Top -> top(ctx)
            Intent.Compare -> compare(ctx)
            Intent.Average -> average(ctx)
            Intent.Largest, Intent.Smallest -> extreme(ctx)
            Intent.Trend -> trend(ctx)
            Intent.Balance -> balance(ctx)
            Intent.Bills -> bills(ctx)
            Intent.Holdings -> holdings(ctx)
            Intent.Review -> review(ctx)
            Intent.Coverage -> coverage(ctx)
            Intent.When -> whenPaid(ctx)
            Intent.Recurring -> recurring(ctx)
        }
    }

    /**
     * The rows of [extra] the query would pick (period, filters and measure), as it picks from the ledger. Used to say how many
     * "Not counted" rows an answer left out; nothing here is added up. Empty when the query's names do not resolve.
     */
    fun matching(q0: AskQuery, ledger: Ledger, extra: List<TxnRow>): List<TxnRow> {
        if (extra.isEmpty()) return emptyList()
        val q = q0.copy(period = q0.period ?: Periods.default(q0))
        val r = (Resolver.resolve(q, ledger) { emptyList() } as? Resolver.Ok)?.r ?: return emptyList()
        val c = Ctx(r.exclude?.let { q.copy(exclude = it) } ?: q, ledger, r)
        return Measures.rows(q.measure, c.inSpan(c.filtered(extra)), ledger)
    }

    private class Ctx(val q: AskQuery, val ledger: Ledger, val r: Resolver.Resolved) {
        val span: Periods.Span? = q.period?.let { Periods.resolve(it, ledger.today) }
        fun day(t: TxnRow): LocalDate = Instant.ofEpochMilli(t.postedAt).atZone(ledger.zone).toLocalDate()
        private val text = q.filters.text?.let { LedgerQuery(it) }

        /** Every row-level filter except the period, with what the query leaves out taken away. */
        fun filtered(rows: List<TxnRow> = ledger.rows): List<TxnRow> = picked(rows).let { p -> if (q.exclude.empty) p else p.filter { part(it) == null } }

        /**
         * Which part of [AskQuery.exclude] leaves [t] out, or null when none does: 0 ids, 1 payees (with their amount), 2 categories (with
         * their subcategories), 3 tags, 4 titles. A payee's amount narrows to payments out, or money in when money in is what is counted.
         * A matched refund goes with the payment it returns ([Ledger.paymentOf]): a payment left out takes its refund with it, or the
         * refund would be taken off the rest of its category and month.
         */
        fun part(t: TxnRow): Int? {
            val x = q.exclude
            if (x.empty) return null
            fun sized(): Boolean {
                if (!x.sized) return true
                val a = kotlin.math.abs(t.amountMinor)
                val way = when (q.measure) { Measure.Income -> t.amountMinor > 0; Measure.Exchange -> true; else -> t.amountMinor < 0 }
                return way && (x.minMinor == null || a >= x.minMinor) && (x.maxMinor == null || a <= x.maxMinor)
            }
            return when {
                t.id in x.ids -> 0
                r.exKeys != null && Resolver.payeeKey(t) in r.exKeys && sized() -> 1
                x.categories.any { ledger.inCategory(t, it) } -> 2
                r.exTags != null && ledger.tags[t.id].orEmpty().any { it.lowercase() in r.exTags } -> 3
                x.titles.any { w -> ledger.titles[t.id]?.contains(w.trim(), ignoreCase = true) == true } -> 4
                else -> ledger.paymentOf[t.id]?.let { part(it) }
            }
        }

        /** The rows the question would count over [spans] had it left nothing out, that its exclusion leaves out. */
        fun leftOut(spans: List<Periods.Span?>): List<TxnRow> =
            spans.flatMap { s -> Measures.rows(q.measure, inSpan(picked(), s), ledger).filter { part(it) != null } }.distinctBy { it.id }.sortedBy { it.postedAt }

        /** Every row-level filter except the period, before anything is left out. */
        fun picked(rows: List<TxnRow> = ledger.rows): List<TxnRow> {
            val f = q.filters
            val accountKeys = r.accounts?.map { it.name to it.masked }?.toSet()
            return rows.filter { t ->
                (f.categories.isEmpty() || f.categories.any { ledger.inCategory(t, it) }) &&
                    (r.payeeKeys == null || Resolver.payeeKey(t) in r.payeeKeys) &&
                    (r.routineIds == null || t.id in r.routineIds) &&
                    (r.tags == null || ledger.tags[t.id].orEmpty().any { it.lowercase() in r.tags }) &&
                    (accountKeys == null || (t.accountName to t.masked) in accountKeys) &&
                    (f.modes.isEmpty() || t.mode.uppercase() in f.modes) &&
                    (f.direction == null || (if (f.direction == Direction.Out) t.amountMinor < 0 else t.amountMinor > 0)) &&
                    (f.minMinor == null || kotlin.math.abs(t.amountMinor) >= f.minMinor) &&
                    (f.maxMinor == null || kotlin.math.abs(t.amountMinor) <= f.maxMinor) &&
                    (text == null || text.matches(t, ledger.titles[t.id].orEmpty())) &&
                    (f.inStatement == null || t.inStatement == f.inStatement) &&
                    (f.times.isEmpty() || Instant.ofEpochMilli(t.postedAt).atZone(ledger.zone).toLocalTime().let { tm -> f.times.any { it.holds(tm) } }) &&
                    (f.weekdays.isEmpty() || day(t).dayOfWeek in f.weekdays)
            }
        }

        fun inSpan(rows: List<TxnRow>, s: Periods.Span? = span): List<TxnRow> = if (s == null) rows else rows.filter { s.holds(it.cashflowMonth, day(it)) }
        /** The rows of the question: period, filters and measure. Newest first. */
        val chosen: List<TxnRow> by lazy { Measures.rows(q.measure, inSpan(filtered()), ledger).sortedByDescending { it.postedAt } }

        fun restate(prefix: String = Measures.title(q.measure), s: Periods.Span? = span, scope: Boolean = true): String = Restate.of(q, r, prefix, s, scope)
    }

    /**
     * An answer with what was left out said in its sentence and its restatement: "…, excluding ₹30,000 to Mammy on 1 Dec (1 payment)".
     * Each part is what it took away from this answer's own rows; a part that took nothing away is said in the note instead.
     */
    private fun excluding(o: Outcome, c0: Ctx): Outcome {
        val a = (o as? Outcome.Answered)?.answer ?: return o
        val c = Ctx(a.query, c0.ledger, c0.r)
        val spans = listOf(c.span) + listOfNotNull(a.query.compareTo?.takeIf { a.query.intent == Intent.Compare }?.let { Periods.resolve(it, c.ledger.today) })
        val left = c.leftOut(spans)
        val (words, none) = exclusionWords(c, left)
        val sentence = if (words == null) a.sentence else a.sentence.trimEnd().removeSuffix(".") + ", " + words + "."
        val restatement = if (words == null) a.restatement else a.restatement + " · " + words
        // The same sums as figures: each part, each payment's amount where the words say "each", and all of it when there are several parts.
        val m = c.q.measure
        fun stated(rows: List<TxnRow>) = Stated(kotlin.math.abs(Measures.total(m, rows)), Measures.counted(m, rows).size.takeIf { it > 0 } ?: rows.size)
        val parts = left.groupBy { c.part(it)!! }.values.flatMap { rows ->
            listOf(stated(rows)) + listOfNotNull(Measures.counted(m, rows).takeIf { it.size > 1 }?.map { kotlin.math.abs(it.amountMinor) }?.distinct()?.singleOrNull()?.let { Stated(it) })
        }
        val whole = if (left.groupBy { c.part(it) }.size > 1) listOf(stated(left)) else emptyList()
        return Outcome.Answered(a.copy(sentence = sentence, restatement = restatement, note = listOfNotNull(a.note, none).joinToString(" ").ifEmpty { null }, stated = a.stated + parts + whole))
    }

    /** The words for what [left] holds, part by part, and a note for the parts that left nothing out. */
    private fun exclusionWords(c: Ctx, left: List<TxnRow>): Pair<String?, String?> {
        val x = c.q.exclude; val m = c.q.measure
        val byPart = left.groupBy { c.part(it)!! }
        val period = c.span?.label ?: "all time"
        fun who(part: Int, rows: List<TxnRow>): String = when (part) {
            0 -> rows.mapNotNull { it.payee }.distinct().singleOrNull()?.let { "${if (rows.all { it.amountMinor > 0 }) "from" else "to"} $it" } ?: "in the payments picked"
            1 -> "${if (m == Measure.Income) "from" else "to"} ${c.r.exPerson ?: x.payees.joinToString(" or ")}"
            2 -> "in " + x.categories.joinToString(" or ")
            3 -> "tagged " + c.r.exTagNames.joinToString(" or ")
            else -> "for " + x.titles.joinToString(" or ") { "“$it”" }
        }
        val present = listOfNotNull(0.takeIf { x.ids.isNotEmpty() }, 1.takeIf { x.payees.isNotEmpty() }, 2.takeIf { x.categories.isNotEmpty() }, 3.takeIf { x.tags.isNotEmpty() }, 4.takeIf { x.titles.isNotEmpty() })
        val phrases = present.mapNotNull { p ->
            val rows = byPart[p] ?: return@mapNotNull null
            val n = Measures.counted(m, rows).size.takeIf { it > 0 } ?: rows.size
            val one = Measures.counted(m, rows).singleOrNull() ?: rows.singleOrNull()
            val each = if (p == 1 && n > 1 && x.minMinor != null && x.minMinor == x.maxMinor) ", ${rs(x.minMinor)} each" else ""
            "${rs(kotlin.math.abs(Measures.total(m, rows)))} ${who(p, rows)}" + (if (n == 1 && one != null) " on ${day(one, c.ledger)}" else each)
        }
        val gone = present.filter { it !in byPart }.map { p ->
            when (p) {
                0 -> "the payments picked"; 1 -> who(1, emptyList()) + (if (x.sized) " of " + (if (x.minMinor == x.maxMinor) rs(x.minMinor!!) else "${x.minMinor?.let(::rs) ?: "any amount"} to ${x.maxMinor?.let(::rs) ?: "any amount"}") else "")
                else -> who(p, emptyList())
            }
        }
        val n = Measures.counted(m, left).size.takeIf { it > 0 } ?: left.size
        val words = if (phrases.isEmpty()) null else "excluding " + phrases.joinToString(" and ") + " ($n ${Measures.noun(m ?: Measure.Spending, n).let { if (m == null) (if (n == 1) "transaction" else "transactions") else it }})"
        val note = if (gone.isEmpty()) null else "Nothing ${gone.joinToString(" or ")} in $period, so nothing was left out for ${if (gone.size == 1) "it" else "them"}."
        return words to note
    }

    /**
     * A payment the owner named to leave out that is not among the question's rows: "30000 sent to Mammy" when no ₹30,000 went to Mammy
     * this month, or ids from another period. Asked back with what is there, never answered as though it had been left out.
     */
    private fun unmatched(c: Ctx): Outcome.Clarify? {
        val x = c.q.exclude
        if (x.empty) return null
        val spans = listOf(c.span) + listOfNotNull(c.q.compareTo?.takeIf { c.q.intent == Intent.Compare }?.let { Periods.resolve(it, c.ledger.today) })
        val left = c.leftOut(spans)
        val period = c.span?.label ?: "all time"
        fun keep(e: Exclude) = c.q.copy(exclude = e)
        if (x.sized && c.r.exKeys != null && left.none { c.part(it) == 1 }) {
            val size = if (x.minMinor == x.maxMinor) rs(x.minMinor!!) else "${x.minMinor?.let(::rs) ?: "any amount"} to ${x.maxMinor?.let(::rs) ?: "any amount"}"
            val who = c.r.exPerson ?: x.payees.joinToString(" or ")
            val theirs = spans.flatMap { s -> Measures.rows(c.q.measure, c.inSpan(c.picked(), s), c.ledger) }.filter { Resolver.payeeKey(it) in c.r.exKeys && it.amountMinor < 0 }.distinctBy { it.id }
            val target = x.minMinor ?: x.maxMinor ?: 0L
            val plain = x.copy(payees = emptyList(), payeeExact = false, minMinor = null, maxMinor = null)
            val choices = theirs.sortedBy { kotlin.math.abs(-it.amountMinor - target) }.take(3).map { t ->
                Choice("Leave out ${rs(-t.amountMinor)} on ${day(t, c.ledger)}", keep(plain.copy(ids = (plain.ids + t.id).distinct())))
            } + listOfNotNull(
                if (theirs.size > 1) Choice("Leave out all ${theirs.size} to $who", keep(x.copy(minMinor = null, maxMinor = null))) else null,
                Choice(if (plain.empty) "Leave nothing out" else "Leave out only the rest", keep(plain)),
            )
            return Outcome.Clarify("No $size payment to $who in $period to leave out." + if (theirs.isEmpty()) "" else " Did you mean one of these?", choices)
        }
        if (x.ids.isNotEmpty() && left.none { c.part(it) == 0 }) {
            val rest = x.copy(ids = emptyList())
            return Outcome.Clarify("The payments picked to leave out are not in $period.", listOf(Choice(if (rest.empty) "Leave nothing out" else "Leave out only the rest", keep(rest))))
        }
        return null
    }

    private fun Ctx.empty(): String? = if (chosen.isEmpty()) "Nothing in your records matches this." else null

    /**
     * Money both ways with one person or shop: sent (out to them) and received (in from them), each with its rows, and the net. The
     * headline is the net, always with the two parts said, never one unlabelled total.
     */
    private fun exchange(c: Ctx): Outcome {
        val rows = c.chosen.sortedBy { it.postedAt }
        val out = rows.filter { it.amountMinor < 0 }; val inn = rows.filter { it.amountMinor > 0 }
        val sent = out.sumOf { -it.amountMinor }; val received = inn.sumOf { it.amountMinor }
        val net = received - sent
        val who = Restate.person(c.r)
        val period = c.span?.label ?: "all time"
        val netWords = when { net == 0L -> "even"; net < 0 -> "net ${rs(-net)} sent"; else -> "net ${rs(net)} received" }
        val sentence = if (rows.isEmpty()) "No money went to or came from $who, $period."
            else "With $who, $period: you sent ${rs(sent)} and received ${rs(received)}: $netWords."
        fun list(d: Direction) = c.q.copy(intent = Intent.List, measure = Measure.Exchange, sort = Sort.Oldest, filters = c.q.filters.copy(direction = d))
        val items = listOf(
            Item("Sent to $who", -sent, "${out.size} ${if (out.size == 1) "payment" else "payments"}", list(Direction.Out)),
            Item("Received from $who", received, "${inn.size} ${if (inn.size == 1) "payment" else "payments"}", list(Direction.In)),
        )
        return Outcome.Answered(Answer(c.q, Figure.Money(net, signed = true), sentence, c.restate() + " · ${rows.size} ${Measures.noun(Measure.Exchange, rows.size)}",
            heroLabel = if (net < 0) "Net sent" else if (net > 0) "Net received" else "Even", rows = rows, items = items, note = c.empty()))
    }

    private fun total(c: Ctx): Outcome {
        if (c.q.measure == Measure.Exchange) return exchange(c)
        val m = c.q.measure ?: Measure.Spending
        val cq = c.q.copy(measure = m)
        val ctx = Ctx(cq, c.ledger, c.r)
        val total = Measures.total(m, ctx.chosen)
        val n = Measures.counted(m, ctx.chosen).size
        val where = Restate.subject(cq, c.r)
        val period = ctx.span?.label ?: "all time"
        val sentence = when (m) {
            Measure.Spending -> if (total == 0L) "You spent nothing$where, $period." else "You spent ${rs(total)}$where, $period."
            Measure.MoneyOut -> if (total == 0L) "Nothing went out$where, $period." else "${rs(total)} went out$where, $period."
            Measure.Income -> "${rs(total)} came in$where, $period."
            Measure.Invested -> "You invested ${rs(total)}$where, $period."
            Measure.Refunds -> "${rs(total)} came back as refunds$where, $period."
            Measure.Net -> "Your net cash flow$where was ${if (total < 0) "−" else ""}${rs(kotlin.math.abs(total))}, $period."
            Measure.Exchange -> error("exchange is answered by exchange()")
        }
        return Outcome.Answered(Answer(cq, Figure.Money(total, signed = m == Measure.Net), sentence, ctx.restate() + " · $n ${Measures.noun(m, n)}", rows = ctx.chosen, note = ctx.empty()))
    }

    private fun list(c: Ctx): Outcome {
        val sorted = when (c.q.sort ?: Sort.Newest) {
            Sort.Newest -> c.chosen
            Sort.Oldest -> c.chosen.sortedBy { it.postedAt }
            Sort.Largest -> c.chosen.sortedByDescending { kotlin.math.abs(it.amountMinor) }
            Sort.Smallest -> c.chosen.sortedBy { kotlin.math.abs(it.amountMinor) }
        }
        val rows = c.q.limit?.let { sorted.take(it) } ?: sorted
        val n = rows.size
        val noun = Measures.noun(c.q.measure, n)
        val sum = if (c.q.measure != null && c.q.limit == null) Measures.total(c.q.measure, c.chosen) else null
        val sentence = if (n == 0) "No ${Measures.noun(c.q.measure, 2)}${Restate.subject(c.q, c.r)}, ${c.span?.label ?: "all time"}."
            else "$n $noun${Restate.subject(c.q, c.r)}, ${c.span?.label ?: "all time"}" + (if (sum != null) ", ${rs(kotlin.math.abs(sum))} in all." else ".")
        return Outcome.Answered(Answer(c.q, Figure.Count(n, noun), sentence, c.restate(), rows = rows, note = c.empty(), stated = listOfNotNull(sum?.let { Stated(kotlin.math.abs(it), n) })))
    }

    private fun count(c: Ctx): Outcome {
        val rows = Measures.counted(c.q.measure, c.chosen)
        val noun = Measures.noun(c.q.measure, rows.size)
        val sentence = "${rows.size} $noun${Restate.subject(c.q, c.r)}, ${c.span?.label ?: "all time"}."
        return Outcome.Answered(Answer(c.q, Figure.Count(rows.size, noun), sentence, c.restate(), rows = rows))
    }

    private class Group(val label: String, val rows: List<TxnRow>, val ask: AskQuery?)

    private fun top(c: Ctx): Outcome {
        val m = c.q.measure ?: Measure.Spending
        val ctx = Ctx(c.q.copy(measure = m), c.ledger, c.r)
        val by = c.q.by ?: GroupBy.Category
        val ask = { f: Filters -> AskQuery(Intent.Total, m, c.q.period, filters = f) }
        val groups: List<Group> = when (by) {
            GroupBy.Category -> ctx.chosen.groupBy { c.ledger.topCategory(it) }.map { (k, v) -> Group(k, v, ask(c.q.filters.copy(categories = listOf(k)))) }
            // Within the category the question named: each subcategory, and the category's own payments as "Other <category>" (which no
            // filter can name on its own, so it has no follow-up question).
            GroupBy.Subcategory -> {
                val b = c.ledger.categories
                ctx.chosen.groupBy { it.categoryId }.map { (id, v) ->
                    if (b.parentOf(id) != null) Group(b.name(id)!!, v, ask(c.q.filters.copy(categories = listOf(b.name(id)!!))))
                    else Group(if (id != null && b.hasChildren(id)) "Other ${b.name(id) ?: v.first().categoryName}" else v.first().categoryName ?: "Uncategorised", v, null)
                }
            }
            GroupBy.Payee -> ctx.chosen.groupBy { Resolver.payeeKey(it) }.mapNotNull { (k, v) -> if (k == null) null else Group(v.groupingBy { it.payee ?: it.payeeRaw!! }.eachCount().maxBy { it.value }.key, v, ask(c.q.filters.copy(payees = listOf(k), payeeExact = true))) }
            GroupBy.Tag -> ctx.chosen.flatMap { t -> c.ledger.tags[t.id].orEmpty().map { it to t } }.groupBy({ it.first.lowercase() }, { it.second })
                .map { (k, v) -> val name = c.ledger.tags.values.flatten().first { it.lowercase() == k }; Group(name, v.distinct(), ask(c.q.filters.copy(tags = listOf(name), tagExact = true))) }
        }
        val rank = c.q.rank ?: Rank.Total
        val ranked = groups.map { g -> Triple(g, Measures.total(m, g.rows), Measures.counted(m, g.rows).size) }
            .filter { if (rank == Rank.Total) it.second > 0 else it.third > 0 }
            .sortedWith(if (rank == Rank.Total) compareByDescending<Triple<Group, Long, Int>> { it.second }.thenByDescending { it.third } else compareByDescending<Triple<Group, Long, Int>> { it.third }.thenByDescending { it.second })
            .take(c.q.n ?: 5)
        val what = when (by) { GroupBy.Category -> "categories"; GroupBy.Subcategory -> "subcategories"; GroupBy.Payee -> "payees"; GroupBy.Tag -> "tags" }
        val items = ranked.map { (g, v, n) -> Item(g.label, v, "$n ${Measures.noun(m, n)}", g.ask) }
        val head = "Top ${if (ranked.size == 1) what.dropLast(if (what.endsWith("ies")) 3 else 1) + if (what.endsWith("ies")) "y" else "" else "${ranked.size} $what"} by ${if (rank == Rank.Total) Measures.title(m).lowercase() else "number of ${Measures.noun(m, 2)}"}"
        val first = ranked.firstOrNull()
            ?: return Outcome.Answered(Answer(ctx.q, Figure.Words("Nothing to rank"), "There is nothing to rank, ${ctx.span?.label ?: "all time"}.", ctx.restate(head)))
        val lead = if (rank == Rank.Total) rs(first.second) else "${first.third} ${Measures.noun(m, first.third)}"
        val sentence = "${first.first.label} comes first with $lead, ${ctx.span?.label ?: "all time"}" +
            (if (ranked.size > 1) ". Then " + ranked.drop(1).joinToString(", ") { (g, v, n) -> "${g.label} ${if (rank == Rank.Total) rs(v) else "$n"}" } + "." else ".")
        return Outcome.Answered(Answer(ctx.q, if (rank == Rank.Total) Figure.Money(first.second) else Figure.Count(first.third, Measures.noun(m, first.third)), sentence, ctx.restate(head),
            heroLabel = first.first.label, items = items, stated = ranked.map { (_, v, n) -> Stated(v, n) }))
    }

    private fun compare(c: Ctx): Outcome {
        val m = c.q.measure ?: Measure.Spending
        val ctx = Ctx(c.q.copy(measure = m), c.ledger, c.r)
        val a = ctx.span!!; val b = Periods.resolve(c.q.compareTo!!, c.ledger.today)
        val base = ctx.filtered()
        val ra = Measures.rows(m, ctx.inSpan(base, a), c.ledger); val rb = Measures.rows(m, ctx.inSpan(base, b), c.ledger)
        val ta = Measures.total(m, ra); val tb = Measures.total(m, rb)
        val d = ta - tb
        val more = when (m) { Measure.Spending, Measure.Invested -> "more"; else -> "higher" }
        val less = when (m) { Measure.Spending, Measure.Invested -> "less"; else -> "lower" }
        val diff = if (d == 0L) "the same as" else "${rs(kotlin.math.abs(d))} ${if (d > 0) more else less} than"
        val sentence = "${Measures.title(m)}${Restate.subject(ctx.q, c.r)}: ${rs(ta)} for ${a.label}, $diff ${rs(tb)} for ${b.label}."
        val open = a.to != null && !a.to.isBefore(c.ledger.today) && a.months != null && (a.to == c.ledger.today) && a.to != YearMonth.from(a.to).atEndOfMonth()
        return Outcome.Answered(Answer(ctx.q, Figure.Money(ta), sentence, ctx.restate("${Measures.title(m)}, ${a.label} compared with ${b.label}", s = null),
            items = listOf(Item(a.label, ta, "${Measures.counted(m, ra).size} ${Measures.noun(m, 2)}"), Item(b.label, tb, "${Measures.counted(m, rb).size} ${Measures.noun(m, 2)}")),
            bars = listOf(Bar(short(a), ta), Bar(short(b), tb)), rows = (ra + rb).sortedByDescending { it.postedAt },
            note = if (open) "The first period is not over yet." else null,
            stated = listOf(Stated(kotlin.math.abs(d)), Stated(ta, Measures.counted(m, ra).size), Stated(tb, Measures.counted(m, rb).size))))
    }

    private fun short(s: Periods.Span): String = s.months?.singleOrNull()?.let { Periods.monthLong(it) } ?: s.label.substringBefore(",")

    private fun average(c: Ctx): Outcome {
        val m = c.q.measure ?: Measure.Spending
        val ctx = Ctx(c.q.copy(measure = m), c.ledger, c.r)
        val total = Measures.total(m, ctx.chosen)
        val today = c.ledger.today
        val first = c.ledger.firstDay ?: today
        val span = ctx.span!!
        // A tag over all time, a month at a time: the tag page's own average, over the whole months since the first tagged payment,
        // a month with nothing counting as nothing and the month still going left out (app.passbook.data.TagAnalysis.averages).
        if (c.r.tags != null && span.all && (c.q.per ?: Per.Day) == Per.Month && m == Measure.Spending) {
            val a = app.passbook.data.TagAnalysis.averages(ctx.chosen, today)
            if (a.perMonth != null && a.since != null) {
                val whole = ctx.chosen.filter { it.cashflowMonth < YearMonth.from(today).toString() }
                val sum = Measures.total(m, whole)
                val over = "${a.months} whole month${if (a.months == 1) "" else "s"} since ${Periods.monthLong(a.since)}"
                return Outcome.Answered(Answer(ctx.q, Figure.Money(a.perMonth), "${rs(a.perMonth)} a month on average, ${rs(sum)} over the $over; this month so far is left out.",
                    ctx.restate("${Measures.title(m)} per month") + " · ${rs(sum)} over $over", rows = ctx.chosen,
                    note = if (a.activeMonths < a.months) "Months with nothing tagged count as nothing. Over only the ${a.activeMonths} month${if (a.activeMonths == 1) "" else "s"} with spending it is ${rs(a.perActiveMonth ?: 0)} a month." else null,
                    stated = listOfNotNull(Stated(sum), a.perActiveMonth?.let { Stated(it) })))
            }
        }
        // Days before the ledger begins, and after today, hold nothing because nothing was read for them, not because nothing was spent.
        val from = maxOf(span.from ?: first, first); val to = minOf(span.to ?: today, today)
        val days = (ChronoUnit.DAYS.between(from, to) + 1).coerceAtLeast(1)
        val per = c.q.per ?: Per.Day
        val (avg, over) = when (per) {
            Per.Day -> div(total, days) to "$days day${if (days == 1L) "" else "s"}"
            Per.Week -> div(total * 7, days) to "$days day${if (days == 1L) "" else "s"}"
            Per.Month -> {
                val months = span.months?.filter { !it.atEndOfMonth().isBefore(from) && !it.atDay(1).isAfter(to) }?.size?.toLong()
                    ?: (ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(to)) + 1)
                div(total, months.coerceAtLeast(1)) to "$months month${if (months == 1L) "" else "s"}"
            }
        }
        val clipped = span.from != null && span.from.isBefore(first)
        val sentence = "${rs(avg)} a ${per.key} on average, ${rs(total)} over $over, ${span.label}."
        return Outcome.Answered(Answer(ctx.q, Figure.Money(avg), sentence, ctx.restate("${Measures.title(m)} per ${per.key}") + " · ${rs(total)} over $over",
            rows = ctx.chosen, note = if (clipped) "Your records begin on ${Periods.range(first, first)}, so days before that are not counted." else null, stated = listOf(Stated(total))))
    }

    /** Paise divided and rounded half up, once. */
    private fun div(a: Long, b: Long): Long = BigDecimal(a).divide(BigDecimal(b), 0, RoundingMode.HALF_UP).toLong()

    private fun extreme(c: Ctx): Outcome {
        val biggest = c.q.intent == Intent.Largest
        // Payments only: a refund netted off spending is not itself a payment.
        val pool = when (c.q.measure) { Measure.Spending, Measure.MoneyOut -> c.chosen.filter { it.amountMinor < 0 }; Measure.Income -> c.chosen.filter { it.amountMinor > 0 }; else -> c.chosen }
        val sorted = if (biggest) pool.sortedByDescending { kotlin.math.abs(it.amountMinor) } else pool.sortedBy { kotlin.math.abs(it.amountMinor) }
        val n = c.q.n ?: 1
        val rows = sorted.take(n)
        val word = if (biggest) "biggest" else "smallest"
        val noun = Measures.noun(c.q.measure, if (n == 1) 1 else 2)
        val head = (if (n == 1) "The $word $noun" else "The $n $word ${Measures.noun(c.q.measure, 2)}")
        val top = rows.firstOrNull() ?: return Outcome.Answered(Answer(c.q, Figure.Words("None"), "No ${Measures.noun(c.q.measure, 2)}${Restate.subject(c.q, c.r)}, ${c.span?.label ?: "all time"}.", c.restate(head), note = c.empty()))
        val who = top.payee ?: if (top.amountMinor < 0) "an unknown payee" else "an unknown sender"
        val sentence = "$head${Restate.subject(c.q, c.r)}, ${c.span?.label ?: "all time"}: ${rs(kotlin.math.abs(top.amountMinor))} ${if (top.amountMinor < 0) "to" else "from"} $who on ${Dates.longDate(top.postedAt)}."
        return Outcome.Answered(Answer(c.q, Figure.Money(kotlin.math.abs(top.amountMinor)), sentence, c.restate(head), heroLabel = who, rows = rows))
    }

    private fun trend(c: Ctx): Outcome {
        val m = c.q.measure ?: Measure.Spending
        val ctx = Ctx(c.q.copy(measure = m), c.ledger, c.r)
        val span = ctx.span!!
        val today = c.ledger.today
        val first = c.ledger.firstDay ?: today
        val months = (span.months ?: run {
            val a = YearMonth.from(span.from ?: first); val b = YearMonth.from(minOf(span.to ?: today, today))
            generateSequence(a) { it.plusMonths(1) }.takeWhile { !it.isAfter(b) }.toList()
        }).filter { !it.isAfter(YearMonth.from(today)) && !it.isBefore(YearMonth.from(first)) }.takeLast(24)
        val base = Measures.rows(m, ctx.filtered(), c.ledger)
        val byMonth = months.map { ym -> ym to Measures.total(m, base.filter { it.cashflowMonth == ym.toString() }) }
        val total = byMonth.sumOf { it.second }
        val sentence = if (byMonth.isEmpty()) "Nothing in your records for ${span.label}." else
            "${Measures.title(m)}${Restate.subject(ctx.q, c.r)} by month: " + byMonth.joinToString(", ") { (ym, v) -> "${Periods.monthShort(ym, today)} ${rs(v)}" } + "."
        return Outcome.Answered(Answer(ctx.q, Figure.Money(total, signed = m == Measure.Net), sentence, ctx.restate("${Measures.title(m)} by month"),
            items = byMonth.reversed().map { (ym, v) -> Item(Periods.monthLong(ym) + if (ym == YearMonth.from(today)) " so far" else "", v, ask = AskQuery(Intent.Total, m, Period.Month(ym), filters = c.q.filters)) },
            bars = byMonth.map { (ym, v) -> Bar(Periods.monthShort(ym, today).take(3), v) },
            rows = base.filter { b -> months.any { it.toString() == b.cashflowMonth } }.sortedByDescending { it.postedAt },
            note = if (months.isNotEmpty() && YearMonth.from(first) > YearMonth.from(span.from ?: first)) "Your records begin in ${Periods.monthLong(YearMonth.from(first))}." else null))
    }

    private fun balance(c: Ctx): Outcome {
        val accounts = c.ledger.accounts
        fun has(a: app.passbook.data.Account) = a.balanceMinor?.let { rs(it) } ?: "not known"
        fun accountItem(a: app.passbook.data.Account) = Item(Resolver.label(a), a.balanceMinor, if (a.balanceMinor == null) "Balance not known yet" else a.balanceAsOf?.let { "as of " + Dates.shortDateTime(it) })
        // A card's figure is dated as its own page dates it ([app.passbook.ui.CardView.owedAsOf]): the account's own date, which the
        // ledger sets to the newest payment the balance counts. A row the balance does not hold never moves it.
        fun asOf(a: app.passbook.data.Account) = a.balanceAsOf?.let { ", as of ${Dates.shortDateTime(it)}" } ?: ""
        /** A card as its row on the Cards page has it ([CardBalance]): what it owes, what it holds for the owner when it is in credit, or that no balance is known. */
        fun cardItem(a: app.passbook.data.Account) = Item(Resolver.label(a), a.balanceMinor?.let(CardBalance::owedMinor),
            if (a.balanceMinor == null) "Not known" else if (a.balanceMinor > 0) "${rs(CardBalance.heldMinor(a.balanceMinor))} held for you" else "owed")
        /**
         * What is owed on [cards], by the one rule the Cards page, Home and net worth share: each card owes what its balance says, and a
         * card in credit owes nothing, so it never cancels another card's debt. With cards but no balance known for any of them there is
         * no figure to give: it is not known, as Home says, never ₹0.
         */
        fun owedOn(cards: List<app.passbook.data.Account>): Outcome {
            val unknown = cards.count { it.balanceMinor == null }
            if (cards.isNotEmpty() && unknown == cards.size) return Outcome.Answered(Answer(c.q, Figure.Words("Not known yet"),
                "What is owed on your card${if (cards.size == 1) "" else "s"} is not known yet.", "Owed on cards, as the cards last said", items = cards.map(::cardItem)))
            // The Cards page's total and Home's ([app.passbook.ui.cardsOwedMinor]): what each card owes as its row reads, added up. The
            // paise added up are on no screen, and read as a figure they can be a rupee from the page this answer is set beside.
            val owed = app.passbook.ui.cardsOwedMinor(cards) ?: 0L
            return Outcome.Answered(Answer(c.q, Figure.Money(owed), if (owed == 0L) "Nothing is owed on your cards, as far as they say." else "You owe ${rs(owed)} on your cards.",
                "Owed on cards, as the cards last said", items = cards.map(::cardItem),
                note = if (unknown > 0) "$unknown card${if (unknown == 1) " has" else "s have"} no known balance and ${if (unknown == 1) "is" else "are"} left out." else null))
        }
        /**
         * One card the question named, as its row on the Cards page has it. A card's balance is what is owed on it, said as an amount
         * owed and never as a sum below nothing. A card in credit owes nothing: asked for its balance ([owedAsked] false) the figure is
         * what it holds for the owner; asked what is owed on it, the figure is nothing and the words say what it holds.
         */
        fun oneCard(a: app.passbook.data.Account, owedAsked: Boolean): Outcome {
            val label = Resolver.label(a); val from = a.balanceSource?.let { ", from the $it" } ?: ""
            val b = a.balanceMinor ?: return Outcome.Answered(Answer(c.q, Figure.Words("Not known yet"), "$label: not known.", "Balance of $label", items = listOf(cardItem(a))))
            val owed = CardBalance.owedMinor(b); val held = CardBalance.heldMinor(b)
            return Outcome.Answered(when {
                owed > 0 -> Answer(c.q, Figure.Money(owed), "You owe ${rs(owed)} on $label${asOf(a)}.", "Owed on $label$from", items = listOf(cardItem(a)))
                held > 0 && !owedAsked -> Answer(c.q, Figure.Money(held), "$label holds ${rs(held)} for you${asOf(a)}; nothing is owed on it.", "Balance of $label$from", items = listOf(cardItem(a)))
                held > 0 -> Answer(c.q, Figure.Money(0), "Nothing is owed on $label: it holds ${rs(held)} for you${asOf(a)}.", "Owed on $label$from", items = listOf(cardItem(a)), stated = listOf(Stated(held)))
                else -> Answer(c.q, Figure.Money(0), "Nothing is owed on $label${asOf(a)}.", "Owed on $label$from", items = listOf(cardItem(a)))
            })
        }
        val named = c.r.accounts
        val of = c.q.balance ?: if (named != null) BalanceOf.Account else BalanceOf.All
        // Cards the question named ("my Larch card", "the balance on my cards"): what is owed on them, whether it asked for a balance or for what is owed.
        if ((of == BalanceOf.Account || of == BalanceOf.CardOwed) && named != null && named.isNotEmpty() && named.all { it.kind == "card" })
            return if (named.size == 1) oneCard(named[0], of == BalanceOf.CardOwed) else owedOn(named)
        // What is owed is asked of cards only. The names are matched to cards alone when the question is resolved ([Resolver.resolve]);
        // should an account that is not a card still be among them, its balance is never said as money owed: there is no answer.
        if (of == BalanceOf.CardOwed && named != null && named.any { it.kind != "card" })
            return Outcome.CantAnswer(Resolver.notACard(named.filter { it.kind != "card" }, c.q.filters.account.orEmpty()), Suggest.near(c.q))
        return when (of) {
            BalanceOf.All -> {
                val banks = accounts.filter { it.kind == "bank" }
                val known = banks.mapNotNull { it.balanceMinor }
                val unknown = banks.count { it.balanceMinor == null }
                if (known.isEmpty()) return Outcome.Answered(Answer(c.q, Figure.Words("Not known yet"), "No bank balance is known yet.", "Balances of bank accounts", items = banks.map(::accountItem)))
                // The Accounts page's "in all" and Home's "In bank": each balance as its row reads, added up, never the paise added up.
                val total = app.passbook.ui.Rounded.total(known)
                Outcome.Answered(Answer(c.q, Figure.Money(total), "Your bank accounts hold ${rs(total)}" + (if (unknown > 0) ", leaving out $unknown with no known balance." else "."),
                    "Balances of bank accounts, as last known", items = banks.map(::accountItem)))
            }
            BalanceOf.NetWorth -> {
                val n = c.ledger.netWorth ?: return Outcome.CantAnswer("Net worth is still being worked out. Ask again in a moment.", emptyList())
                val counted = "Net worth: bank balances known, plus investments, less what cards say is owed"
                val leftOut = if (n.unknown > 0) "${n.unknown} account${if (n.unknown == 1) " has" else "s have"} no known balance and ${if (n.unknown == 1) "is" else "are"} left out." else null
                // No account has a known balance: Home gives no figure, since ₹0 would be read as having nothing. Neither does this.
                if (n.balanceUnknown) return Outcome.Answered(Answer(c.q, Figure.Words(NetWorth.UNKNOWN_TITLE), "Your net worth is not known yet: no account has a known balance.", counted, note = leftOut))
                // Every figure here is the one Home and the net worth page draw ([NetWorthShown]): each part is its rows as they read,
                // and the headline is the parts added up. The exact paise are on no screen, and read as a whole figure they can come
                // to a rupee more or less than the screen this answer is set beside. A part the screens give no figure for (funds
                // held and none valued, no bank balance known) has none here either, and is never said as ₹0.
                val shown = n.shown; val tiles = n.tiles().toMap()
                val bank = tiles[NetWorthShown.IN_BANK]; val invested = n.investedFigureMinor; val cards = tiles[NetWorthShown.ON_CARDS]
                val held = shown.heldOnCardsMinor.takeIf { it != 0L }
                val items = listOfNotNull(Item(NetWorthShown.IN_BANK, bank, if (bank == null) "Not known yet" else null),
                    Item(NetWorthShown.INVESTED, invested, if (invested == null) "Not valued yet, so not counted" else "From the ${n.investedFrom}" + n.priceNote()),
                    held?.let { Item(NetWorthShown.HELD_ON_CARDS, it) }, Item(NetWorthShown.ON_CARDS, cards?.let { -it }, if (cards == null) "Not known yet" else null))
                // What a card holds for the owner is in the headline, so it is said, as the net worth page lists it: the parts add up.
                // A part that comes to nothing is not named in the sentence: "plus ₹0 invested" with nothing held and "less ₹0 on
                // cards" with no card or nothing owed name parts that are not there, and leaving them out changes no sum. The lines
                // and tiles under the sentence still give every part, as the net worth page and Home do.
                fun some(minor: Long?) = minor?.takeIf { it != 0L }
                val have = listOfNotNull(some(bank)?.let { "${rs(it)} in bank" }, some(invested)?.let { "${rs(it)} invested" }, held?.let { "${rs(it)} held for you on cards" })
                val owed = some(cards)
                val made = if (have.isEmpty()) owed?.let { "${rs(it)} owed on cards" } else have.joinToString(", plus ") + (owed?.let { ", less ${rs(it)} on cards" } ?: "")
                val total = shown.totalMinor
                Outcome.Answered(Answer(c.q, Figure.Money(total, signed = total < 0), "Your net worth is ${if (total < 0) "−" else ""}${rs(kotlin.math.abs(total))}" + (made?.let { ": $it." } ?: ".") +
                    (if (invested == null) " Your investments are not valued yet, so they are not in it." else ""), counted, items = items, note = leftOut))
            }
            BalanceOf.CardOwed -> owedOn(accounts.filter { it.kind == "card" })
            BalanceOf.Account -> {
                val list = named ?: return Outcome.CantAnswer("Which account? Name it, or its last digits.", Suggest.near(c.q))
                if (list.size == 1) {
                    val a = list[0]
                    Outcome.Answered(Answer(c.q, a.balanceMinor?.let { Figure.Money(it, signed = it < 0) } ?: Figure.Words("Not known yet"),
                        "${Resolver.label(a)}: ${has(a)}" + (a.balanceAsOf?.let { ", as of ${Dates.shortDateTime(it)}" } ?: "") + ".", "Balance of ${Resolver.label(a)}" + (a.balanceSource?.let { ", from the $it" } ?: ""), items = listOf(accountItem(a))))
                } else {
                    val known = list.mapNotNull { it.balanceMinor }
                    Outcome.Answered(Answer(c.q, Figure.Money(known.sum(), signed = known.sum() < 0), "${c.r.accountWords?.replaceFirstChar { it.uppercase() }}: ${rs(known.sum())} together.", "Balances of ${c.r.accountWords}", items = list.map(::accountItem)))
                }
            }
        }
    }

    private fun bills(c: Ctx): Outcome {
        val b = c.ledger.bills ?: return Outcome.CantAnswer("Bills are still loading. Ask again in a moment.", emptyList())
        // An overdue bill is listed at all it has missed, as its line on the Bills page is, so the overdue lines add up to the figure.
        fun item(s: app.passbook.bills.BillState) = Item(s.bill.name,
            when (s.status) { app.passbook.bills.BillStatus.Paid -> s.paid?.paidMinor; app.passbook.bills.BillStatus.Overdue -> s.bill.expectedAmountMinor * s.missed.size; else -> s.bill.expectedAmountMinor },
            when (s.status) { app.passbook.bills.BillStatus.Paid -> "Paid ${s.paidOn?.let { Periods.range(it, it) }} · next ${Periods.range(s.nextDue, s.nextDue)}"; else -> app.passbook.bills.BillWords.row(s, b.today).replaceFirstChar { it.uppercase() } + " · " + Periods.range(s.dueDate, s.dueDate) })
        fun rowsOf(list: List<app.passbook.bills.BillState>): List<TxnRow> { val ids = list.mapNotNull { it.paid?.id }.toSet(); return c.ledger.rows.filter { it.id in ids } }
        // When a bill that is not paid is or was due, in the Bills page's own words ([app.passbook.bills.BillStates.dueWords]): "was due
        // 5 days ago", never "is overdue since 5 days ago". Overdue is said only of a bill the Bills page lists as overdue, which is
        // the state [app.passbook.bills.BillStates.compute] gave it: there are no days of grace, so a bill is overdue from the day
        // after its due date, and it stays so until a payment is read.
        fun standing(s: app.passbook.bills.BillState): String = app.passbook.bills.BillStates.dueWords(s.daysUntilDue).let { due ->
            "${s.bill.name}, ${rs(s.bill.expectedAmountMinor)}, ${if (due.startsWith("was ")) due else "is $due"} (${Periods.range(s.dueDate, s.dueDate)})" +
                (if (s.status == app.passbook.bills.BillStatus.Overdue) " and is overdue" + (if (s.missed.size > 1) ", ${s.missed.size} payments missed." else ".") else ".")
        }
        if (c.q.filters.payees.isNotEmpty()) {
            val words = c.q.filters.payees.joinToString(" ")
            val found = b.active.filter { s -> Resolver.matchPayees(words, listOf(Resolver.Payee(s.bill.payeeKey, s.bill.name, 1))).isNotEmpty() }
            if (found.isEmpty()) return Outcome.CantAnswer("I can't find a bill matching “$words”.", listOf("What's due next?", "Which bills are overdue?"))
            val s = found.first()
            val sentence = if (s.status == app.passbook.bills.BillStatus.Paid) "${s.bill.name} was paid, ${rs(s.paid!!.paidMinor)} on ${Periods.range(s.paidOn!!, s.paidOn)}; the next is due ${Periods.range(s.nextDue, s.nextDue)}." else standing(s)
            return Outcome.Answered(Answer(c.q, Figure.Money(item(s).minor ?: 0), sentence, "Bill: ${s.bill.name}, ${s.cadence.name.lowercase()}", heroLabel = s.bill.name, items = found.map(::item), rows = rowsOf(found)))
        }
        return when (c.q.bills ?: BillsShow.Next) {
            BillsShow.Next -> {
                // "No bills set up" is said only when none is. The bill named is the one the Bills page's "Upcoming" starts with
                // ([app.passbook.bills.BillsUi.next]): a bill paid this cycle and due again sooner than the rest is that line.
                if (b.active.isEmpty()) return Outcome.Answered(Answer(c.q, Figure.Words("No bills yet"), "You have no bills set up yet.", "Bills you have set up"))
                // A card's bill followed from payments to the card is in none of the Bills page's lists or totals: it is under "Card bills".
                if (b.tracked.isEmpty()) return Outcome.Answered(Answer(c.q, Figure.Words("Card bills only"),
                    "The only ${if (b.cardSide.size == 1) "bill set up is a card bill" else "bills set up are card bills"}: ${b.cardSide.joinToString(", ") { it.bill.name }}. The Bills page lists it under Card bills.", "Bills you have set up"))
                val period = if (b.dueSoonPayments > 1) " ${if (b.dueSoonPayments > b.dueSoon.size) "${b.dueSoonPayments} payments" else "${b.dueSoon.size} bills"} come to ${rs(b.dueSoonMinor)} in the next ${BillsUi_HORIZON} days." else ""
                val first = b.next
                if (first == null) {
                    // Every bill set up is overdue. Those are the answer: saying that nothing is set up, or nothing is due, would be false.
                    val one = b.overdue.singleOrNull()
                    val again = one?.takeIf { it in b.overdueAndDue }?.let { " It is due again ${Periods.range(it.comingDue, it.comingDue)}." }.orEmpty()
                    return Outcome.Answered(Answer(c.q, Figure.Money(b.overdueMinor),
                        if (one != null) standing(one) + again else "${b.overdue.size} bills are overdue, ${rs(b.overdueMinor)} in all. No other bill is set up.",
                        "Bills due next, from the bills you have set up", heroLabel = one?.bill?.name, items = b.overdue.map(::item), stated = listOf(Stated(b.overdueMinor, b.overdue.size))))
                }
                val s = first.state
                val due = if (s.status == app.passbook.bills.BillStatus.Paid) "next due ${Periods.range(first.due, first.due)}" else "${app.passbook.bills.BillStates.dueWords(s.daysUntilDue)}, ${Periods.range(first.due, first.due)}"
                Outcome.Answered(Answer(c.q, Figure.Money(first.amountMinor), "Next: ${s.bill.name}, ${rs(first.amountMinor)}, $due.$period",
                    "Bills due next, from the bills you have set up", heroLabel = s.bill.name, items = (b.upcoming + b.paid).sortedBy { it.nextDue }.map(::item),
                    note = if (b.overdue.isNotEmpty()) "${b.overdue.size} overdue as well." else null, stated = listOf(Stated(b.dueSoonMinor, b.dueSoon.size))))
            }
            BillsShow.Paid -> Outcome.Answered(Answer(c.q, Figure.Money(b.paidMinor), if (b.paid.isEmpty()) "No bill has been paid this cycle yet." else "${b.paid.size} bill${if (b.paid.size == 1) "" else "s"} paid this cycle, ${rs(b.paidMinor)} in all.",
                "Bills paid in their current cycle", items = b.paid.map(::item), rows = rowsOf(b.paid), stated = listOf(Stated(b.paidMinor, b.paid.size))))
            BillsShow.Overdue -> Outcome.Answered(Answer(c.q, if (b.overdue.isEmpty()) Figure.Words("Nothing overdue") else Figure.Money(b.overdueMinor),
                if (b.overdue.isEmpty()) "No bill is overdue." else "${b.overdue.size} bill${if (b.overdue.size == 1) " is" else "s are"} overdue, ${rs(b.overdueMinor)} in all.", "Bills past their due date and not paid", items = b.overdue.map(::item), stated = listOf(Stated(b.overdueMinor, b.overdue.size))))
        }
    }

    private const val BillsUi_HORIZON = app.passbook.bills.BillsUi.HORIZON_DAYS

    private fun holdings(c: Ctx): Outcome {
        val lines = c.ledger.holdings ?: return Outcome.CantAnswer("Investments are still loading. Ask again in a moment.", emptyList())
        val n = c.ledger.netWorth
        // The Investments page's headline, which is net worth's "Investments" too: the holdings as their rows read, added up
        // ([app.passbook.ui.Rounded.total]), never the paise added up.
        val value = app.passbook.ui.Rounded.total(lines.mapNotNull { it.valueMinor })
        fun day(d: java.time.LocalDate) = app.passbook.ui.day(d, c.ledger.today)
        val items = lines.sortedByDescending { it.valueMinor ?: -1 }.map { Item(it.name, it.valueMinor, if (it.valueMinor == null) "Not valued" else
            listOfNotNull(it.investedMinor?.let { p -> "${rs(p)} paid" }, it.olderPriceAsOf?.let { d -> "at its price as of ${day(d)}" }).joinToString(" · ").takeIf { s -> s.isNotEmpty() }) }
        // Said with the figure whenever part of it is at an older price, with that price's day, as the Investments page says it
        // ([app.passbook.ui.PortfolioFigures.olderNote]). The days come with the holdings; when none was handed over, the note is
        // the one net worth gives, which can say how many are at an older price and not of which day.
        val older = lines.filter { it.valueMinor != null && it.olderPriceAsOf != null }
        val notValued = lines.count { it.valueMinor == null }
        val dated = if (older.isEmpty()) null else listOfNotNull(
            older.minOf { it.olderPriceAsOf!! }.let { d -> if (older.size == 1) "includes 1 holding at its price as of ${day(d)}" else "includes ${older.size} holdings at older prices, the oldest as of ${day(d)}" },
            if (notValued > 0) "$notValued holding${if (notValued == 1) "" else "s"} not valued" else null).joinToString("; ")
        if (lines.isEmpty()) return Outcome.Answered(Answer(c.q, Figure.Words("No holdings"), "No investments are recorded yet.", "Investments"))
        return when (c.q.holdings ?: HoldingsShow.Value) {
            HoldingsShow.Value, HoldingsShow.ByFund -> Outcome.Answered(Answer(c.q, Figure.Money(value), "Your investments are worth ${rs(value)} across ${lines.size} holding${if (lines.size == 1) "" else "s"}" +
                (items.firstOrNull()?.let { ", the largest ${it.label} at ${it.minor?.let(::rs) ?: "not valued"}." } ?: "."),
                "Investments, valued as the Investments page values them" + (n?.let { " (from the ${it.investedFrom})" } ?: ""), items = items, note = (dated ?: n?.priceNote()?.removePrefix(" · "))?.takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() },
                stated = listOf(Stated(value, lines.size)) + lines.mapNotNull { it.investedMinor?.let { p -> Stated(p) } }))
            HoldingsShow.Gain -> {
                val both = lines.filter { it.valueMinor != null && it.investedMinor != null }
                if (both.isEmpty()) return Outcome.Answered(Answer(c.q, Figure.Words("Not known"), "What was paid for these holdings is not in your records, so the gain is not known.", "Gain on investments", items = items))
                val paid = both.sumOf { it.investedMinor!! }; val worth = both.sumOf { it.valueMinor!! }; val gain = worth - paid
                Outcome.Answered(Answer(c.q, Figure.Money(gain, signed = true), "You paid ${rs(paid)} for holdings now worth ${rs(worth)}: ${if (gain >= 0) "up" else "down"} ${rs(kotlin.math.abs(gain))}.",
                    "Gain on the ${both.size} holding${if (both.size == 1) "" else "s"} whose cost is known", items = both.map { Item(it.name, it.valueMinor!! - it.investedMinor!!, "${rs(it.investedMinor)} paid, worth ${rs(it.valueMinor)}") },
                    note = if (both.size < lines.size) "${lines.size - both.size} holding${if (lines.size - both.size == 1) "" else "s"} left out: cost or value not known." else null,
                    stated = listOf(Stated(paid, both.size), Stated(worth)) + both.flatMap { listOf(Stated(it.investedMinor!!), Stated(it.valueMinor!!)) }))
            }
        }
    }

    private fun review(c: Ctx): Outcome {
        val rows = c.inSpan(c.filtered()).filter { it.needsAttention }.sortedByDescending { it.postedAt }
        val noun = if (rows.size == 1) "transaction needs" else "transactions need"
        return Outcome.Answered(Answer(c.q, Figure.Count(rows.size, if (rows.size == 1) "needs a look" else "need a look"),
            if (rows.isEmpty()) "Nothing is waiting for a category or a payee." else "${rows.size} $noun a category or a payee.",
            c.restate("Transactions waiting for a category or a payee"), rows = rows))
    }

    private fun coverage(c: Ctx): Outcome {
        val list = c.ledger.coverage ?: return Outcome.CantAnswer("Statements are still loading. Ask again in a moment.", emptyList())
        val gaps = list.filter { a -> a.result.segments.any { it.kind == app.passbook.ui.Coverage.Kind.Off } || a.result.caption.contains("Missing:") || a.result.caption.startsWith("No statement") }
        val items = list.map { Item(Resolver.label(it.account), null, it.result.caption) }
        val figure = if (gaps.isEmpty()) Figure.Words("All add up") else Figure.Count(gaps.size, if (gaps.size == 1) "account with a gap" else "accounts with gaps")
        val sentence = if (gaps.isEmpty()) "Every account's statements add up, with nothing missing." else "${gaps.size} of ${list.size} accounts ${if (gaps.size == 1) "has" else "have"} a statement missing or not adding up: " + gaps.joinToString("; ") { "${Resolver.label(it.account)}: ${it.result.caption}" }
        return Outcome.Answered(Answer(c.q, figure, sentence, "Which days your bank statements vouch for, by account", items = items))
    }

    private fun whenPaid(c: Ctx): Outcome {
        val which = c.q.which ?: Which.Last
        val pool = when (c.q.measure) { Measure.Spending, Measure.MoneyOut -> c.chosen.filter { it.amountMinor < 0 }; else -> c.chosen }
        val t = (if (which == Which.Last) pool.maxByOrNull { it.postedAt } else pool.minByOrNull { it.postedAt })
            ?: return Outcome.Answered(Answer(c.q, Figure.Words("Never"), "No payment${Restate.subject(c.q, c.r)} in your records.", c.restate("${which.key.replaceFirstChar { it.uppercase() }} payment")))
        val who = t.payee ?: c.r.payeeNames.firstOrNull() ?: "them"
        val sentence = "Your ${which.key} ${if (t.amountMinor < 0) "payment to" else "payment from"} $who was ${rs(kotlin.math.abs(t.amountMinor))} on ${Dates.longDate(t.postedAt)}."
        return Outcome.Answered(Answer(c.q, Figure.Words(Dates.longDate(t.postedAt)), sentence, c.restate("${which.key.replaceFirstChar { it.uppercase() }} payment"), heroLabel = who, rows = listOf(t)))
    }

    private fun recurring(c: Ctx): Outcome {
        val out = (c.q.flow ?: Flow.Out) == Flow.Out
        fun line(s: Recurring.Series, next: LocalDate) = Item(s.name, s.typicalMinor, "${if (s.rhythmKnown) Recurring.rhythm(s.everyDays) else "taken by standing instruction"} · ${s.count} so far · next ${Periods.range(next, next)}${if (s.late) " · late" else ""}",
            ask = AskQuery(Intent.List, filters = Filters(payees = listOf(s.key), payeeExact = true), period = Period.Named(NamedPeriod.All)))
        if (out) {
            // The Regular money page's own list ([app.passbook.bills.RegularPayments.goingOut]): the bills the owner tracks and the
            // rhythms found in past payments, each once, a tracked bill at the amount and rhythm it was set up with. Counted from
            // the found rhythms alone, a bill typed in or read only twice was missing here, and one tracked at another amount
            // than was found was costed at the wrong one.
            val list = app.passbook.bills.RegularPayments.goingOut(c.ledger.rows, c.ledger.bills?.active.orEmpty(), c.ledger.today, c.ledger.zone)
            val year = app.passbook.bills.RegularPayments.yearlyTotal(list)
            val items = list.map { r ->
                val bill = r.bill ?: return@map r.series!!.let { line(it, app.passbook.bills.RegularPayments.nextDue(it, c.ledger.zone)) }
                val keys = bill.payeePaid.mapNotNull { app.passbook.gmail.PayeeKey.of(it.payeeRaw ?: it.payee) }.distinct()
                Item(r.name, r.usualMinor, app.passbook.bills.RegularPayments.trackedWords(bill, c.ledger.today),
                    ask = if (keys.isEmpty()) null else AskQuery(Intent.List, filters = Filters(payees = keys, payeeExact = true), period = Period.Named(NamedPeriod.All)))
            }
            val n = "${list.size} regular payment${if (list.size == 1) "" else "s"}"
            val costed = list.count { it.yearlyMinor != null }
            return Outcome.Answered(Answer(c.q, when { list.isEmpty() -> Figure.Words("None found"); costed == 0 -> Figure.Count(list.size, if (list.size == 1) "regular payment" else "regular payments"); else -> Figure.Money(year) },
                when {
                    list.isEmpty() -> "No regular payments found yet."
                    costed == 0 -> "$n, ${if (list.size == 1) "at no" else "none at a"} rhythm that gives a yearly figure."
                    costed < list.size -> "$n, about ${rs(year)} a year at their usual amounts, leaving out ${list.size - costed} whose rhythm gives no yearly figure."
                    else -> "$n, about ${rs(year)} a year at their usual amounts."
                },
                "The bills you track and the payees paid at a steady gap and amount, each once, as the Regular money page lists them", items = items,
                stated = (if (costed == 0) emptyList() else listOf(Stated(year, costed))) + list.map { Stated(it.usualMinor, it.paid.size.takeIf { k -> k > 0 }) }))
        }
        val series = Recurring.find(c.ledger.rows, outgoing = false, today = c.ledger.today, zone = c.ledger.zone, amountSlack = 0.25)
        val items = series.map { line(it, it.nextDue) }
        return Outcome.Answered(Answer(c.q, Figure.Count(series.size, if (series.size == 1) "regular income" else "regular incomes"),
            if (series.isEmpty()) "No regular income found yet." else "${series.size} regular income${if (series.size == 1) "" else "s"}: " + series.joinToString(", ") { "${it.name} ${rs(it.typicalMinor)} ${Recurring.rhythm(it.everyDays)}" } + ".",
            "Money coming in from the same payer at a steady gap and amount", items = items, stated = series.map { Stated(it.typicalMinor, it.count) }))
    }
}

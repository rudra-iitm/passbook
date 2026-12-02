package app.passbook.ui

import app.passbook.statements.StatementDoc
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Which days of an account's history a bank statement vouches for, and which only alerts speak for. Pure, so it is tested; the
 * Sources page draws it as a timeline and says it in words.
 *
 * Every day from the first to the last is given the strongest thing said about it: a statement that does not add up, then one
 * that adds up, then one that gives no totals to check, then nothing. Consecutive or overlapping statements make one stretch, and
 * a statement that starts on the day the one before it ends (a one-day touch) continues it.
 */
object Coverage {
    enum class Kind { Uncovered, Unchecked, AddsUp, Off }

    /** One statement's period. [balanced] as on [StatementDoc]: null when the statement gives no totals to check. */
    data class Stmt(val from: LocalDate, val to: LocalDate, val balanced: Boolean?)

    data class Segment(val from: LocalDate, val to: LocalDate, val kind: Kind) {
        val days: Long get() = ChronoUnit.DAYS.between(from, to) + 1
    }

    /** [from]..[to] is the whole stretch drawn; [segments] fill it exactly, oldest first. Empty when there is nothing to draw. */
    data class Result(val from: LocalDate?, val to: LocalDate?, val segments: List<Segment>, val caption: String) {
        val days: Long get() = if (from == null || to == null) 0 else ChronoUnit.DAYS.between(from, to) + 1
    }

    /** The read statements' periods; one without both ends is left out, since it cannot be placed. */
    fun stmts(docs: List<StatementDoc>): List<Stmt> = docs.mapNotNull { d ->
        val f = d.periodFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        val t = d.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        Stmt(minOf(f, t), maxOf(f, t), d.balanced)
    }

    /**
     * The stretch drawn runs from the earlier of [firstDay] and the first statement to the later of [lastDay] and the last one, so
     * the ledger's whole span is shown and no statement is cut short.
     */
    fun of(statements: List<Stmt>, firstDay: LocalDate?, lastDay: LocalDate?): Result {
        val start = listOfNotNull(firstDay, statements.minOfOrNull { it.from }).minOrNull()
        val end = listOfNotNull(lastDay, statements.maxOfOrNull { it.to }).maxOrNull()
        if (start == null || end == null || end < start) return Result(null, null, emptyList(), "No statement read yet.")
        val n = ChronoUnit.DAYS.between(start, end).toInt() + 1
        val day = Array(n) { Kind.Uncovered }
        for (s in statements) {
            val a = ChronoUnit.DAYS.between(start, s.from).toInt().coerceAtLeast(0)
            val b = ChronoUnit.DAYS.between(start, s.to).toInt().coerceAtMost(n - 1)
            val k = when (s.balanced) { true -> Kind.AddsUp; false -> Kind.Off; null -> Kind.Unchecked }
            for (i in a..b) if (k > day[i]) day[i] = k
        }
        val segments = buildList {
            var i = 0
            while (i < n) {
                var j = i
                while (j + 1 < n && day[j + 1] == day[i]) j++
                add(Segment(start.plusDays(i.toLong()), start.plusDays(j.toLong()), day[i]))
                i = j + 1
            }
        }
        return Result(start, end, segments, caption(segments))
    }

    private fun caption(segments: List<Segment>): String {
        val lastCovered = segments.lastOrNull { it.kind != Kind.Uncovered }
            ?: return "No statement read yet. Alerts only, ${range(segments.first().from, segments.last().to)}."
        // Covered stretches regardless of how they came out: what a statement speaks for at all.
        val stretches = mutableListOf<Pair<LocalDate, LocalDate>>()
        for (s in segments) if (s.kind != Kind.Uncovered) {
            val prev = stretches.lastOrNull()
            if (prev != null && prev.second.plusDays(1) == s.from) stretches[stretches.size - 1] = prev.first to s.to else stretches += s.from to s.to
        }
        // A gap is a stretch no statement speaks for that a later statement shows should have one. After the last statement the
        // next one is usually not due yet, so that stretch is said as "alerts only since", not as missing.
        val gaps = segments.filter { it.kind == Kind.Uncovered && it.to < lastCovered.from }
        val trailing = segments.lastOrNull()?.takeIf { it.kind == Kind.Uncovered && it.from > lastCovered.to }
        val off = segments.filter { it.kind == Kind.Off }
        return buildString {
            append("Statements cover ").append(list(stretches.map { range(it.first, it.second) })).append('.')
            if (gaps.isNotEmpty()) append(" Missing: ").append(list(gaps.map { range(it.from, it.to) })).append('.')
            if (off.isNotEmpty()) append(" Does not add up: ").append(list(off.map { range(it.from, it.to) })).append('.')
            if (trailing != null) append(" Alerts only since ").append(day(trailing.from, trailing.from.year != lastCovered.to.year)).append('.')
        }
    }

    /**
     * How far an account's statements that add up reach: [to] is the end of the newest stretch that adds up, however much before it
     * no statement speaks for; [gaps] counts those stretches before it, as the Sources page lists them under "Missing". After [to]
     * the next statement is usually not due yet, so that stretch is not a gap.
     */
    data class Reach(val to: LocalDate, val gaps: Int)

    /** Null when no statement of the account adds up. */
    fun reach(r: Result): Reach? {
        val to = r.segments.lastOrNull { it.kind == Kind.AddsUp }?.to ?: return null
        return Reach(to, r.segments.count { it.kind == Kind.Uncovered && it.to < to })
    }

    /**
     * Each bank account's and card's coverage, as the Sources page draws it, Home's proof line counts it and Ask answers about it:
     * every account on one span, the ledger's, widened to any statement past it, so the months line up from card to card. Null until
     * the accounts, transactions and statements have all been read.
     */
    fun perAccount(accounts: List<app.passbook.data.Account>?, txns: List<app.passbook.data.TxnRow>?, docs: List<StatementDoc>?): Map<app.passbook.data.Account, Result>? {
        if (accounts == null || txns == null || docs == null) return null
        fun day(ms: Long): LocalDate = java.time.Instant.ofEpochMilli(ms).atZone(app.passbook.data.MoneyTime.zone).toLocalDate()
        val counted = accounts.filter { it.kind == "bank" || it.kind == "card" }
        val per = counted.associateWith { stmts(Proof.docsFor(it, docs).filter { d -> d.accountKind != app.passbook.statements.Statements.HOLDINGS }) }
        val all = per.values.flatten()
        val from = listOfNotNull(txns.minOfOrNull { it.postedAt }?.let(::day), all.minOfOrNull { it.from }).minOrNull()
        val to = listOfNotNull(txns.maxOfOrNull { it.postedAt }?.let(::day), all.maxOfOrNull { it.to }).maxOrNull()
        return counted.associateWith { of(per.getValue(it), from, to) }
    }

    /** Up to three named; past that, the first two and how many more. */
    internal fun list(items: List<String>): String = if (items.size <= 3) items.joinToString(", ") else items.take(2).joinToString(", ") + " and ${items.size - 2} more"

    private val dm = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dmy = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private fun day(d: LocalDate, year: Boolean) = d.format(if (year) dmy else dm)

    /** "4 May", "2 – 16 May", "18 Mar – 16 Apr", or with years when the stretch crosses one: "18 Dec 2025 – 16 Jan 2026". */
    internal fun range(from: LocalDate, to: LocalDate): String = when {
        from == to -> day(from, false)
        from.year != to.year -> "${day(from, true)} – ${day(to, true)}"
        from.month == to.month -> "${from.dayOfMonth} – ${day(to, false)}"
        else -> "${day(from, false)} – ${day(to, false)}"
    }
}

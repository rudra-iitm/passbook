package app.passbook.ask

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * The plain words for what a query counted, shown under every answer: "Spending in Transport, 1–30 Nov 2026, all accounts".
 * Written from the query and what it was matched to on the phone, so the owner can see exactly which question was answered.
 */
object Restate {
    fun time(t: LocalTime): String {
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        return (if (t.minute == 0) "$h" else "$h:%02d".format(t.minute)) + if (t.hour < 12) " am" else " pm"
    }

    fun window(w: TimeWindow): String = "${time(w.from)} to ${time(w.to)}"

    private fun days(d: Set<DayOfWeek>): String = when (d) {
        setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "weekends"
        DayOfWeek.entries.take(5).toSet() -> "weekdays"
        else -> DayOfWeek.entries.filter { it in d }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) + "s" }
    }

    private fun amounts(f: Filters): String? = when {
        f.minMinor != null && f.maxMinor != null -> if (f.minMinor == f.maxMinor) "of ${Executor.rs(f.minMinor)}" else "${Executor.rs(f.minMinor)} to ${Executor.rs(f.maxMinor)}"
        f.minMinor != null -> "${Executor.rs(f.minMinor)} or more"
        f.maxMinor != null -> "up to ${Executor.rs(f.maxMinor)}"
        else -> null
    }

    /** The qualifiers other than who and what: how paid, how much, when in the day, which days, statements, words. */
    private fun qualifiers(q: AskQuery): List<String> {
        val f = q.filters
        return listOfNotNull(
            if (f.modes.isNotEmpty()) "by " + f.modes.joinToString(" or ") { if (it == "CARD") "card" else it } else null,
            f.direction?.let { if (it == Direction.Out && q.measure == null) "money out" else if (it == Direction.In && q.measure == null) "money in" else null },
            amounts(f),
            if (f.times.isNotEmpty()) "paid " + f.times.joinToString(" or ") { window(it) } else null,
            if (f.weekdays.isNotEmpty()) "on " + days(f.weekdays) else null,
            f.inStatement?.let { if (it) "in a bank statement" else "not yet in a bank statement" },
            f.text?.let { "matching “$it”" },
        )
    }

    /** Whose money: one person under several spellings is said once, with how many spellings were counted. */
    fun person(r: Resolver.Resolved): String = r.person?.let { if (r.spellings > 1) "$it (${r.spellings} spellings)" else it } ?: r.payeeNames.joinToString(" or ")

    /**
     * Who the money went to or came from, always said, so an answer about everyone can never pass for an answer about one person:
     * "to Asha Verma Rao (3 spellings)", "to and from …" for money both ways, "across all payees" when no payee, tag or routine narrows it.
     */
    private fun who(q: AskQuery, r: Resolver.Resolved): List<String> = listOfNotNull(
        if (q.filters.categories.isNotEmpty()) "in " + q.filters.categories.joinToString(" or ") else null,
        if (r.payeeNames.isNotEmpty()) (if (q.measure == Measure.Exchange && q.filters.direction == null) "to and from " else if (q.measure == Measure.Income || q.filters.direction == Direction.In) "from " else "to ") + person(r)
        else if (q.intent in QueryJson.rowIntents && q.intent != Intent.Review && !(q.intent == Intent.Top && q.by == GroupBy.Payee) && r.tagNames.isEmpty() && r.routineName == null) "across all payees" else null,
        if (r.tagNames.isNotEmpty()) "tagged " + r.tagNames.joinToString(" or ") else null,
        r.routineName?.let { "by your routine $it" },
    )

    /** The words that go after a figure in a sentence: " in Transport to Metro Card, by UPI". Empty for everything. */
    fun subject(q: AskQuery, r: Resolver.Resolved): String {
        // In a sentence an amount range needs its noun: "You spent ₹1,600 on payments of ₹150 to ₹300", not "₹1,600 ₹150 to ₹300".
        val size = amounts(q.filters)
        val parts = who(q, r) + qualifiers(q).map { if (it == size) "on payments " + if (it.startsWith("of ")) it else "of $it" else it } + listOfNotNull(r.accountWords?.let { "on $it" })
        return if (parts.isEmpty()) "" else " " + parts.joinToString(", ")
    }

    fun of(q: AskQuery, r: Resolver.Resolved, prefix: String, span: Periods.Span?, scope: Boolean = true): String {
        val head = (listOf(prefix + (who(q, r).takeIf { it.isNotEmpty() }?.joinToString(" ", " ") ?: ""))) + qualifiers(q)
        val tail = listOfNotNull(span?.label, if (scope) r.accountWords ?: "all accounts" else null)
        return (head + tail).joinToString(", ")
    }
}

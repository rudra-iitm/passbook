package app.passbook.ask

import app.passbook.data.Routines
import app.passbook.data.Routines.Routine
import app.passbook.data.Seed
import java.time.DayOfWeek

/**
 * "Save as a routine", offered quietly under an answer whose question already reads like one: money out at times of day and within an
 * amount range ("rides around 11 and 7:30, ₹100–150"). The routine editor opens filled in from the question; nothing is saved or
 * filed until the owner applies it there. Not offered for a question that already names a routine, a payee or a tag (a routine is
 * for payments that share a pattern but not a payee), or for money in.
 */
object SaveAsRoutine {
    /** Where a routine files payments when the question named no single spending category: as one made from a payment does. */
    private const val TRANSPORT = 4L

    fun from(q: AskQuery): Routine? {
        val f = q.filters
        if (q.intent !in QueryJson.rowIntents || f.times.isEmpty() || f.minMinor == null || f.maxMinor == null || f.maxMinor < f.minMinor) return null
        if (q.measure !in setOf(null, Measure.Spending) || f.direction == Direction.In) return null
        if (f.routine != null || f.payees.isNotEmpty() || f.tags.isNotEmpty()) return null
        // A routine cannot leave anything out, so a question that does is not one.
        if (!q.exclude.empty) return null
        // One of the owner's own spending categories or subcategories named in the question is a routine's category too.
        val category = f.categories.singleOrNull()?.let { name -> Seed.categories.firstOrNull { it.name == name && it.kind == "expense" && it.id != Seed.PEOPLE }?.id
            ?: app.passbook.data.Categories.current.let { b -> b.own.firstOrNull { it.name.equals(name, ignoreCase = true) && b.kindOf(it.id) == "expense" }?.id } } ?: TRANSPORT
        return Routine(
            id = 0, name = "", categoryId = category, minMinor = f.minMinor, maxMinor = f.maxMinor,
            windows = f.times.map { Routines.Window(it.from.hour * 60 + it.from.minute, it.to.hour * 60 + it.to.minute) }.distinct(),
            days = f.weekdays.ifEmpty { DayOfWeek.entries.toSet() }, outgoing = true, mode = f.modes.singleOrNull(), account = null, peopleOnly = true,
        )
    }
}

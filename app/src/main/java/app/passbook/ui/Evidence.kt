package app.passbook.ui

import app.passbook.ui.motion.Assurance
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * What a payment's records prove, and why, worked out from the records its page already lists and the statement's own check.
 *
 * Nothing here decides anything: the ledger build has already matched the alert to the statement row (amount, then the same
 * reference or the nearest day within three). This only says, in words, which of those facts hold for this payment, so the owner
 * can see why two records were taken to be one payment and how much that rests on. The grade is a fixed reading of the signals,
 * never a percentage: a percentage would claim a precision nobody has measured.
 *
 * "Confirmed" is said only when the statement the row came from adds up (decision F5): a row in a statement that does not add up,
 * or that prints no totals to check, is "in the statement" and no more.
 */
object Evidence {
    enum class Grade(val words: String) { Strong("Strong match"), Good("Good match"), Possible("Possible match") }

    data class Signal(val words: String, val holds: Boolean)

    data class Finding(
        val assurance: Assurance,
        val headline: String,
        val signals: List<Signal> = emptyList(),
        val grade: Grade? = null,
        /** How the match was made, said once: the owner should never have to wonder whether a model decided it. */
        val how: String? = null,
    )

    /** What the statement says about this payment's row. [label] is the statement's own name, as its record writes it ("Oct 2026 statement"). */
    data class StatementFacts(
        val label: String, val balanced: Boolean?, val last4: String?,
        val rowDay: LocalDate?, val rowAmountMinor: Long?, val rowReference: String?,
    )

    const val HOW = "Matched on this phone from the amount, the day and any reference both carry. No AI takes part in matching."

    fun of(
        inStatement: Boolean, excluded: Boolean, amountMinor: Long, alertDay: LocalDate, masked: String,
        /** The alert email's text as it was read; null when no alert announced this payment (a row taken from a statement). */
        alertText: String?, statement: StatementFacts?,
    ): Finding {
        if (excluded) return Finding(Assurance.LeftOut, "Left out of the totals")
        if (!inStatement) return Finding(Assurance.Unchecked, "From an alert email; no statement yet")
        val label = statement?.label ?: "statement"
        val checked = statement?.balanced
        val check = when (checked) {
            true -> Signal("The statement adds up: its opening balance plus every row is its closing balance", true)
            false -> Signal("The statement does not add up yet, so its rows are unchecked", false)
            null -> Signal("The statement prints no totals to check its rows against", false)
        }
        val assurance = if (checked == true) Assurance.Confirmed else Assurance.Partial
        val standing = when (checked) { true -> "Confirmed by the $label"; false -> "In the $label, which does not add up yet"; null -> "In the $label, which has no totals to check" }

        // A row only the statement knows of: nothing to match, only the statement's own check to rest on.
        if (alertText == null || statement == null) return Finding(assurance, if (alertText == null) standing.replaceFirst("Confirmed by", "Taken from") else standing, listOf(check))

        val signals = ArrayList<Signal>()
        statement.rowAmountMinor?.let { signals += Signal(if (it == amountMinor) "Same amount on both: ${Money.plain(abs(amountMinor), true)}" else "The amounts differ", it == amountMinor) }
        val apart = statement.rowDay?.let { abs(ChronoUnit.DAYS.between(it, alertDay)).toInt() }
        apart?.let { signals += Signal(when (it) { 0 -> "Same day on the alert and the statement"; 1 -> "A day apart: banks often post a payment the next day"; else -> "$it days apart on the alert and the statement" }, it == 0) }
        val ref = statement.rowReference?.trim()?.takeIf { it.length >= 4 }
        val refOnBoth = ref != null && alertText.contains(ref, ignoreCase = true)
        if (ref != null) signals += Signal(if (refOnBoth) "Reference ··${ref.takeLast(4)} on both" else "The statement's reference is not in the alert", refOnBoth)
        val last4 = statement.last4?.filter(Char::isDigit)?.takeLast(4)?.takeIf { it.length == 4 }
        val ours = masked.filter(Char::isDigit).takeLast(4).takeIf { it.length == 4 }
        if (last4 != null && ours != null) signals += Signal(if (last4 == ours) "Same account ··$ours" else "The statement is for ··$last4", last4 == ours)
        signals += check
        val grade = when {
            refOnBoth || apart == 0 -> Grade.Strong
            apart != null && apart <= 1 -> Grade.Good
            else -> Grade.Possible
        }
        return Finding(assurance, standing, signals, grade, HOW)
    }

    /** The statement's name from its record's locator ("Oct 2026 statement · row 41" → "Oct 2026 statement"). */
    fun labelOf(locator: String?): String? = locator?.substringBefore(" · row")?.trim()?.takeIf { it.isNotEmpty() }

    /** The row number from the same locator, counted from 1. */
    fun rowOf(locator: String?): Int? = locator?.substringAfter(" · row ", "")?.trim()?.toIntOrNull()
}

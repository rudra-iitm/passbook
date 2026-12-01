package app.passbook.ui

import kotlin.math.roundToInt

/**
 * What the row of coins at the top of Sources shows, worked out from the sync's reported state. Plain Kotlin, so every rule is tested;
 * the drawing is in SourcesArc.kt.
 *
 * The row is the run's progress bar: twelve coins, three for each of the four parts of a run ([SourcesHero.stages]). A coin turns
 * bright for each twelfth of the work actually done. A part whose amount is not known lights nothing it has not earned: the next coin
 * pulses instead, so "working, amount unknown" never looks like "40% done". Within one run the row never goes backwards.
 */
object SyncCoins {
    const val COINS = 12
    val PER_STAGE = COINS / SourcesHero.stages.size

    /** What each part of a run is doing, for "Stopped while ..." and for the spoken description. */
    private val doing = listOf("fetching emails", "reading emails", "reading statements", "updating the ledger")

    /**
     * [lit] coins from the left are bright. [pulse] is the coin that breathes while the amount of work is not known. [failed] is the
     * coin where a run stopped, drawn amber and still. [partial] is how far the next coin is toward lighting, 0 until it starts.
     */
    data class Coins(val lit: Int, val pulse: Int? = null, val failed: Int? = null, val partial: Float = 0f)

    /** A run in progress at [stage] (0..3), [fraction] of the way through it when that is counted. Never below [floor] coins lit. */
    fun running(stage: Int, fraction: Float?, floor: Int = 0): Coins {
        val s = stage.coerceIn(0, SourcesHero.stages.size - 1)
        val exact = (s + (fraction?.coerceIn(0f, 1f) ?: 0f)) * PER_STAGE
        val earned = (exact + 1e-4f).toInt()
        val lit = maxOf(floor, earned).coerceIn(0, COINS)
        return Coins(
            lit,
            pulse = if (fraction == null && lit < COINS) lit else null,
            partial = if (fraction != null && lit == earned && lit < COINS) (exact - earned).coerceIn(0f, 1f) else 0f,
        )
    }

    /** Every coin bright: the run finished, or there is nothing to do. */
    val full = Coins(COINS)

    /**
     * A run that stopped at [stage] with [litSoFar] coins bright. Those stay bright; the coin it was working on when it stopped is the
     * failed one, and it always lies inside the stopped part's three coins. Every coin after it is dark.
     */
    fun stopped(stage: Int, litSoFar: Int): Coins {
        val s = stage.coerceIn(0, SourcesHero.stages.size - 1)
        val at = litSoFar.coerceIn(s * PER_STAGE, s * PER_STAGE + PER_STAGE - 1)
        return Coins(lit = minOf(litSoFar, at).coerceAtLeast(0), failed = at)
    }

    /**
     * Why the run stopped, when it did, in the order SourcesHero weighs them: an approval Google wants, a Gmail failure, then the
     * last run's own failure. Null when nothing stopped.
     */
    fun stopReason(needsApproval: Boolean, gmailFailure: String?, outcomeFailure: String?): String? = when {
        needsApproval -> "Google asks you to approve access again"
        gmailFailure != null -> gmailFailure.trimEnd('.')
        outcomeFailure != null -> outcomeFailure.trimEnd('.').ifBlank { "The last sync failed" }
        else -> null
    }

    /**
     * The part a run stopped in: the last one this page saw it reach, or, when the page did not see the run, fetching, which is where
     * every failure but "stopped unexpectedly" happens (talking to Google).
     */
    fun stopStage(lastSeen: Int?): Int = (lastSeen ?: 0).coerceIn(0, SourcesHero.stages.size - 1)

    /** "Stopped while reading emails · The sync stopped unexpectedly". */
    fun stoppedCaption(stage: Int, reason: String?): String =
        "Stopped while " + doing[stage.coerceIn(0, doing.size - 1)] + (reason?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")

    // ---- Banks on the coins ----

    /**
     * Which bank goes on which coin, left to right. Banks already on the row keep their coins; banks newly found are added after
     * them, largest sender first, until every coin has one. [found] is each sender's name and how many emails came from it.
     */
    fun banks(previous: List<String>, found: List<Pair<String, Int>>): List<String> {
        val kept = previous.distinct().take(COINS)
        val new = found.filter { (name, _) -> name.isNotBlank() && name !in kept }
            .sortedByDescending { it.second }.map { it.first }.distinct()
        return (kept + new).take(COINS)
    }

    /**
     * The bank in a sample account's name ("Kaveri Bank Savings" is Kaveri Bank), used only on sample data, which stores no email.
     */
    fun bankOfAccount(name: String): String {
        val words = name.trim().split(Regex("\\s+"))
        return if (words.size > 1 && words.last().lowercase() in setOf("savings", "salary", "current", "card", "account")) words.dropLast(1).joinToString(" ") else name.trim()
    }

    /** "Kaveri Bank", "Kaveri Bank and Sahyadri Bank", "Kaveri Bank, Sahyadri Bank and 1 more". */
    fun names(banks: List<String>): String? = when (banks.size) {
        0 -> null
        1 -> banks[0]
        2 -> "${banks[0]} and ${banks[1]}"
        else -> "${banks[0]}, ${banks[1]} and ${banks.size - 2} more"
    }

    enum class Mode { Off, Idle, Running, Stopped }

    /**
     * The whole row said in words, for TalkBack, which reads it as one element.
     * [done] and [total] are the counted items of the current part when known.
     */
    fun spoken(mode: Mode, stage: Int?, banks: List<String>, done: Int?, total: Int?, upToDate: Boolean = false): String {
        val who = names(banks)
        val count = if (done != null && total != null && total > 0) when (stage) {
            0 -> " $done of $total new emails fetched."
            1 -> " $done of $total emails read."
            2 -> " $done of $total statements done."
            else -> ""
        } else ""
        return when (mode) {
            Mode.Off -> "Gmail is not connected."
            Mode.Stopped -> stoppedCaption(stage ?: 0, null) + "."
            Mode.Idle -> (if (upToDate) "Up to date." else "Not syncing.") + (who?.let { " Mail from $it." } ?: "")
            Mode.Running -> when (stage) {
                0 -> "Fetching mail" + (who?.let { " from $it" } ?: "") + "."
                1 -> "Reading mail" + (who?.let { " from $it" } ?: "") + "."
                2 -> "Reading statements" + (who?.let { " from $it" } ?: "") + "."
                else -> "Updating the ledger."
            } + count
        }
    }

    // ---- The count when a run finishes ----

    /**
     * Where a tile's figure counts up from when a run ends: what it showed before the run, or, when the page did not see it before
     * (opened mid-run, so the figure already had the new value), the new value less what the run itself reports adding.
     */
    fun countFrom(shownBefore: Int?, now: Int, addedByRun: Int): Int = when {
        shownBefore != null && shownBefore != now -> shownBefore
        addedByRun > 0 -> (now - addedByRun).coerceAtLeast(0)
        else -> now
    }

    /** Eases out: quick at first, settling onto the new figure. */
    fun ease(t: Float): Float { val u = 1f - t.coerceIn(0f, 1f); return 1f - u * u * u }

    /** The figure shown [t] (0..1) of the way through counting from [from] to [to]. With animations off it is the new figure at once. */
    fun countAt(from: Int, to: Int, t: Float, still: Boolean): Int = when {
        still || t >= 1f -> to
        t <= 0f -> from
        else -> from + ((to - from) * ease(t)).roundToInt()
    }
}

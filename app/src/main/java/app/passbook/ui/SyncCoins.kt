package app.passbook.ui

import kotlin.math.roundToInt

/** The compact coin's badge. */
enum class ArcBadge { None, Tick, Attention }

/**
 * What the row of coins at the top of Sources shows, worked out from the sync's reported state. Plain Kotlin, so every rule is tested;
 * the drawing is in ProgressArc.kt.
 *
 * The row is the run's progress bar: twelve coins, three for each of the four parts of a run ([SourcesHero.stages]). A coin turns
 * bright for each twelfth of the work actually done. A part whose amount is not known lights nothing it has not earned: the next coin
 * breathes instead, so "working, amount unknown" never looks like "40% done". Within one run the row never goes backwards.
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
     * One piece of work that is not a sync (a download, a backup): [fraction] of it done over the whole row, or null when its size
     * is not known, which lights nothing new and pulses the next coin. Never below [floor] coins lit.
     */
    fun ofFraction(fraction: Float?, floor: Int = 0): Coins {
        val f = floor.coerceIn(0, COINS)
        if (fraction == null) return Coins(f, pulse = if (f < COINS) f else null)
        val exact = fraction.coerceIn(0f, 1f) * COINS
        val earned = (exact + 1e-4f).toInt()
        val lit = maxOf(f, earned).coerceIn(0, COINS)
        return Coins(lit, partial = if (lit == earned && lit < COINS) (exact - earned).coerceIn(0f, 1f) else 0f)
    }

    /** Work that stopped with [litSoFar] coins bright: those stay, and the next one (the one it was on) is the amber coin. */
    fun failedAt(litSoFar: Int): Coins {
        val at = litSoFar.coerceIn(0, COINS - 1)
        return Coins(lit = at, failed = at)
    }

    /**
     * A sync counts as going from the moment it is asked for: the worker's step, Google being asked for access, a request not yet
     * handed to the system, or one the system holds. The same rule for every place that shows the sync.
     */
    fun engaged(step: app.passbook.sync.SyncStep, gmail: GmailStatus, requested: Int, queued: app.passbook.sync.ActiveSync?): Boolean =
        step != app.passbook.sync.SyncStep.Idle || gmail is GmailStatus.Connecting || requested > 0 || queued?.fetch == true || queued?.running == true

    /** Going wins; then a stop; then not connected; otherwise idle. */
    fun mode(busy: Boolean, stopped: Boolean, connected: Boolean): Mode = when {
        busy -> Mode.Running; stopped -> Mode.Stopped; !connected -> Mode.Off; else -> Mode.Idle
    }

    /**
     * The row for a sync: going at [stage] (with [fraction] when counted, never below [floor]); stopped at [stoppedAt] keeping
     * [litSoFar]; idle dark, or all lit while a finished run's end plays ([finishing]).
     */
    fun of(mode: Mode, stage: Int?, fraction: Float?, floor: Int, stoppedAt: Int, litSoFar: Int, finishing: Boolean): Coins = when (mode) {
        Mode.Running -> running(stage ?: 0, fraction, floor)
        Mode.Stopped -> stopped(stoppedAt, litSoFar)
        Mode.Off -> Coins(0)
        Mode.Idle -> if (finishing) full else Coins(0)
    }

    /** The middle coin's mark: Gmail, then the statements (Gemini while one is parsed), then the ledger's book. */
    fun mark(stage: Int?, parsing: Boolean): app.passbook.ui.workflow.Mark = when (stage) {
        2 -> if (parsing) app.passbook.ui.workflow.Mark.Gemini else app.passbook.ui.workflow.Mark.Files
        3 -> app.passbook.ui.workflow.Mark.Book
        else -> app.passbook.ui.workflow.Mark.Gmail
    }

    /** The compact coin's badge: a tick when up to date, the amber ring when something needs the owner; nothing otherwise. */
    fun badge(mode: Mode, hero: SourcesHero.State): ArcBadge = when {
        mode != Mode.Idle -> ArcBadge.None
        hero.title == SourcesHero.UP_TO_DATE -> ArcBadge.Tick
        hero.tone == SourcesHero.Tone.Attention -> ArcBadge.Attention
        else -> ArcBadge.None
    }

    /** "2 of 4 · Reading": which part of the run is going, by the names the Sources progress line uses. */
    fun stageLine(stage: Int): String {
        val s = stage.coerceIn(0, SourcesHero.stages.size - 1)
        return "${s + 1} of ${SourcesHero.stages.size} · ${SourcesHero.stages[s]}"
    }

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
     * Where a tile's figure counts up from when a run ends: what it showed while the run went. When it showed nothing (the figure was
     * not known yet, a dash), the new figure less what the run itself reports adding. It never starts below a figure that was shown,
     * so the count never jumps back before it climbs.
     */
    fun countFrom(shownBefore: Int?, now: Int, addedByRun: Int): Int =
        shownBefore ?: (now - addedByRun.coerceAtLeast(0)).coerceAtLeast(0)

    /** Eases out: quick at first, settling onto the new figure. */
    fun ease(t: Float): Float { val u = 1f - t.coerceIn(0f, 1f); return 1f - u * u * u }

    /** The figure shown [t] (0..1) of the way through counting from [from] to [to]. With animations off it is the new figure at once. */
    fun countAt(from: Int, to: Int, t: Float, still: Boolean): Int = when {
        still || t >= 1f -> to
        t <= 0f -> from
        else -> from + ((to - from) * ease(t)).roundToInt()
    }

    // ---- What the row shows, catching up with the truth ----

    /** How far along the row [coins] are, 0..1: the lit coins and the share of the next. A stop counts only what was lit. */
    fun fractionOf(coins: Coins): Float =
        if (coins.failed != null) coins.lit.toFloat() / COINS else ((coins.lit + coins.partial) / COINS).coerceIn(0f, 1f)

    /** How long the finished, fully lit row is held before it settles to the compact mark. */
    const val HOLD_MS = 700L

    /**
     * The row's shown fraction [dtMs] after it was [shown], moving toward the real [target]. A short sync can be over in a second; the
     * row does not jump there but fills toward it, most of any gap in about half a second and a whole row in well under a second, so
     * the coins light one after another and the track runs. It is only the picture catching up: the sync and every word and button
     * follow the real state at once. It never goes back within a run; a target whole coins below what is shown is a new run, and is
     * shown at once. [still] (animations off) shows the target at once.
     */
    fun shownStep(shown: Float, target: Float, dtMs: Float, still: Boolean = false): Float {
        val t = target.coerceIn(0f, 1f)
        if (still) return t
        if (t <= shown) return if ((t * COINS + 1e-4f).toInt() < (shown * COINS + 1e-4f).toInt()) t else shown
        val gap = t - shown
        val move = maxOf(gap * dtMs / 160f, dtMs / 1_000f)
        return minOf(t, shown + move)
    }

    /** Coins lit in a row shown at [shown]. */
    fun litAt(shown: Float): Int = (shown * COINS + 1e-3f).toInt().coerceIn(0, COINS)
}

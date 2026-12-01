package app.passbook.ui

import app.passbook.ai.Pipeline
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncPhase
import app.passbook.sync.SyncStep
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The answer at the top of Sources to "is what Passbook knows complete and current?": a short state, one line under it, and the
 * one thing to do about it. Worked out here from the sync's reported state, plain Kotlin, so every state is tested.
 */
object SourcesHero {
    enum class Action(val label: String) {
        Connect("Connect Gmail"), SyncNow("Sync now"), Approve("Approve Gmail access"), Retry("Try again"), Password("Enter statement password"),
    }
    enum class Tone { Calm, Busy, Attention }

    /** The four parts of a run, in order, as the progress line under the state names them. */
    val stages = listOf("Fetching", "Reading", "Statements", "Updating the ledger")

    /**
     * [stage] is the index in [stages] while a run is going, null otherwise; [fraction] is how far through that stage, when the
     * work is counted (null: going, amount not known).
     */
    data class State(val title: String, val caption: String, val action: Action?, val tone: Tone, val stage: Int? = null, val fraction: Float? = null)

    const val UP_TO_DATE = "Up to date"; const val SYNCING = "Syncing"; const val NOT_CONNECTED = "Not connected"; const val NEEDS_YOU = "Needs you"
    const val NOT_CURRENT = "Not current"; const val CONNECTED = "Connected"

    /** How often the background check runs (see SyncWork's periodic request). */
    const val EVERY_MS = 30 * 60_000L

    /**
     * Something going on wins; then whatever needs the owner, worst first; then how recent the last check is.
     * [busy] covers a tap that the system has not picked up yet. [locked] is the count of statements waiting for a password.
     */
    fun of(
        connected: Boolean, busy: Boolean, step: SyncStep, gmail: GmailStatus, reader: Pipeline.Status, phase: SyncPhase?,
        needsApproval: Boolean, outcome: SyncOutcome?, locked: Int, lastSync: Long?, now: Long, zone: ZoneId = app.passbook.data.MoneyTime.zone,
    ): State {
        if (busy || step != SyncStep.Idle || gmail is GmailStatus.Connecting) return working(step, gmail, reader, phase)
        if (needsApproval) return State(NEEDS_YOU, "Google asks you to approve read-only access again", Action.Approve, Tone.Attention)
        if (gmail is GmailStatus.Failed) return State(NEEDS_YOU, gmail.what.trimEnd('.'), if (connected) Action.Retry else Action.Connect, Tone.Attention)
        if (outcome != null && !outcome.ok) return State(NEEDS_YOU, "The last sync failed" + (outcome.failure?.takeIf { it.isNotBlank() }?.let { ": ${it.trimEnd('.')}" } ?: ""), Action.Retry, Tone.Attention)
        if (!connected) return State(NOT_CONNECTED, "Connect Gmail to read your bank alerts and statements", Action.Connect, Tone.Calm)
        if (locked > 0) return State(NEEDS_YOU, if (locked == 1) "1 statement needs its password" else "$locked statements need their password", Action.Password, Tone.Attention)
        if (lastSync == null) return State(CONNECTED, "Not checked yet", Action.SyncNow, Tone.Calm)
        val age = now - lastSync
        return when {
            age > 24 * 3_600_000L -> State(NEEDS_YOU, "Not checked since ${checked(lastSync, now, zone)}", Action.SyncNow, Tone.Attention)
            age > 2 * 3_600_000L -> State(NOT_CURRENT, "Checked ${checked(lastSync, now, zone)} · next due now", Action.SyncNow, Tone.Calm)
            else -> State(UP_TO_DATE, "Checked ${checked(lastSync, now, zone)} · " + next(lastSync, now), Action.SyncNow, Tone.Calm)
        }
    }

    private fun working(step: SyncStep, gmail: GmailStatus, reader: Pipeline.Status, phase: SyncPhase?): State {
        fun s(stage: Int, caption: String, fraction: Float? = null) = State(SYNCING, caption, null, Tone.Busy, stage, fraction?.coerceIn(0f, 1f))
        return when {
            gmail is GmailStatus.Connecting -> s(0, "Asking Google for read-only access")
            step == SyncStep.Fetching -> if (gmail is GmailStatus.Syncing && gmail.total > 0) s(0, "Fetched ${gmail.done} of ${gmail.total} new emails", gmail.done.toFloat() / gmail.total) else s(0, "Checking Gmail for new email")
            step == SyncStep.Reading && phase != null -> when (phase.kind) {
                SyncPhase.Kind.Finding -> if (phase.total > 0) s(2, "Downloaded ${phase.done} of ${phase.total} statements", phase.done.toFloat() / phase.total) else s(2, "Looking for statement PDFs")
                SyncPhase.Kind.Preparing -> if (phase.total > 0) s(2, "Opened ${phase.done} of ${phase.total} statements", phase.done.toFloat() / phase.total) else s(2, "Opening statements on this phone")
                SyncPhase.Kind.Parsing -> s(2, "Reading ${phase.name ?: "a statement"}", phase.fraction)
            }
            step == SyncStep.Reading -> when {
                reader is Pipeline.Status.Working && reader.total > 0 -> {
                    val at = minOf(reader.done + 1, reader.total)
                    // A pause while the cloud reader is busy says so; the readers themselves need no mention here.
                    val pause = reader.using.takeIf { it !in setOf("Gemini cloud", "on-device Gemini", "rules", "starting") }
                    s(1, "Reading $at of ${reader.total} emails" + (pause?.let { " · $it" } ?: ""), reader.done.toFloat() / reader.total)
                }
                reader is Pipeline.Status.Working && reader.using != "starting" -> s(1, reader.using)
                else -> s(1, "Looking for emails that still need reading")
            }
            step == SyncStep.Updating -> s(3, "Matching statements to alerts and rebuilding the ledger")
            else -> s(0, "Starting")
        }
    }

    private val time = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val dayTime = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)

    /** "10:52 pm", "yesterday, 10:52 pm" or "12 Nov, 10:52 pm". */
    internal fun checked(at: Long, now: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(at).atZone(zone)
        val days = ChronoUnit.DAYS.between(t.toLocalDate(), Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
        val text = when (days) { 0L -> t.format(time); 1L -> "yesterday, " + t.format(time); else -> t.format(dayTime) }
        return text.replace("AM", "am").replace("PM", "pm")
    }

    /** "next in 28 min", rounded up; "next due now" once the half hour has passed. */
    internal fun next(lastSync: Long, now: Long): String {
        val left = lastSync + EVERY_MS - now
        return if (left <= 0) "next due now" else "next in ${(left + 59_999) / 60_000} min"
    }

    /**
     * What the Sources page says about where email goes, matching the "What leaves this phone" sheet and the reader settings:
     * with no Gemini key nothing leaves; with one, alert text does, and statement text too when that is switched on.
     */
    fun privacy(hasKey: Boolean, sendStatements: Boolean): String =
        if (!hasKey) "Read-only. Read on this phone; nothing is sent to a server."
        else "Read-only. The text of your bank alert emails is sent to Google's Gemini service to be read, on every sync, including those that run in the background." +
            if (sendStatements) " So is the whole text of each statement." else ""
}

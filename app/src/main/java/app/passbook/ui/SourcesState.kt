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
        /** On sample data, in place of Connect: connecting from there leaves sample data, so the button says that. */
        Leave("Leave sample data"),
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
     * [sample]: sample data is open. It has no mail behind it and none is fetched into it, so with nothing connected the page says
     * that and offers the way out, rather than "Not connected" and a Connect button beside a full ledger. Whatever the owner's own
     * Gmail last reported (approval wanted, a failed sync) is not sample data's to show either. A debug build's pretend run on sample
     * data is always either going or connected ([PretendSources]), so every one of its states is still shown as it is.
     */
    fun of(
        connected: Boolean, busy: Boolean, step: SyncStep, gmail: GmailStatus, reader: Pipeline.Status, phase: SyncPhase?,
        needsApproval: Boolean, outcome: SyncOutcome?, locked: Int, lastSync: Long?, now: Long, zone: ZoneId = app.passbook.data.MoneyTime.zone,
        sample: Boolean = false,
    ): State {
        if (busy || step != SyncStep.Idle || gmail is GmailStatus.Connecting) return working(step, gmail, reader, phase)
        if (sample && !connected) return State(SampleWords.TITLE, SampleWords.CAPTION, Action.Leave, Tone.Calm)
        if (needsApproval) return State(NEEDS_YOU, "Google asks you to approve access again", Action.Approve, Tone.Attention)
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
            step == SyncStep.Updating -> s(3, "Matching statements to alerts")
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

/**
 * "Start from" on Sources, in words that match what the sync does. With no day chosen the sync reads a moving window, and that
 * window is what the row says and what the sheet offers as its first choice, already picked, until a day is chosen. It used to
 * say "the last four months" while the sheet offered 1, 3, 6 or 12 with 3 picked, so Save changed it without a word.
 */
object StartFrom {
    /**
     * The sync's own numbers when no day is given: how far back [app.passbook.gmail.Gmail.sync] looks for alerts and how many
     * emails at most, and how far back statements are looked for. StartFromTest reads them out of those files, so the words here
     * cannot drift from them unnoticed.
     */
    const val ALERT_DAYS = 120
    const val ALERT_MAX = 400
    const val STATEMENT_DAYS = 400
    /** Holdings statements have a shorter window of their own. */
    const val HOLDINGS_DAYS = 200
    const val NOT_CHOSEN = "Not chosen"

    /** What is read while no day is chosen, as the sheet's first row says it. */
    fun unchosen(): String = "Bank alerts from the last $ALERT_DAYS days, up to $ALERT_MAX emails. Bank statements from the last $STATEMENT_DAYS days and holdings statements from the last $HOLDINGS_DAYS."

    /** The row's value: the day [chosen], as formatted for the page. With none: what is in use, or, before Gmail is first connected ([connecting]), that it is asked then. */
    fun value(chosen: String?, connecting: Boolean = false): String =
        chosen ?: if (connecting) "Asked when you connect Gmail" else "$NOT_CHOSEN: bank alerts from the last $ALERT_DAYS days"

    /** Whether the sheet lists "Not chosen" first. Not when connecting for the first time, where a day is asked for; and not once a day is chosen, since the sync keeps no way back to none. */
    fun offersUnchosen(current: java.time.LocalDate?, connecting: Boolean): Boolean = current == null && !connecting

    /** What the sheet opens with picked: the day in use, or none; when connecting for the first time, the last three months. */
    fun first(current: java.time.LocalDate?, connecting: Boolean, today: java.time.LocalDate): java.time.LocalDate? =
        current ?: if (connecting) startChoices(today)[1].second else null
}

/**
 * What the pages about mail say while sample data is open. Sample data is made up: no mail is behind it, none is fetched into it
 * ([app.passbook.sync.SyncWork] stops before fetching), and the owner's own backup, key and start day are not the sample's. Plain
 * Kotlin, so the words are tested.
 */
object SampleWords {
    const val TITLE = "Sample data"
    const val CAPTION = "These accounts and payments are made up, so there is no mail behind them. To connect your own Gmail, leave sample data first."
    /** Under "Emails read" on the tile. */
    const val NO_MAIL = "none in sample data"
    const val SENDERS = "Sample data has no mail behind it, so no senders are listed. With your own Gmail connected, each bank and Groww appears here with how much of its mail was read."
    const val PRIVACY = "No mail is fetched or read while sample data is open."
    /** In place of the reader's key and its switches. */
    const val READER = "The Gemini key and what is sent to Gemini are settings of your own ledger. They are not changed while sample data is open. Leave sample data from the banner on Home to change them."
    /** Under the Sources settings card, in place of the rows it leaves out. */
    const val OWN_SETTINGS = "Start from and Gmail accounts are settings of your own ledger, so they are not shown while sample data is open."

    /** The Gmail row on Settings. */
    fun gmail(connected: Boolean, sample: Boolean): String = when { sample -> TITLE; connected -> "Connected"; else -> "Not connected" }
    /** The Backup row on Settings. [last]: the day of the owner's last backup, which is of their own ledger and never of the sample. */
    fun backup(last: String?, sample: Boolean): String = if (sample) "Not for sample data" else last ?: "Never"
}

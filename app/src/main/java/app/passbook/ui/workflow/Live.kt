package app.passbook.ui.workflow

import app.passbook.ai.Pipeline
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncPhase
import app.passbook.sync.SyncStep
import app.passbook.sync.headline
import app.passbook.ui.GmailStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val monthYear = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
private fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

private fun docName(d: StatementDoc): String {
    val who = if (d.accountKind == Statements.HOLDINGS) "Groww holdings" else (d.institution ?: "Statement") + if (d.accountKind == "card") " card" else ""
    val on = d.periodTo?.let { runCatching { LocalDate.parse(it).format(monthYear) }.getOrNull() }
    return if (on == null) who else "$who · $on"
}

/**
 * Turns what the sync really reports into a workflow status. Pure: no timers, no sample values.
 * Returns null when there is nothing to show (Gmail was never connected).
 *
 * Which event drives which stage:
 *  - Connecting to Gmail: the app is asking Google for a token.
 *  - Gmail connected: a token was granted and no sync has run yet.
 *  - Syncing Gmail: the fetch step; determinate once Gmail has said how many new emails there are.
 *  - Reading emails: the reading step; determinate over the emails that need reading.
 *  - Finding attachments / Preparing files / Parsing with Gemini: the statement phases reported by the sync.
 *  - Organizing results: the ledger rebuild.
 *  - Everything is ready: the last run's own outcome.
 * Drive stages have no event behind them: the app has no Drive connection or upload yet.
 */
fun liveWorkflowStatus(
    gmail: GmailStatus, reader: Pipeline.Status, step: SyncStep, phase: SyncPhase?, starting: Boolean,
    outcome: SyncOutcome?, connected: Boolean, needsApproval: Boolean, docs: List<StatementDoc>,
): WorkflowStatus? {
    val read = docs.filter { it.status == StatementDoc.READ && it.rows > 0 }
    val labels = SceneLabels(
        documents = docs.take(3).map { d -> if (d.accountKind == Statements.HOLDINGS) "Holdings" else if (d.accountKind == "card") "Card" else "Statement" }.let { it + List(3 - it.size) { "Statement" } },
        results = read.take(3).map(::docName),
        resultsTitle = if (read.isEmpty()) "Emails read" else "Statements read",
    )
    return when {
        phase?.kind == SyncPhase.Kind.Finding -> WorkflowStatus(
            WorkflowStage.FindingAttachments, progress = if (phase.total > 0) phase.done.toFloat() / phase.total else null,
            detail = "Looking through bank and Groww mail for statement PDFs.",
            progressLabel = if (phase.total > 0) "Downloaded ${phase.done} of ${plural(phase.total, "statement")}" else "Finding attachments", labels = labels)
        phase?.kind == SyncPhase.Kind.Preparing -> WorkflowStatus(
            WorkflowStage.PreparingFiles, progress = if (phase.total > 0) phase.done.toFloat() / phase.total else null,
            detail = "Opening statement PDFs on this phone.",
            progressLabel = if (phase.total > 0) "Opened ${phase.done} of ${plural(phase.total, "statement")}" else "Preparing files", labels = labels)
        phase?.kind == SyncPhase.Kind.Parsing -> WorkflowStatus(
            WorkflowStage.ParsingWithGemini, progress = phase.fraction,
            detail = "Extracting the rows from ${phase.name ?: "your statement"} and checking them against its text.",
            progressLabel = (reader as? Pipeline.Status.Working)?.using?.takeIf { it != "starting" } ?: "Parsing with Gemini",
            labels = labels.copy(paperLines = listOf(phase.name.orEmpty(), "", ""), slips = listOf("Account" to phase.name.orEmpty(), "Period" to "", "Rows" to "")))
        step == SyncStep.Fetching && gmail is GmailStatus.Connecting -> WorkflowStatus(WorkflowStage.ConnectingGmail, labels = labels)
        step == SyncStep.Fetching -> {
            val s = gmail as? GmailStatus.Syncing
            if (s != null && s.total > 0) WorkflowStatus(WorkflowStage.SyncingGmail, progress = s.done.toFloat() / s.total, progressLabel = "Fetched ${s.done} of ${plural(s.total, "new email")}", labels = labels)
            else WorkflowStatus(WorkflowStage.SyncingGmail, progressLabel = "Checking Gmail for new email", labels = labels)
        }
        step == SyncStep.Reading -> {
            val r = reader as? Pipeline.Status.Working
            if (r != null && r.total > 0) WorkflowStatus(
                WorkflowStage.ReadingEmails, progress = r.done.toFloat() / r.total, detail = "Reading message ${minOf(r.done + 1, r.total)} of ${r.total}.",
                progressLabel = when (r.using) { "Gemini cloud", "on-device Gemini" -> "With ${r.using}"; "rules" -> "With the exact rules"; else -> r.using }, labels = labels)
            else WorkflowStatus(WorkflowStage.ReadingEmails, detail = "Looking for emails that still need reading.", progressLabel = "Checking stored emails", labels = labels)
        }
        step == SyncStep.Updating -> WorkflowStatus(WorkflowStage.OrganizingResults, detail = "Matching statements to alerts and rebuilding the ledger.", progressLabel = "Updating the ledger", labels = labels)
        gmail is GmailStatus.Connecting -> WorkflowStatus(WorkflowStage.ConnectingGmail, labels = labels)
        starting -> WorkflowStatus(WorkflowStage.SyncingGmail, progressLabel = "Starting", labels = labels)
        needsApproval -> WorkflowStatus(WorkflowStage.ConnectingGmail, OpState.Failed, headline = "Gmail needs your approval again", detail = "Google has asked for access to be approved once more. Until then no new email is read.", labels = labels.copy(paused = "Paused"))
        gmail is GmailStatus.Failed -> WorkflowStatus(WorkflowStage.SyncingGmail, OpState.Failed, headline = gmail.what, detail = gmail.detail, labels = labels)
        outcome != null && !outcome.ok -> WorkflowStatus(WorkflowStage.SyncingGmail, OpState.Failed, headline = outcome.failure.orEmpty(), detail = outcome.failureDetail.orEmpty(), labels = labels)
        !connected -> null
        outcome == null -> WorkflowStatus(WorkflowStage.GmailConnected, OpState.Done, labels = labels)
        outcome.txnsTotal == 0 && read.isEmpty() -> WorkflowStatus(WorkflowStage.SyncingGmail, OpState.Empty, headline = "Nothing to read yet", detail = "Gmail was checked, and no bank or Groww email was found.", labels = labels)
        else -> WorkflowStatus(
            WorkflowStage.Complete, OpState.Done,
            // A reader falling back or a statement that could not be parsed is a partial failure: the run finished, and the note says what did not.
            headline = if (outcome.note == null) WorkflowStage.Complete.title else "Finished, with something to check",
            detail = outcome.note ?: (outcome.headline() + "."),
            labels = labels,
            totals = listOf(
                (if (outcome.fetched) "New emails" else "Emails read") to (if (outcome.fetched) outcome.emailsNew else outcome.emailsRead).toString(),
                "Statements" to "${read.size} of ${docs.count { it.filename.isNotEmpty() }}",
                "Transactions" to outcome.txnsTotal.toString(),
            ))
    }
}

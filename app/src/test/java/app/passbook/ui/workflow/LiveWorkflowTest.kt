package app.passbook.ui.workflow

import app.passbook.ai.Pipeline
import app.passbook.statements.StatementDoc
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncPhase
import app.passbook.sync.SyncStep
import app.passbook.ui.GmailStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWorkflowTest {
    private fun doc(status: String, rows: Int = 0) = StatementDoc("m:0", "m", "statements@axis.bank.in", "Statement", "s.pdf", 0L, null, status, institution = "Axis Bank", accountKind = "bank", periodTo = "2026-10-31", rows = rows)
    private fun at(
        gmail: GmailStatus = GmailStatus.Idle, reader: Pipeline.Status = Pipeline.Status.Idle, step: SyncStep = SyncStep.Idle, phase: SyncPhase? = null,
        starting: Boolean = false, outcome: SyncOutcome? = null, connected: Boolean = true, needsApproval: Boolean = false, docs: List<StatementDoc> = emptyList(),
    ) = liveWorkflowStatus(gmail, reader, step, phase, starting, outcome, connected, needsApproval, docs)

    @Test fun nothingBeforeGmailIsConnected() = assertNull(at(connected = false))

    @Test fun connectingAndConnected() {
        assertEquals(WorkflowStage.ConnectingGmail, at(gmail = GmailStatus.Connecting, connected = false)!!.stage)
        val ready = at()!!
        assertEquals(WorkflowStage.GmailConnected, ready.stage); assertEquals(OpState.Done, ready.state)
    }

    @Test fun fetchingIsDeterminateOnlyOnceTheTotalIsKnown() {
        val unknown = at(step = SyncStep.Fetching)!!
        assertEquals(WorkflowStage.FetchingMail, unknown.stage); assertNull(unknown.progress); assertEquals("Checking Gmail for new email", unknown.progressLabel)
        val known = at(step = SyncStep.Fetching, gmail = GmailStatus.Syncing(10, 40))!!
        assertEquals(0.25f, known.progress!!, 0.0001f)
    }

    @Test fun readingReportsRealCounts() {
        val s = at(step = SyncStep.Reading, reader = Pipeline.Status.Working(7, 12, "Gemini cloud"))!!
        assertEquals(WorkflowStage.ReadingEmails, s.stage); assertEquals("Reading message 8 of 12.", s.detail); assertEquals(7f / 12f, s.progress!!, 0.0001f)
    }

    @Test fun statementPhasesWinOverTheStepTheyRunInside() {
        assertEquals(WorkflowStage.FindingStatements, at(step = SyncStep.Fetching, phase = SyncPhase(SyncPhase.Kind.Finding))!!.stage)
        val preparing = at(step = SyncStep.Reading, phase = SyncPhase(SyncPhase.Kind.Preparing, 1, 4))!!
        assertEquals(WorkflowStage.OpeningStatements, preparing.stage); assertEquals(0.25f, preparing.progress!!, 0.0001f)
        val parsing = at(step = SyncStep.Reading, phase = SyncPhase(SyncPhase.Kind.Parsing, fraction = 0.5f, name = "Axis Bank"))!!
        assertEquals(WorkflowStage.ReadingStatements, parsing.stage); assertEquals(0.5f, parsing.progress!!, 0.0001f)
    }

    @Test fun rebuildingTheLedgerIsOrganizing() = assertEquals(WorkflowStage.UpdatingLedger, at(step = SyncStep.Updating)!!.stage)

    @Test fun completionOnlyFromTheRunsOwnOutcomeWithRealTotals() {
        val s = at(outcome = SyncOutcome(1L, fetched = true, emailsNew = 3, txnsAdded = 2, txnsTotal = 306), docs = listOf(doc(StatementDoc.READ, 125), doc(StatementDoc.LOCKED)))!!
        assertEquals(WorkflowStage.Complete, s.stage); assertEquals(OpState.Done, s.state)
        assertEquals(listOf("New emails" to "3", "Statements" to "1 of 2", "Transactions" to "306"), s.totals)
    }

    @Test fun failuresEmptyRunsAndPartialFailures() {
        val failed = at(outcome = SyncOutcome(1L, true, failure = "Gmail could not be read (500).", failureDetail = "Try again."))!!
        assertEquals(OpState.Failed, failed.state); assertEquals("Gmail could not be read (500).", failed.headline)
        assertEquals(OpState.Failed, at(needsApproval = true)!!.state)
        assertEquals(OpState.Empty, at(outcome = SyncOutcome(1L, true))!!.state)
        val partial = at(outcome = SyncOutcome(1L, true, txnsTotal = 10, note = "Gemini cloud stayed unavailable."))!!
        assertEquals(WorkflowStage.Complete, partial.stage); assertTrue(partial.headline.contains("check")); assertEquals("Gemini cloud stayed unavailable.", partial.detail)
    }

    /** The stages are the real sync's and no others: each is reported by some state the sync can be in. Regression: three Drive stages no run could reach. */
    @Test fun everyStageIsOneTheRealSyncReports() {
        val reachable = listOf(at(gmail = GmailStatus.Connecting), at(), at(step = SyncStep.Fetching), at(step = SyncStep.Reading), at(step = SyncStep.Updating),
            at(phase = SyncPhase(SyncPhase.Kind.Finding)), at(phase = SyncPhase(SyncPhase.Kind.Preparing)), at(phase = SyncPhase(SyncPhase.Kind.Parsing)),
            at(outcome = SyncOutcome(1L, true, txnsTotal = 1))).map { it!!.stage }.toSet()
        assertEquals(emptySet<WorkflowStage>(), WorkflowStage.entries.toSet() - reachable)
    }

    /** A sync uploads nothing to Drive and reads no invoices, so no stage may say it does. */
    @Test fun noStageSpeaksOfAnotherProduct() {
        val words = WorkflowStage.entries.flatMap { listOf(it.title, it.detail) } + WorkflowGroup.entries.map { it.title }
        assertEquals(emptyList<String>(), words.filter { w -> listOf("drive", "upload", "invoice", "vendor", "document").any { w.contains(it, ignoreCase = true) } })
    }
}

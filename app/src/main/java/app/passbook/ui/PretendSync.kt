package app.passbook.ui

import app.passbook.ai.Pipeline
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncPhase
import app.passbook.sync.SyncState
import app.passbook.sync.SyncStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A developer's tool for looking at the Sources page in every state, on sample data only. MainActivity sets it from the debug
 * `--es pretend` launch extra, which is read only when the build is debuggable AND sample data was asked for (`--ez demo true`);
 * in a build that is not debuggable nothing here is ever set, so the page and the sync behave exactly as without it.
 *
 * Everything it does is in memory: it writes the values the real sync reports into [SyncState] and goes when the app is closed.
 * Nothing is fetched, read or stored.
 */
object PretendSources {
    /** Sample data stores no email, so the page would always say "Not connected"; this lets it be seen connected. */
    @Volatile var connected = false
    /** Stands in for the app's sync on the Sources page ("Sync now" and pull to sync): plays a pretend run instead. */
    @Volatile var sync: (() -> Unit)? = null
    /**
     * Transactions the pretend run "adds": held back from the Transactions figure until the run finishes, so its end has something
     * to count up to. Sample data's ledger itself never changes.
     */
    @Volatile var txnsHeldBack = 0

    private var job: Job? = null

    /** Shows a page that is up to date: checked just now, the last run fine. */
    fun upToDate() {
        connected = true
        SyncState.lastSyncAt.value = System.currentTimeMillis()
        SyncState.outcome.value = SyncOutcome(System.currentTimeMillis(), fetched = true, emailsFound = 0, txnsTotal = 125)
        txnsHeldBack = 5
    }

    /**
     * Walks through a whole run in about twelve seconds, as the real sync reports it: connecting, fetching 12 emails, reading them,
     * finding, opening and reading 3 statements, updating the ledger, then finished and up to date. With [failWhileReading], it stops
     * part way through reading emails instead, as a sync that stopped unexpectedly reports it.
     */
    fun run(scope: CoroutineScope, failWhileReading: Boolean = false) {
        if (job?.isActive == true) return
        connected = true
        job = scope.launch {
            val s = SyncState
            s.step.value = SyncStep.Fetching; s.gmail.value = GmailStatus.Connecting
            delay(900)
            for (i in 0..12) { s.gmail.value = GmailStatus.Syncing(i, 12); delay(190) }
            s.gmail.value = GmailStatus.Idle
            s.step.value = SyncStep.Reading; s.reader.value = Pipeline.Status.Working(0, 0, "starting")
            delay(600)
            for (i in 0..12) {
                s.reader.value = Pipeline.Status.Working(i, 12, "rules"); delay(230)
                if (failWhileReading && i == 5) {
                    delay(500)
                    s.outcome.value = SyncOutcome(System.currentTimeMillis(), fetched = true, emailsFound = 12, emailsNew = 12, emailsRead = 5,
                        failure = "The sync stopped unexpectedly.", failureDetail = "Nothing was lost; the stored emails are unchanged.")
                    s.step.value = SyncStep.Idle; s.reader.value = Pipeline.Status.Idle
                    return@launch
                }
            }
            s.phase.value = SyncPhase(SyncPhase.Kind.Finding); delay(800)
            for (i in 0..3) { s.phase.value = SyncPhase(SyncPhase.Kind.Preparing, i, 3); delay(300) }
            for (f in 0..10) { s.phase.value = SyncPhase(SyncPhase.Kind.Parsing, fraction = f / 10f, name = "Sample statement"); delay(140) }
            s.phase.value = null; s.reader.value = Pipeline.Status.Finished(12, null)
            s.step.value = SyncStep.Updating
            delay(1300)
            val now = System.currentTimeMillis()
            s.outcome.value = SyncOutcome(now, fetched = true, emailsFound = 12, emailsNew = 12, emailsRead = 12, txnsAdded = 5, txnsTotal = 125)
            s.lastSyncAt.value = now
            txnsHeldBack = 0
            s.step.value = SyncStep.Idle; s.reader.value = Pipeline.Status.Idle
        }
    }
}

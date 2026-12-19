package app.passbook.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.passbook.PassbookApp
import app.passbook.ai.Pipeline
import app.passbook.ai.Secrets
import app.passbook.data.PassbookDao
import app.passbook.gmail.Gmail
import app.passbook.gmail.Ingest
import app.passbook.statements.Statements
import app.passbook.ui.GmailStatus
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import app.passbook.ErrorLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.tasks.await
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Which part of a sync run is going on. Anything but [Idle] means a worker holds the sync lock right now. */
enum class SyncStep { Idle, Fetching, Reading, Updating }

/** A manual sync request the system still holds: waiting to start, or running. */
data class ActiveSync(val fetch: Boolean, val again: Boolean, val running: Boolean = false)

/**
 * How the last sync run ended. Kept on disk, so it is still shown after the app restarts.
 * [txnsAdded] is the ledger's transaction count after the run minus the count before it (negative when re-reading removed some).
 */
data class SyncOutcome(
    val at: Long,
    val fetched: Boolean,            // false when the run only read stored emails
    val emailsFound: Int = 0,        // matching emails Gmail listed
    val emailsNew: Int = 0,          // of those, not stored before
    val emailsRead: Int = 0,         // emails a reader went through in this run
    val txnsAdded: Int = 0,
    val txnsTotal: Int = 0,          // 0 when the ledger has not been built from email yet
    val failure: String? = null,
    val failureDetail: String? = null,
    val note: String? = null,        // why a fallback reader was used, if one was
) {
    val ok: Boolean get() = failure == null
}

private fun plural(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** One line for the Sources screen: "Found 3 new emails · 2 transactions added". */
fun SyncOutcome.headline(): String {
    failure?.let { return it }
    val gotSomething = if (fetched) emailsNew > 0 else emailsRead > 0
    val first = when {
        fetched && emailsNew > 0 -> "Found ${plural(emailsNew, "new email")}"
        fetched -> "No new email"
        emailsRead > 0 -> "Read ${plural(emailsRead, "email")}"
        else -> "Nothing new to read"
    }
    return when {
        txnsAdded > 0 -> "$first · ${plural(txnsAdded, "transaction")} added"
        txnsAdded < 0 -> "$first · ${plural(-txnsAdded, "transaction")} removed"
        gotSomething -> "$first · no new transactions"
        else -> first
    }
}

/** What to hand to the system for a new request; null means leave the queue as it is. */
data class EnqueuePlan(val fetch: Boolean, val again: Boolean)

/**
 * Decides what a new manual request does to the one the system already holds ([active], unfinished only).
 *  - "Read all again" and saving a key always replace: they must start over with the new settings.
 *  - A plain "Sync now" is dropped while another fetch is waiting or running, so repeated taps start one sync.
 *    It replaces a run that only reads stored emails, because a fetch run does that reading too; a replaced
 *    "read again" request keeps its intent.
 *  - A plain catch-up (no fetch) is dropped while anything else is held.
 */
fun planEnqueue(fetch: Boolean, again: Boolean, active: List<ActiveSync>): EnqueuePlan? = when {
    again -> EnqueuePlan(fetch, true)
    active.isEmpty() -> EnqueuePlan(fetch, false)
    !fetch -> null
    active.any { it.fetch } -> null
    else -> EnqueuePlan(true, active.any { it.again })
}

/** Statement work inside a run, with real counts where there are any. [fraction] is set when the work is measured in parts rather than items. */
data class SyncPhase(val kind: Kind, val done: Int = 0, val total: Int = 0, val fraction: Float? = null, val name: String? = null) {
    enum class Kind { Finding, Preparing, Parsing }
}

/** What the sync is doing, for the Sources screen. Lives for the life of the process; the last result is also kept on disk. */
object SyncState {
    val gmail = MutableStateFlow<GmailStatus>(GmailStatus.Idle)
    val reader = MutableStateFlow<Pipeline.Status>(Pipeline.Status.Idle)
    val lastSyncAt = MutableStateFlow<Long?>(null)
    val needsApproval = MutableStateFlow(false)

    /** Set only by the worker that holds [lock]; back to Idle when it ends for any reason. */
    val step = MutableStateFlow(SyncStep.Idle)
    /** Sync or read-again requests accepted from the screen but not yet handed to the system. Above zero means "starting". */
    val requested = MutableStateFlow(0)
    /** The manual request the system holds, if any. Fed from WorkManager, so it is right after a process restart too. */
    val queued = MutableStateFlow<ActiveSync?>(null)
    /** How the last run ended, including the number of transactions it added. Null until the first run. */
    val outcome = MutableStateFlow<SyncOutcome?>(null)

    /** Set while statements are being found, opened or parsed; null otherwise. */
    val phase = MutableStateFlow<SyncPhase?>(null)

    /** One fetch-read-rebuild at a time, whichever worker (manual or periodic) asks. */
    internal val lock = Mutex()
}

/**
 * Balances the owner has typed in from their bank's own app, each with the moment it was given. The ledger is built on top of
 * them (see [Ingest.rebuild]); the bank's own later balance, or a later statement, takes over again when one arrives.
 */
object StatedBalances {
    private const val PREFS = "passbook-stated"
    fun all(context: Context): Map<String, app.passbook.gmail.Reconcile.Stated> = app.passbook.data.OwnerPrefs.of(context, PREFS).all.mapNotNull { (k, v) ->
        val p = (v as? String)?.split("\t") ?: return@mapNotNull null
        runCatching { k to app.passbook.gmail.Reconcile.Stated(p[1].toLong(), p[0].toLong()) }.getOrNull()
    }.toMap()
    /** [minor] as the bank's app shows it: a balance for an account, the amount owed for a card. Null removes the entry. */
    fun set(context: Context, account: String, minor: Long?, at: Long = System.currentTimeMillis()) {
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        if (minor == null) e.remove(account) else e.putString(account, "$minor\t$at")
        e.commit()
    }
}

/** Queues sync work with the system, so it carries on when the app is closed. */
object SyncWork {
    internal const val NOW = "passbook-sync-now"
    private const val PERIODIC = "passbook-sync-periodic"
    internal const val TAG_FETCH = "passbook-fetch"
    internal const val TAG_AGAIN = "passbook-again"
    private const val HANDOVER_MS = 300L
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    /** Requests are looked at one after another, so two quick taps cannot both see an empty queue. */
    private val queue = Executors.newSingleThreadExecutor { r -> Thread(r, "passbook-sync-queue").apply { isDaemon = true } }

    internal fun active(infos: List<WorkInfo>): List<ActiveSync> =
        infos.filter { !it.state.isFinished }.map { ActiveSync(TAG_FETCH in it.tags, TAG_AGAIN in it.tags, it.state == WorkInfo.State.RUNNING) }

    /**
     * Run as soon as possible. Returns at once; [SyncState.requested] is raised before returning so the screen can react immediately.
     * [again] re-reads every stored email and replaces any run already going. A plain request while a sync is
     * already waiting or running changes nothing (see [planEnqueue]).
     */
    fun now(context: Context, fetch: Boolean, again: Boolean = false) {
        val app = context.applicationContext
        val shown = fetch || again   // a silent catch-up does not put the screen into "starting"
        if (shown) SyncState.requested.update { it + 1 }
        queue.execute {
            try {
                val wm = WorkManager.getInstance(app)
                val plan = planEnqueue(fetch, again, active(wm.getWorkInfosForUniqueWork(NOW).get())) ?: return@execute
                val request = OneTimeWorkRequestBuilder<SyncWorker>()
                    .setInputData(workDataOf("fetch" to plan.fetch, "again" to plan.again, "periodic" to false))
                if (plan.fetch) request.addTag(TAG_FETCH)
                if (plan.again) request.addTag(TAG_AGAIN)
                // A sync the owner asked for starts even without a network, so it can say so at once instead of waiting silently.
                if (!plan.fetch) request.setConstraints(online)
                // Before Android 12 expedited work runs as a foreground service and needs a notification; there it runs as ordinary work.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                wm.enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request.build()).result.get()
                // Give the queue observer a moment to report the new work before "starting" is dropped, so the screen never blinks back to idle.
                if (shown) Thread.sleep(HANDOVER_MS)
            } catch (e: Exception) {
                android.util.Log.w("Passbook", "Sync could not be queued: ${e.javaClass.simpleName}").also { ErrorLog.note("Sync could not be queued", e) }
            } finally {
                if (shown) SyncState.requested.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    /** About every 30 minutes while there is a network. The system decides the exact moment. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES)
            .setInputData(workDataOf("fetch" to true, "again" to false, "periodic" to true)).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}

private const val PREFS = "passbook-sync"

/**
 * The first day the owner wants in the ledger, chosen when Gmail is first connected and changeable afterwards.
 * It limits two things: how far back Gmail is asked for mail, and which payments the ledger keeps. Stored emails are never
 * deleted by it, so moving the day earlier again brings back what was hidden without a new download.
 */
object SyncStart {
    private const val KEY = "startDay"
    private val IST: java.time.ZoneId = java.time.ZoneId.of("Asia/Kolkata")
    /** Gmail keeps mail for years, but a sync that reads thousands of emails is a different job; two years is the furthest offered. */
    const val MAX_DAYS = 730
    val day = MutableStateFlow<java.time.LocalDate?>(null)

    fun load(context: Context) { day.value = get(context) }
    fun get(context: Context): java.time.LocalDate? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(java.time.LocalDate::ofEpochDay)
    fun set(context: Context, value: java.time.LocalDate) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, value.toEpochDay()).apply()
        day.value = value
    }

    /** How many days back Gmail must be asked to cover everything from [from] to [today], both included. */
    internal fun daysBack(from: java.time.LocalDate, today: java.time.LocalDate): Int = (today.toEpochDay() - from.toEpochDay() + 1).toInt().coerceIn(1, MAX_DAYS)
    fun daysBack(context: Context): Int? = get(context)?.let { daysBack(it, java.time.LocalDate.now(IST)) }
    /** The ceiling on emails listed in one sync grows with the window: about six bank emails a day, never fewer than the old 400. */
    internal fun maxEmails(days: Int): Int = (days * 6).coerceIn(400, 4000)
}

/**
 * The earliest day a fetch of mail has completed for ([app.passbook.gmail.MailReach]). The ledger is told it at every rebuild, so
 * an account's balance can say which days after its statement no mail was read for. Written only after a fetch that brought in
 * everything, and it only ever moves back.
 */
object MailFetched {
    private const val KEY = "mailFrom"
    fun get(context: Context): java.time.LocalDate? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(java.time.LocalDate::ofEpochDay)
    internal fun set(context: Context, value: java.time.LocalDate) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, value.toEpochDay()).apply() }
}

private fun saveOutcome(context: Context, o: SyncOutcome) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        .putLong("o.at", o.at).putBoolean("o.fetched", o.fetched).putInt("o.found", o.emailsFound).putInt("o.new", o.emailsNew)
        .putInt("o.read", o.emailsRead).putInt("o.txnsAdded", o.txnsAdded).putInt("o.txnsTotal", o.txnsTotal)
        .putString("o.failure", o.failure).putString("o.failureDetail", o.failureDetail).putString("o.note", o.note).apply()
}

private fun loadOutcome(context: Context): SyncOutcome? {
    val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val at = p.getLong("o.at", 0L)
    if (at <= 0L) return null
    return SyncOutcome(at, p.getBoolean("o.fetched", true), p.getInt("o.found", 0), p.getInt("o.new", 0), p.getInt("o.read", 0),
        p.getInt("o.txnsAdded", 0), p.getInt("o.txnsTotal", 0), p.getString("o.failure", null), p.getString("o.failureDetail", null), p.getString("o.note", null))
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** What fetching came to. [stop] means nothing else in this run can work either; [quiet] means it is not worth reporting. */
    private class Fetched(val found: Int = 0, val added: Int = 0, val what: String? = null, val detail: String? = null, val stop: Boolean = false, val quiet: Boolean = false)

    override suspend fun doWork(): Result {
        val dao = (applicationContext as PassbookApp).db.dao()
        val fetch = inputData.getBoolean("fetch", true)
        val again = inputData.getBoolean("again", false)
        val periodic = inputData.getBoolean("periodic", false)
        // Background runs do nothing until Gmail has been connected once from the app.
        if (periodic && dao.emailCountNow() == 0) return Result.success()

        // One run at a time. A background run gives way to whatever is already going; a requested run waits its turn.
        if (periodic) { if (!SyncState.lock.tryLock()) return Result.success() } else SyncState.lock.lock()
        try {
            run(dao, fetch, again, periodic)
        } catch (e: CancellationException) {
            throw e   // replaced by a newer request or stopped by the system; the finally below clears the working state
        } catch (e: Exception) {
            android.util.Log.w("Passbook", "Sync stopped: ${e.javaClass.simpleName}").also { ErrorLog.note("Sync stopped", e) }
            publish(SyncOutcome(System.currentTimeMillis(), fetch, failure = "The sync stopped unexpectedly.", failureDetail = "Nothing was lost; the stored emails are unchanged. (${e.javaClass.simpleName})"))
            return Result.failure()
        } finally {
            // Runs on success, failure and cancellation alike, and before the lock is released,
            // so a run that is on its way out can never overwrite the state of the run that follows it.
            SyncState.step.value = SyncStep.Idle
            SyncState.phase.value = null
            if (fetch && (SyncState.gmail.value is GmailStatus.Syncing || SyncState.gmail.value is GmailStatus.Connecting)) SyncState.gmail.value = GmailStatus.Idle
            if (SyncState.reader.value is Pipeline.Status.Working) SyncState.reader.value = Pipeline.Status.Idle
            SyncState.lock.unlock()
        }
        android.util.Log.i("Passbook", "Sync finished: fetch=$fetch again=$again periodic=$periodic, gmail=${SyncState.gmail.value::class.simpleName}")
        return Result.success()
    }

    /**
     * Before the ledger is first built by new rules ([Ingest.RULES]), and before this run reads or rebuilds anything, both databases
     * are copied exactly as they are, beside the copies kept before a schema upgrade. A change in how the ledger is built touches no
     * schema, so nothing else would keep the ledger the owner last saw. Only once the copy is made is the new version written down;
     * if it cannot be made the next sync tries again. Sample data is not copied.
     */
    private fun keepCopyBeforeNewRules() {
        val host = applicationContext as PassbookApp
        val stored = prefs.getInt("ledgerRules", 0)
        if (host.demo || !app.passbook.gmail.LedgerRules.copyDue(stored)) return
        val dir = java.io.File(applicationContext.filesDir, "backups/before-upgrade")
        try {
            for ((db, file) in listOf(host.db to host.ledgerFile, host.statements to host.statementsFile)) {
                // The open database's recent writes sit in its -wal file; they are written into the main file first so the copy is whole.
                db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").close()
                val f = applicationContext.getDatabasePath(file)
                if (f.isFile && app.passbook.backup.DbFiles.keepCopy(f, dir, "rules$stored") == null) return
            }
            prefs.edit().putInt("ledgerRules", Ingest.RULES).apply()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorLog.note("A copy before the new ledger rules was not made", e) }
    }

    private suspend fun run(dao: PassbookDao, fetch: Boolean, again: Boolean, periodic: Boolean) {
        keepCopyBeforeNewRules()
        val secrets = Secrets(applicationContext)
        // Until an email has been read, the ledger holds only demo rows, which are not "transactions before".
        val builtBefore = dao.allReadings().isNotEmpty()
        val txnsBefore = if (builtBefore) dao.txnCount() else 0

        var fetched = Fetched()
        if (fetch) {
            SyncState.step.value = SyncStep.Fetching
            fetched = fetchMail(dao, periodic)
            if (fetched.stop) {
                publish(SyncOutcome(System.currentTimeMillis(), true, failure = fetched.what, failureDetail = fetched.detail, txnsTotal = txnsBefore))
                return
            }
        }

        // Sample data holds no mail of the owner's. These settings are one file for both, so a reader's version written down
        // while sample data is open would stop the owner's own mail and statements being read again by the improved reader.
        val sample = (applicationContext as PassbookApp).demo
        if (again) dao.clearReadings()
        // A reader that has improved reads again what it read before, once per new version of the rules.
        else if (!sample && prefs.getInt("emailReader", 1) < app.passbook.gmail.Readers.VERSION) app.passbook.ai.Pipeline.readAgainByRules(dao)
        if (!sample) prefs.edit().putInt("emailReader", app.passbook.gmail.Readers.VERSION).apply()
        SyncState.step.value = SyncStep.Reading
        SyncState.reader.value = Pipeline.Status.Working(0, 0, "starting")
        val read = Pipeline.run(dao, secrets.geminiKey, secrets.model) { SyncState.reader.value = it }
        SyncState.reader.value = read

        // Statements: open what was downloaded, read what is open, then hand everything read so far to the ledger.
        val sdao = (applicationContext as PassbookApp).statements.dao()
        val statementNote = try {
            if (!sample && prefs.getInt("statementReader", 0) < Statements.READER) { sdao.markAllForReading(); prefs.edit().putInt("statementReader", Statements.READER).apply() }
            Statements.unlock(applicationContext, sdao, secrets) { done, total -> SyncState.phase.value = SyncPhase(SyncPhase.Kind.Preparing, done, total) }
            // Statement text goes to Gemini cloud only when the owner switched that on; the setting is read afresh for every run.
            val cloudStatements = app.passbook.ai.GeminiConsent.sendStatements(applicationContext)
            val moved = Statements.read(sdao, secrets.geminiKey, secrets.model, cloudStatements, onPart = { f, name -> SyncState.phase.value = SyncPhase(SyncPhase.Kind.Parsing, fraction = f, name = name) }) { SyncState.reader.value = Pipeline.Status.Working(0, 0, it) }.second
            // Newly read holdings have no price yet, whatever the six-hour rule says.
            if (sdao.allDocs().any { it.status == app.passbook.statements.StatementDoc.TEXT && it.accountKind == Statements.HOLDINGS }) prefs.edit().remove("holdingsPricedAt").apply()
            val held = Statements.readHoldings(sdao, secrets.geminiKey, secrets.model, cloudStatements) { SyncState.phase.value = SyncPhase(SyncPhase.Kind.Parsing, name = "Holdings statement"); SyncState.reader.value = Pipeline.Status.Working(0, 0, it) }
            val epf = Statements.readEpf(sdao, secrets.geminiKey, secrets.model, cloudStatements) { SyncState.phase.value = SyncPhase(SyncPhase.Kind.Parsing, name = "EPF passbook"); SyncState.reader.value = Pipeline.Status.Working(0, 0, it) }
            SyncState.phase.value = null
            listOfNotNull(moved, held, epf).distinct().joinToString(" ").ifEmpty { null }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("Passbook", "Statements stopped: ${e.javaClass.simpleName}").also { ErrorLog.note("Statements stopped", e) }
            "Statements could not be processed (${e.javaClass.simpleName})."
        }
        val statements = try { Statements.forLedger(sdao) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }

        SyncState.step.value = SyncStep.Updating
        // The day the stored mail reaches back to. Sample data holds none of the owner's mail, so the day kept for theirs says nothing of it.
        val mailFrom = if (sample) null else MailFetched.get(applicationContext)
        // One transaction: the ledger is never seen half rebuilt, and screens do not flicker through an empty state.
        var rebuilt = (applicationContext as PassbookApp).db.withTransaction { Ingest.rebuild(dao, statements, (applicationContext as PassbookApp).db.manualDao(), SyncStart.get(applicationContext), StatedBalances.all(applicationContext), app.passbook.data.RoutineBook.forRebuild(applicationContext), app.passbook.data.Categories.load(applicationContext), mailFrom = mailFrom) }
        // Payees the ledger could not place are put to Gemini Nano, on the phone, when it is there and the app is in front.
        // Its answers are stored, so the ledger is built once more to take them in; a failure here costs nothing but the labels.
        if (rebuilt != null && rebuilt.unsettled.isNotEmpty()) {
            val shown = SyncState.reader.value
            val placed = try { app.passbook.ai.PayeeJudge.run(dao, rebuilt.unsettled, rebuilt.settled) { done, total -> SyncState.reader.value = Pipeline.Status.Working(done, total, "on-device Gemini") } }
                catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Passbook", "Payee judge stopped: ${e.javaClass.simpleName}").also { ErrorLog.note("Payee judge stopped", e) }; 0 }
            SyncState.reader.value = shown
            if (placed > 0) rebuilt = (applicationContext as PassbookApp).db.withTransaction { Ingest.rebuild(dao, statements, (applicationContext as PassbookApp).db.manualDao(), SyncStart.get(applicationContext), StatedBalances.all(applicationContext), app.passbook.data.RoutineBook.forRebuild(applicationContext), app.passbook.data.Categories.load(applicationContext), mailFrom = mailFrom) } ?: rebuilt
        }
        if (rebuilt != null) app.passbook.ui.DriftStore.save(applicationContext, rebuilt.drifts)
        if (rebuilt != null) statements.forEach { sdao.setCounts(it.docId, rebuilt.matched[it.docId] ?: 0, rebuilt.added[it.docId] ?: 0) }
        // HOOK(lead): refresh fund prices here, after the ledger and fund purchases are rebuilt — e.g. Prices.refresh(...).
        app.passbook.prices.Prices.refresh((applicationContext as PassbookApp).db.priceDao())
        // Holdings from the statement get the latest price by ISIN. The daily price job is what keeps them current; this is the
        // fallback beside it, at most every six hours, and what prices a statement the moment it is first read.
        // The same download gives each holding its proper name, so it also runs whenever a held ISIN has no name yet.
        val unnamed = try { sdao.latestHoldingsNow().any { it.isin !in app.passbook.statements.HoldingNames.names.value } } catch (e: Exception) { false }
        if ((unnamed && !prefs.getBoolean("holdingsNamed", false)) || System.currentTimeMillis() - prefs.getLong("holdingsPricedAt", 0L) > 6 * 3600_000L) {
            // The attempt is what is timed, priced or not: holdings AMFI does not list (shares) would otherwise fetch its whole file on every sync.
            Statements.priceHoldings(sdao, applicationContext)
            prefs.edit().putLong("holdingsPricedAt", System.currentTimeMillis()).apply()
            // What AMFI does not list is named by Gemini, once; anything still unnamed keeps the statement's wording.
            try { Statements.nameHoldings(applicationContext, sdao, secrets.geminiKey, secrets.model, app.passbook.ai.GeminiConsent.sendStatements(applicationContext)) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
            prefs.edit().putBoolean("holdingsNamed", true).apply()
        }
        // It runs inside the sync lock, so it must not start another sync; let CancellationException pass through.

        // Balances and prices are as new as this run could make them: today's line of net worth is written.
        app.passbook.ui.NetWorthLog.take(applicationContext as PassbookApp)

        val txnsAfter = if (rebuilt != null || builtBefore) dao.txnCount() else 0
        val outcome = SyncOutcome(
            at = System.currentTimeMillis(), fetched = fetch && !fetched.quiet,
            emailsFound = fetched.found, emailsNew = fetched.added, emailsRead = (read as? Pipeline.Status.Finished)?.read ?: 0,
            txnsAdded = txnsAfter - txnsBefore, txnsTotal = txnsAfter,
            failure = fetched.what, failureDetail = fetched.detail, note = listOfNotNull((read as? Pipeline.Status.Finished)?.note, statementNote).joinToString(" ").ifEmpty { null },
        )
        // A run nobody asked for that found nothing does not wipe the last result off the screen,
        // unless it shows that an earlier failure is over.
        val previous = SyncState.outcome.value
        val asked = again || (fetch && !periodic)
        val changed = !outcome.ok || outcome.emailsNew > 0 || outcome.emailsRead > 0 || outcome.txnsAdded != 0
        val recovered = outcome.fetched && outcome.ok && previous?.ok != true
        if (asked || changed || recovered) publish(outcome)
    }

    private fun publish(outcome: SyncOutcome) {
        saveOutcome(applicationContext, outcome)
        app.passbook.ui.PassbookWidget.refresh(applicationContext)
        // Notices are a convenience on top of the sync; whatever goes wrong here must never fail it. None is posted from sample
        // data: a notice on the lock screen would name a payee and an amount that are nobody's.
        if (!(applicationContext as PassbookApp).demo) try {
            val rows: List<app.passbook.data.TxnRow> = kotlinx.coroutines.runBlocking { (applicationContext as PassbookApp).db.dao().allTxns().first() }
            val month = app.passbook.ui.Dates.monthKey(app.passbook.ui.Dates.currentMonth())
            app.passbook.ui.BudgetStore.load(applicationContext)
            // The bills the owner tracks, each where it stands today, for the reminders three days ahead, on the day and the day after.
            val due = kotlinx.coroutines.runBlocking {
                val bills = (applicationContext as PassbookApp).db.billsDao()
                val paid = bills.outgoing().first(); val today = app.passbook.data.MoneyTime.today()
                // Card bills too, each as the Cards page works it out: what its latest statement still asks for, on its due date.
                val ledger = (applicationContext as PassbookApp).db.dao()
                val cards = app.passbook.ui.CardBills.of(app.passbook.ui.cardViews(ledger.accounts().first(), rows, (applicationContext as PassbookApp).statements.dao().allDocs(), ledger.paidInto().first(), today, app.passbook.data.MoneyTime.zone), today)
                app.passbook.bills.DueCalendar.ahead(bills.bills().first().filter { it.status == app.passbook.bills.Bill.ACTIVE }.map { app.passbook.bills.BillStates.compute(it, paid, today, app.passbook.data.MoneyTime.zone) },
                    app.passbook.ui.CardBills.onCalendar(cards), today, app.passbook.data.MoneyTime.zone)
            }
            Notices.post(applicationContext, rows, app.passbook.data.Spending.ofRows(rows.filter { it.cashflowMonth == month }),
                month, SyncState.lastSyncAt.value, failing = !outcome.ok, due = due)
        } catch (e: Exception) { android.util.Log.w("Passbook", "Notices not posted: ${e.javaClass.simpleName}").also { ErrorLog.note("Notices not posted", e) } }
        SyncState.outcome.value = outcome
    }

    private fun online(): Boolean = try {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: SecurityException) { true }   // cannot tell; let the request itself find out

    private suspend fun fetchMail(dao: PassbookDao, periodic: Boolean): Fetched {
        fun failed(what: String, detail: String, stop: Boolean = false): Fetched {
            SyncState.gmail.value = GmailStatus.Failed(what, detail)
            return Fetched(what = what, detail = detail, stop = stop)
        }
        // Sample data is never mixed with real mail: nothing is fetched while it is showing.
        if ((applicationContext as PassbookApp).demo) { SyncState.gmail.value = GmailStatus.Idle; return Fetched(quiet = true) }
        SyncState.gmail.value = GmailStatus.Connecting
        // Say so at once when the phone is offline, rather than after a round of slow retries.
        if (!online()) return failed("No internet connection.", "Nothing was fetched or read. Connect the phone and try again.", stop = true)
        // Access granted earlier is reused without any screen. If Google wants approval again, only the app can ask.
        // Three different answers, kept apart: a token; "the owner must approve again" (only then is approval asked for); or Google
        // could not be asked at all (no Play services connection), which is a passing failure and must not be reported as lost access.
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(Gmail.SCOPE))).build()
        suspend fun authorize(): String? = Identity.getAuthorizationClient(applicationContext).authorize(request).await().takeUnless { it.hasResolution() }?.accessToken
        var token = try { authorize() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("Passbook", "Gmail authorisation could not be asked for: ${e.javaClass.simpleName}").also { ErrorLog.note("Gmail authorisation could not be asked for", e) }
            return if (periodic) { SyncState.gmail.value = GmailStatus.Idle; Fetched(quiet = true) }
            else failed("Google sign-in could not be reached.", "Nothing was fetched. Emails already stored were still read. Try again in a few minutes.")
        }
        if (token == null) {
            SyncState.needsApproval.value = true
            prefs.edit().putBoolean("needsApproval", true).apply()
            return failed("Google needs you to approve Gmail access again.", "Until then no new email is read.")
        }
        // A token Google handed out can still be refused by Gmail (revoked, or expired in the cache). It is thrown away and asked for once more.
        try { Gmail.check(token) } catch (e: Gmail.ApiError) {
            if (e.code == 401) {
                runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.google.android.gms.auth.GoogleAuthUtil.clearToken(applicationContext, token) } }
                token = try { authorize() } catch (e2: CancellationException) { throw e2 } catch (e2: Exception) { null }
                if (token == null) {
                    SyncState.needsApproval.value = true
                    prefs.edit().putBoolean("needsApproval", true).apply()
                    return failed("Google needs you to approve Gmail access again.", "Until then no new email is read.")
                }
            }
        } catch (e: java.io.IOException) { /* the sync below reports a dropped connection in its own words */ }
        var live: String = token
        return try {
            // The owner's chosen first day decides how far back Gmail is asked; without one, the old fixed windows apply.
            val back = SyncStart.daysBack(applicationContext)
            val zone = java.time.ZoneId.of("Asia/Kolkata"); val today = java.time.LocalDate.now(zone)
            suspend fun fetchWith(t: String) = if (back == null) Gmail.sync(t, dao) { done, total -> SyncState.gmail.value = GmailStatus.Syncing(done, total) }
                else Gmail.sync(t, dao, days = back, max = SyncStart.maxEmails(back)) { done, total -> SyncState.gmail.value = GmailStatus.Syncing(done, total) }
            // A token is good for about an hour and a long first sync can outlast the one it started with. When Gmail refuses it
            // part-way (401), a new one is asked for and the fetch carries on; what was already stored is not fetched again.
            val r = try { fetchWith(live) } catch (e: Gmail.ApiError) {
                if (e.code != 401) throw e
                runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.google.android.gms.auth.GoogleAuthUtil.clearToken(applicationContext, live) } }
                live = (try { authorize() } catch (e2: CancellationException) { throw e2 } catch (e2: Exception) { null }) ?: throw e
                ErrorLog.note("Gmail token expired during the fetch and was renewed")
                fetchWith(live)
            }
            // Statement PDFs are a bonus on top of the alerts: a failure here never fails the sync.
            SyncState.phase.value = SyncPhase(SyncPhase.Kind.Finding)
            try { Statements.fetch(applicationContext, live, (applicationContext as PassbookApp).statements.dao(), days = back, retryLinks = !periodic) { done, total -> SyncState.phase.value = SyncPhase(SyncPhase.Kind.Finding, done, total) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("Passbook", "Statement fetch stopped: ${e.javaClass.simpleName}").also { ErrorLog.note("Statement fetch stopped", e) } }
            finally { SyncState.phase.value = null }
            // Any further Gmail accounts, each with its own approval. They add mail to the same ledger; one failing does not stop the rest.
            val others = GmailAccounts.list(applicationContext)
            var othersWhole = 0   // how many of them had all their mail brought in
            for (email in others) try {
                val other = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(Gmail.SCOPE))).setAccount(android.accounts.Account(email, "com.google")).build()
                val t = Identity.getAuthorizationClient(applicationContext).authorize(other).await().takeUnless { it.hasResolution() }?.accessToken
                if (t == null) { ErrorLog.note("A second Gmail account needs approving again", note = "Open Settings, then Gmail and statements, and add it once more."); continue }
                if ((if (back == null) Gmail.sync(t, dao) else Gmail.sync(t, dao, days = back, max = SyncStart.maxEmails(back))).whole) othersWhole++
                Statements.fetch(applicationContext, t, (applicationContext as PassbookApp).statements.dao(), days = back)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { ErrorLog.note("A second Gmail account was not read", e) }
            // How far back the stored mail now reaches ([MailFetched]). Only a fetch that brought in everything, from every account,
            // says anything about its days. Mail stored before this day was first kept reaches as far back as the oldest email there is.
            if (r.whole && othersWhole == others.size) {
                val kept = MailFetched.get(applicationContext)
                val oldest = if (kept != null) null else dao.allEmails().firstOrNull()?.let { java.time.Instant.ofEpochMilli(it.receivedAt).atZone(zone).toLocalDate() }
                app.passbook.gmail.MailReach.after(kept, true, back ?: Gmail.DAYS, today, oldest)?.let { if (it != kept) MailFetched.set(applicationContext, it) }
            }
            val now = System.currentTimeMillis()
            prefs.edit().putLong("lastSyncAt", now).putBoolean("needsApproval", false).apply()
            SyncState.lastSyncAt.value = now; SyncState.needsApproval.value = false
            SyncState.gmail.value = GmailStatus.Done(r.found, r.added)
            Fetched(r.found, r.added)
        } catch (e: Gmail.ApiError) {
            android.util.Log.w("Passbook", "Gmail sync stopped: ${e.code}")
            if (e.code == 403) failed("Gmail asked the app to slow down (403).", "Some emails were fetched; the rest will come at the next sync. If nothing ever arrives, check that the Gmail API is enabled for this app's Google project.")
            else failed("Gmail could not be read (${e.code}).", "Emails already stored were still read. Try again in a few minutes.")
        } catch (e: java.io.IOException) {
            android.util.Log.w("Passbook", "Gmail sync stopped: ${e.javaClass.simpleName}").also { ErrorLog.note("Gmail sync stopped", e) }
            if (periodic) {
                // A dropped connection in the background is not news; the next run is at most half an hour away.
                SyncState.gmail.value = GmailStatus.Idle
                Fetched(quiet = true)
            } else failed("The connection to Gmail dropped.", "Emails already stored were still read. Try again.")
        }
    }
}

private val watching = AtomicBoolean(false)
private val watchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Called once when the process starts: restores what the last sync left on disk and starts following the system's queue. */
fun loadSyncState(context: Context) {
    val app = context.applicationContext
    val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    SyncState.lastSyncAt.value = prefs.getLong("lastSyncAt", 0L).takeIf { it > 0 }
    SyncState.needsApproval.value = prefs.getBoolean("needsApproval", false)
    SyncState.outcome.value = loadOutcome(app)
    if (watching.compareAndSet(false, true)) watchScope.launch {
        try {
            WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(SyncWork.NOW).collect { infos -> SyncState.queued.value = SyncWork.active(infos).firstOrNull() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("Passbook", "Sync queue cannot be followed: ${e.javaClass.simpleName}").also { ErrorLog.note("Sync queue cannot be followed", e) }
        }
    }
}

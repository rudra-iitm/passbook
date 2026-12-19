package app.passbook

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import app.passbook.ai.Pipeline
import app.passbook.ai.Secrets
import app.passbook.gmail.Gmail
import app.passbook.sync.SyncState
import app.passbook.sync.SyncWork
import app.passbook.sync.loadSyncState
import androidx.compose.runtime.collectAsState
import app.passbook.ui.InvestmentsScreen
import app.passbook.ui.EmailsScreen
import app.passbook.ui.GmailStatus
import app.passbook.ui.SourcesScreen
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.passbook.data.FakeData
import app.passbook.data.decide
import app.passbook.data.PassbookDao
import app.passbook.data.PassbookDb
import app.passbook.ui.BottomBar
import app.passbook.ui.BreakdownScreen
import app.passbook.ui.CategoryScreen
import app.passbook.ui.HomeScreen
import app.passbook.ui.LedgerScreen
import app.passbook.ui.LocalPb
import app.passbook.ui.PassbookTheme
import app.passbook.ui.Tab
import app.passbook.ui.TransactionScreen

private const val APP_PREFS = "passbook-app"

/**
 * When the app catches up by itself: reads mail that was fetched but not read, and refreshes fund prices. It used to run every
 * time the screen was built, so a change of theme or of font size started a sync. Now it runs when the app is opened (the first
 * screen of a process, or a fresh one after Back closed the last) and when the owner comes back after being away for longer than
 * [awayMs]; a screen rebuilt in place is neither. One is kept for the process ([PassbookApp.catchUp]). Times are any clock that
 * only goes forward, in milliseconds. Pure, so it is tested.
 */
class CatchUp(private val awayMs: Long = 10 * 60_000L) {
    private var ran = false
    private var leftAt: Long? = null

    /** A screen was built. [restored]: the system is rebuilding one it took down (a new theme, a multi-window resize), not opening the app. */
    @Synchronized fun opened(restored: Boolean): Boolean {
        val due = !ran || !restored
        ran = true
        // The opening is the catch-up for whatever time went before it. A restored screen keeps the time it was left at, so the
        // absence is still measured when it comes into sight.
        if (due) leftAt = null
        return due
    }

    /** The screen went out of sight at [now]. A rebuild in place ([rebuilding]) is not the owner leaving. */
    @Synchronized fun left(now: Long, rebuilding: Boolean) { if (!rebuilding) leftAt = now }

    /** The screen is in sight again at [now]: true when the owner was away long enough for there to be something to catch up on. */
    @Synchronized fun returned(now: Long): Boolean {
        val left = leftAt ?: return false
        leftAt = null
        return now - left > awayMs
    }
}

class PassbookApp : Application(), androidx.work.Configuration.Provider {
    /** WorkManager is set up on first use rather than by androidx.startup before onCreate (see the manifest), with default settings. */
    override val workManagerConfiguration: androidx.work.Configuration get() = androidx.work.Configuration.Builder().build()

    /**
     * Demo mode opens a separate database filled with generated data, leaving the real one untouched.
     * It is entered from the welcome page or, in a debug build, at launch (`am start -n app.passbook/.MainActivity --ez demo true`).
     * The choice is written down ([useDemo], [restartWithDemo]), so it holds across restarts until it is left: by "Leave" on
     * Home's banner, or `--ez demo false`. Closing the app does not leave it. Either value of the flag is followed whatever is
     * open: when the other kind of data is already in use, the app restarts on the files asked for ([demoFlag]).
     */
    @Volatile var demo: Boolean = false
        private set
    /** Set the moment either database is opened. From then on [demo] cannot change, so the two files in use can never be swapped under a running app. */
    @Volatile private var opened = false
    val ledgerFile: String get() = if (demo) "passbook-demo.db" else "passbook.db"
    val statementsFile: String get() = if (demo) "statements-demo.db" else "statements.db"
    val db: PassbookDb by lazy { synchronized(this) { opened = true }; PassbookDb.open(this, ledgerFile) }
    /** Statement PDFs and their rows, in a file of their own. */
    val statements: app.passbook.statements.StatementDb by lazy { synchronized(this) { opened = true }; app.passbook.statements.StatementDb.open(this, statementsFile) }

    val catchUp = CatchUp()
    /**
     * For work a screen starts that must not stop with it: the first fill of the sample ledger and the catch-up. On the screen's
     * own scope a change of theme midway cancelled it, and since a rebuilt screen no longer starts it again, it would stay undone.
     */
    val longLived: kotlinx.coroutines.CoroutineScope by lazy { kotlinx.coroutines.MainScope() }

    /** Sample data for an empty sample ledger; generated rows of old versions out of a real one. Safe to run again: each part checks first. */
    internal suspend fun settleData() {
        val dao = db.dao()
        // Seeded in one transaction: the screens see the demo ledger appear once, whole, and a launch cut short leaves nothing half written.
        // Generated data goes only into the sample database. The real one starts empty and holds nothing but what was read or typed in.
        if (demo) {
            val sdao = statements.dao()
            // The two sample files are written one after the other. A sample ledger left without its statements (the app was
            // closed between the two writes) is made again whole, so the sample never claims statements it does not have.
            val orphaned = dao.txnCount() > 0 && sdao.allDocs().isEmpty()
            val seeded = db.withTransaction {
                if (orphaned) { dao.clearRecords(); dao.clearTxns(); dao.clearAccounts(); dao.clearCategories(); dao.clearFundBuys() }
                FakeData.seedIfEmpty(dao)
            }
            // The sample statements live in the sample statements file, written once the ledger they describe is in place.
            if (seeded.isNotEmpty() && sdao.allDocs().isEmpty()) seeded.forEach { (doc, rows) -> sdao.saveReading(doc, rows) }
        }
        // Earlier versions put generated rows into the real database of an install that had no mail yet. They are taken out
        // once, by their own markers, leaving anything typed in by hand; such an install then sees the welcome page.
        else if (dao.emailCountNow() == 0) db.withTransaction {
            val sql = db.openHelper.writableDatabase
            val seeded = sql.query("SELECT COUNT(*) FROM FundBuy WHERE orderId LIKE 'DEMO-%'").use { it.moveToFirst() && it.getInt(0) > 0 }
            if (seeded) {
                sql.execSQL("DELETE FROM Txn WHERE id IN (SELECT txnId FROM RawRecord WHERE origin LIKE 'alerts@%.example')")
                sql.execSQL("DELETE FROM RawRecord WHERE txnId NOT IN (SELECT id FROM Txn)")
                sql.execSQL("DELETE FROM FundBuy WHERE orderId LIKE 'DEMO-%'")
                sql.execSQL("DELETE FROM Account WHERE name IN ('Kaveri Bank Savings', 'Sahyadri Bank Salary', 'Malabar Card') AND id NOT IN (SELECT accountId FROM Txn)")
            }
        }
    }

    /** Catches up on anything fetched but not yet read, and on fund prices. Both do nothing when there is nothing to do. */
    internal suspend fun catchUpNow() {
        if (db.dao().emailCountNow() > 0) SyncWork.now(this, fetch = false)
        // Fund prices are otherwise fetched only after a sync; this keeps Investments from opening on "not checked yet". A no-op when checked recently.
        app.passbook.prices.Prices.refresh(db.priceDao())
        // The daily price job runs late in the evening. A phone that was off then is a day behind: one run now puts that right.
        if (!demo) runCatching { app.passbook.prices.PriceWork.catchUp(this) }
        app.passbook.ui.NetWorthLog.take(this)
    }

    /**
     * The launch flag's switch: to sample data, or with [on] false back to your own, if no database is open yet. Returns whether
     * sample data is now in use: when that is not what was asked for, a database was already open and nothing was changed
     * ([demoFlag] then restarts the app). The choice is written down as [restartWithDemo] writes it, so it outlives the process.
     * Kept only in memory, it was lost whenever the system closed the app: the next start, or a sync run on its own, was on the real ledger.
     */
    @Synchronized fun useDemo(on: Boolean = true): Boolean {
        if (!opened && demo != on) {
            demo = on; getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit().putBoolean("demo", on).commit(); loadOwnerAdditions()
            // The home screen follows the switch: no figure while sample data is open, the owner's own again after it.
            runCatching { app.passbook.ui.PassbookWidget.refresh(this) }
        }
        return demo
    }

    /** What the launch flag leads to. */
    enum class DemoFlag {
        /** No flag, or a build that does not take it: nothing changes. */
        Ignored,
        /** The data asked for is the data in use, switched to just now or already. */
        InUse,
        /** The other kind of data is already open in this process. Only a restart changes the files in use. */
        Restart,
    }

    /**
     * The launch flag's branch of the first screen, decided here apart from acting on it so it is tested. [asked] is the flag's
     * value, null when the launch carried none. The flag is a developer's tool: a build that is not [debuggable] ignores it, so no
     * other app can point Passbook at its sample files. Once a database is open (a sync worker, the widget or an earlier screen
     * opened it) [useDemo] changes nothing, and the flag used to be dropped without a word, leaving the developer looking at the
     * other ledger. Now the answer is [DemoFlag.Restart], and [log] is told whenever a debuggable build does not simply follow the flag.
     *
     * A build that is not debuggable tells [log] nothing. It used to say each time that the flag was ignored, and [log] writes to
     * the record of what went wrong ([ErrorLog]), which is trimmed to a size. Any app on the phone can send this flag, so any app
     * could write there as often as it liked, and push the real entries out.
     */
    fun demoFlag(asked: Boolean?, debuggable: Boolean, log: (String) -> Unit): DemoFlag = when {
        asked == null -> DemoFlag.Ignored
        !debuggable -> DemoFlag.Ignored
        useDemo(asked) == asked -> DemoFlag.InUse
        else -> {
            log("--ez demo $asked: ${if (asked) "your own" else "sample"} data is already open in this process, and the files in use are never swapped under a running app. " +
                "Restarting on ${if (asked) "sample data" else "your own data"}. Other launch flags are dropped by the restart: run the command again for them.")
            DemoFlag.Restart
        }
    }

    /**
     * Whether a launch may hold the sync's reported state at a pretend stage (`--es pretend ...`): a debug build, asked for along
     * with sample data, and sample data really open. Going by the launch's own flag alone laid pretend states over the real ledger
     * whenever the flag had not taken effect.
     */
    fun pretendAllowed(asked: Boolean?, debuggable: Boolean): Boolean = debuggable && asked == true && demo

    /** The owner's own additions, from the files of the data now open ([app.passbook.data.OwnerPrefs]): read again when that changes. */
    fun loadOwnerAdditions() {
        app.passbook.ui.BudgetStore.load(this); app.passbook.ui.HeldValues.load(this)
        app.passbook.ui.TxnExtras.load(this); app.passbook.ui.GoalStore.load(this)
        // What the last build of this ledger found wrong with its balances: the Ledger health page lists it, with bank and amounts.
        app.passbook.ui.DriftStore.load(this)
        // The name and the logos choice are kept apart for sample data, so they are read again for whichever data is now open.
        app.passbook.ui.Profile.load(this)
    }

    /**
     * Sample data is entered and left from inside the app: the choice is written down and the process restarted, so it starts on the
     * right pair of files. The real data is never touched by either move. The home-screen widget is told first: the owner's figures
     * come off it now on the way in, and are drawn again by the start that follows on the way out ([app.passbook.ui.PassbookWidget.switching]).
     */
    fun restartWithDemo(on: Boolean) {
        getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit().putBoolean("demo", on).commit()
        runCatching { app.passbook.ui.PassbookWidget.switching(this, on) }
        startActivity(packageManager.getLaunchIntentForPackage(packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Runtime.getRuntime().exit(0)
    }

    override fun onCreate() {
        super.onCreate()
        // Starts every preferences file read below at once; the loads that follow then wait for the slowest file, not the sum.
        PrefsPrefetch.start(this)
        ErrorLog.install(this)
        demo = getSharedPreferences(APP_PREFS, MODE_PRIVATE).getBoolean("demo", false)
        // Gemini Nano answers only for the app in front; this is how the rest of the app knows whether that is us.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var resumed = 0
            override fun onActivityResumed(a: android.app.Activity) { resumed++; app.passbook.ai.OnDevice.foreground = true }
            override fun onActivityPaused(a: android.app.Activity) { resumed = (resumed - 1).coerceAtLeast(0); app.passbook.ai.OnDevice.foreground = resumed > 0 }
            override fun onActivityCreated(a: android.app.Activity, b: Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        loadSyncState(this)
        app.passbook.statements.HoldingNames.load(this)
        app.passbook.prices.DailyPrices.load(this)
        app.passbook.ui.Profile.load(this)
        // Before any sync is scheduled: settles, once, whether statements go to Gemini cloud (see GeminiConsent.firstStatements).
        app.passbook.ai.GeminiConsent.load(this)
        app.passbook.ui.AppLock.onCreate()
        loadOwnerAdditions()
        app.passbook.sync.GmailAccounts.load(this)
        // When the run before this one left sample data, the widget is drawn again from the owner's ledger. Nothing on any other start.
        runCatching { app.passbook.ui.PassbookWidget.afterSwitch(this) }
        // WorkManager builds itself (its database, its schedulers) on first use. Its first uses are here and in loadSyncState's queue
        // watcher, both off the main thread, since nothing on screen waits for them. Both jobs keep one already queued, so order is moot.
        Thread({ SyncWork.schedule(this); app.passbook.backup.DriveBackup.schedule(this); app.passbook.prices.PriceWork.schedule(this) }, "schedule-work").start()
        // A backup brought down from Drive and left behind (the app was closed mid-restore) is not kept. The same call lets go of
        // what a restore replaced once its 30 days are up, so that does not wait for the Backup page to be opened.
        app.passbook.backup.DriveBackup.discardDownload(this)
    }
}

class MainActivity : ComponentActivity() {
    private val dao by lazy { (application as PassbookApp).db.dao() }
    private val homeDao by lazy { (application as PassbookApp).db.homeDao() }
    private val priceDao by lazy { (application as PassbookApp).db.priceDao() }
    private val billsDao by lazy { (application as PassbookApp).db.billsDao() }
    private val secrets by lazy { Secrets(this) }
    private var hasKey by mutableStateOf(false)

    /** Shown by Google when it needs the user to approve read-only Gmail access. */
    // ---- A further Gmail account: Google's chooser names it, then it is approved like the first. ----
    private var adding: String? = null
    private val consentExtra = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val email = adding; adding = null
        val ok = try { Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data).accessToken != null } catch (e: ApiException) { false }
        if (ok && email != null) { app.passbook.sync.GmailAccounts.add(this, email); SyncWork.now(this, fetch = true) }
    }
    private val chooseAccount = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val email = app.passbook.sync.GmailAccounts.clean(result.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)) ?: return@registerForActivityResult
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(Gmail.SCOPE))).setAccount(android.accounts.Account(email, "com.google")).build()
        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { r ->
                val pending = r.pendingIntent
                if (r.hasResolution() && pending != null) { adding = email; consentExtra.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
                else if (r.accessToken != null) { app.passbook.sync.GmailAccounts.add(this, email); SyncWork.now(this, fetch = true) }
            }
            .addOnFailureListener { e -> ErrorLog.note("A second Gmail account could not be added", e) }
    }
    private fun addGmailAccount() {
        val options = com.google.android.gms.common.AccountPicker.AccountChooserOptions.Builder().setAllowableAccountsTypes(listOf("com.google")).setAlwaysShowAccountPicker(true).build()
        chooseAccount.launch(com.google.android.gms.common.AccountPicker.newChooseAccountIntent(options))
    }

    private val consent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        try {
            val token = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data).accessToken
            if (token != null) SyncWork.now(this, fetch = true)
            else SyncState.gmail.value = GmailStatus.Failed("Access was not granted.", "Gmail stays unread until you allow it.")
        } catch (e: ApiException) {
            SyncState.gmail.value = failure(e)
        }
    }

    override fun onStart() {
        super.onStart(); app.passbook.ui.AppLock.onStart()
        val own = application as PassbookApp
        // Back after a real absence: there may be mail the background sync fetched meanwhile, and prices have moved.
        if (own.catchUp.returned(android.os.SystemClock.elapsedRealtime())) own.longLived.launch { own.catchUpNow() }
    }
    override fun onStop() {
        super.onStop(); app.passbook.ui.AppLock.onStop()
        (application as PassbookApp).catchUp.left(android.os.SystemClock.elapsedRealtime(), isChangingConfigurations)
    }
    override fun onDestroy() { app.passbook.sync.GmailAccounts.ask = null; super.onDestroy() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // The launch flag is a developer's tool (screenshots, checks). In a build that is not debuggable it is ignored and nothing is
        // written for it, so no other app can point Passbook at its sample files or add to its log; there, sample data is entered
        // only from the welcome page.
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        // `--ez demo true` enters sample data and stays there, as the welcome page's button does; `--ez demo false` (or Leave on Home) goes back.
        // With the other kind of data already open in this process the flag cannot be followed in place: the app restarts on the right files.
        val own = application as PassbookApp
        val asked = intent?.takeIf { it.hasExtra("demo") }?.getBooleanExtra("demo", false)
        val flag = own.demoFlag(asked, debuggable) { said -> android.util.Log.w("Passbook", said); ErrorLog.note("Launch flag", note = said) }
        if (flag == PassbookApp.DemoFlag.Restart) { own.restartWithDemo(asked == true); return }
        // Also a developer's tool, and only on sample data: holds the sync's reported state at one stage so the real screens can be
        // looked at mid-sync. Nothing is fetched or read; the values exist only in memory and go when the app is closed.
        if (own.pretendAllowed(asked, debuggable)) when (intent?.getStringExtra("pretend")) {
            "connect" -> { SyncState.step.value = app.passbook.sync.SyncStep.Fetching; SyncState.gmail.value = app.passbook.ui.GmailStatus.Connecting }
            "fetch" -> { SyncState.step.value = app.passbook.sync.SyncStep.Fetching; SyncState.gmail.value = app.passbook.ui.GmailStatus.Syncing(7, 12) }
            "read" -> { SyncState.step.value = app.passbook.sync.SyncStep.Reading; SyncState.reader.value = app.passbook.ai.Pipeline.Status.Working(5, 12, "rules") }
            "files" -> { SyncState.step.value = app.passbook.sync.SyncStep.Reading; SyncState.phase.value = app.passbook.sync.SyncPhase(app.passbook.sync.SyncPhase.Kind.Parsing, fraction = 0.6f, name = "Sample statement") }
            "ledger" -> SyncState.step.value = app.passbook.sync.SyncStep.Updating
            // Whole states and a whole run, for the Sources page's row of coins. Debug builds on sample data only, like those above:
            // the values are in-memory SyncState values (and PretendSources' own flags), and "Sync now" or a pull plays a pretend run.
            "uptodate" -> { app.passbook.ui.PretendSources.upToDate(); app.passbook.ui.PretendSources.sync = { app.passbook.ui.PretendSources.run(lifecycleScope) } }
            "failed" -> { app.passbook.ui.PretendSources.upToDate(); app.passbook.ui.PretendSources.run(lifecycleScope, failWhileReading = true); app.passbook.ui.PretendSources.sync = { app.passbook.ui.PretendSources.run(lifecycleScope, failWhileReading = true) } }
            "approval" -> { app.passbook.ui.PretendSources.connected = true; SyncState.needsApproval.value = true }
            "run" -> { app.passbook.ui.PretendSources.upToDate(); app.passbook.ui.PretendSources.run(lifecycleScope); app.passbook.ui.PretendSources.sync = { app.passbook.ui.PretendSources.run(lifecycleScope) } }
        }
        // The recent-apps list shows a blank card for Passbook rather than a picture of the last page, lock on or off.
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        app.passbook.sync.SyncStart.load(this)
        app.passbook.sync.GmailAccounts.ask = ::addGmailAccount
        // Reading the key means a Keystore decrypt; only the Sources and Reader pages need the answer, so it does not hold up the first frame.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { val has = secrets.geminiKey != null; kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { hasKey = has } }
        setContent {
            val gmail by SyncState.gmail.collectAsState()
            val reader by SyncState.reader.collectAsState()
            val themeChoice by app.passbook.ui.Profile.theme.collectAsState()
            val dark = when (themeChoice) { "light" -> false; "dark" -> true; else -> androidx.compose.foundation.isSystemInDarkTheme() }
            // The status and navigation bar icons follow the theme, so they stay readable over either ground.
            androidx.compose.runtime.LaunchedEffect(dark) {
                val clear = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear), if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear))
            }
            val shut by app.passbook.ui.AppLock.shut.collectAsState()
            val lockOn by app.passbook.ui.Profile.lock.collectAsState()
            val unlock = { app.passbook.ui.AppLock.unlock(this) }
            // With the lock on, screenshots and screen recording are refused too. With it off they are allowed; the recent-apps picture
            // is blank either way from Android 13 (set in onCreate).
            androidx.compose.runtime.LaunchedEffect(lockOn) { if (lockOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
            androidx.compose.runtime.LaunchedEffect(shut) { if (shut) unlock() }
            // While locked the app's pages are taken out of the screen altogether, not just covered, so nothing reading the screen
            // (an accessibility service, the recent-apps picture) can see them. Where each page was is kept and comes back on unlock.
            val kept = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            PassbookTheme(dark = dark) {
                androidx.compose.foundation.layout.Box {
                if (!shut) kept.SaveableStateProvider("app") {
                AppRoot(dao, homeDao, billsDao, gmail, ::connectAndSync, reader, hasKey,
                    onSaveKey = { secrets.geminiKey = it; hasKey = secrets.geminiKey != null; app.passbook.ai.GeminiConsent.load(this@MainActivity); app.passbook.ask.AskSettings.refresh(this@MainActivity); SyncWork.now(this@MainActivity, fetch = false, again = true) },
                    onForgetKey = { secrets.geminiKey = null; hasKey = false; app.passbook.ai.GeminiConsent.load(this@MainActivity); app.passbook.ask.AskSettings.refresh(this@MainActivity) },
                    onReadAgain = { SyncWork.now(this@MainActivity, fetch = false, again = true) }, onPickCategory = ::pickCategory,
                    onDecide = { t, id, similar, name -> lifecycleScope.launch { (application as PassbookApp).db.withTransaction { dao.decide(t, id, similar, name) } } },
                    priceDao = priceDao, onRefreshPrices = { lifecycleScope.launch { app.passbook.prices.DailyPrices.refresh(applicationContext, (application as PassbookApp).statements.dao()); app.passbook.prices.Prices.refresh(priceDao, force = true) } },
                    // `--es open workflow` (or sources / invest / ledger) opens straight on that screen; used for previews and checks.
                    // A debuggable build also accepts the deeper pages, so each can be checked on its own.
                    start = intent?.getStringExtra("open")?.takeIf { it in setOf("sources", "invest", "ledger", "bills", "ask") || (debuggable && (it in setOf("workflow", "profile", "documents", "backup", "networth", "cards", "bills", "statements", "reader", "senders", "review", "payees", "budget", "health", "recurring", "goals", "tax", "owed", "search", "tags", "flow/this", "breakdown/this", "add-bill", "accounts", "orbs", "motion", "synclab", "settings", "profile/more", "categories", "routines") || Regex("(account|card|txn|bill|manual|proof)/-?\\d+").matches(it))) } ?: Tab.Home.route)
                }
                if (shut) app.passbook.ui.LockCover(unlock)
                }
            }
        }
        // Demo data for an empty app; otherwise catch up on anything fetched but not yet read. Once for each time the app is
        // opened, not for each time this screen is built: see CatchUp.
        if (own.catchUp.opened(restored = savedInstanceState != null)) own.longLived.launch { own.settleData(); own.catchUpNow() }
    }

    /** The button in Sources. Asks Google here, because only a screen can show its approval prompt; the work itself runs in the background. */
    private fun connectAndSync() {
        // Real mail never goes into the sample database: connecting from sample data first returns to the real, empty ledger.
        if ((application as PassbookApp).demo) { (application as PassbookApp).restartWithDemo(false); return }
        SyncState.gmail.value = GmailStatus.Connecting
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(Gmail.SCOPE))).build()
        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { r ->
                val pending = r.pendingIntent
                when {
                    r.hasResolution() && pending != null -> consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                    r.accessToken != null -> SyncWork.now(this, fetch = true)
                    else -> SyncState.gmail.value = GmailStatus.Failed("Google gave no access token.", "Try again.")
                }
            }
            .addOnFailureListener { e -> SyncState.gmail.value = failure(e) }
    }

    private fun pickCategory(t: app.passbook.data.TxnRow, categoryId: Long) {
        lifecycleScope.launch {
            (application as PassbookApp).db.withTransaction { dao.decide(t, categoryId) }
        }
    }

    private fun failure(e: Exception): GmailStatus {
        val code = (e as? ApiException)?.statusCode
        return if (code == 10) GmailStatus.Failed("Google sign-in is not set up for this app yet (code 10).", "The app's package and signing fingerprint must be registered in Google Cloud.")
        else GmailStatus.Failed("Google sign-in didn't finish${code?.let { " (code $it)" } ?: ""}.", e.message ?: "")
    }
}

@Composable
fun AppRoot(
    dao: PassbookDao, homeDao: app.passbook.data.HomeDao, billsDao: app.passbook.bills.BillsDao, gmail: GmailStatus, onSync: () -> Unit, reader: Pipeline.Status, hasKey: Boolean,
    onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit, onPickCategory: (app.passbook.data.TxnRow, Long) -> Unit,
    onDecide: (app.passbook.data.TxnRow, Long, Boolean, String?) -> Unit = { t, id, _, _ -> onPickCategory(t, id) },
    priceDao: app.passbook.prices.PriceDao, onRefreshPrices: () -> Unit, start: String = Tab.Home.route,
) {
    val nav = rememberNavController()
    // The owner's own categories ([app.passbook.data.Categories]) are read before the first page is drawn, so no figure is ever shown
    // with a subcategory outside its parent; then the ledger's Category table is checked to hold exactly them.
    val rootContext = androidx.compose.ui.platform.LocalContext.current
    // The developer's preview of a sync, with made-up figures: only a debuggable build has the page at all.
    val previewAllowed = remember(rootContext) { app.passbook.ui.workflow.WorkflowPreview.allowed(rootContext.applicationInfo.flags) }
    remember { app.passbook.data.Categories.load(rootContext) }
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.passbook.data.CategoryActions.ensure(rootContext, (rootContext.applicationContext as PassbookApp).db) } }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val c = LocalPb.current

    // Until a real source is connected, an empty database is filled with generated data.

    // The status pill above the bar hides while a page is being scrolled into and returns on the way back up.
    var pillShown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    val watchScroll = androidx.compose.runtime.remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (available.y < -6f) pillShown = false else if (available.y > 6f) pillShown = true
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    LaunchedEffect(route) { pillShown = true }

    // The bar, a page's link to a tab, and opening a page all go through TabNav, so Back agrees with how the page was reached.
    val tabs = remember(nav) { app.passbook.ui.TabNav(nav) }
    // A route that is a tab (Search's "Investments", a link with "bills") opens as a link to a tab does, never as a page over one.
    fun go(to: String) { Tab.of(to)?.let { tabs.jump(it) } ?: tabs.go(to) }
    // Back from a page. A page the app was opened straight onto (a launcher shortcut, a notification, a debug start) has nothing
    // under it, and Back did nothing there: it goes Home instead, in place of the page, so a second Back leaves the app.
    fun back() { if (!nav.popBackStack()) nav.navigate(Tab.Home.page) { popUpTo(nav.graph.id) { inclusive = true } } }
    // The phone's own Back on such a page did the same as before: it closed the app from a page reached straight from a
    // notification or shortcut. On a page (not a tab) with nothing under it, it goes Home too. A tab the app started on keeps
    // the usual rule: Back from there leaves.
    androidx.activity.compose.BackHandler(enabled = entry != null && nav.previousBackStackEntry == null && Tab.of(route) == null && route != null) { back() }
    // The avatar at the top-left of every tab opens these; a page opened from a tab goes back to that tab.
    val profileNav = remember { app.passbook.ui.ProfileNav(profile = { go("profile") }, settings = { go("settings") }) }

    Box(Modifier.fillMaxSize().nestedScroll(watchScroll)) {
        // Tabs are peers, so one fades through to the next with the faintest growth. Everything else is a step deeper along one axis:
        // the new page comes in from the trailing edge a short way while the old one drifts a little the other way and fades, and
        // going back plays the same move in reverse, scrubbed by the back gesture. Short distances keep it quick and calm; the slides
        // are springs, so a page tapped away mid-move turns round without a jump.
        fun isTab(route: String?) = Tab.of(route) != null
        val fadeIn = androidx.compose.animation.core.tween<Float>(app.passbook.ui.PbMotion.pageIn, easing = app.passbook.ui.PbMotion.standard)
        val fadeOut = androidx.compose.animation.core.tween<Float>(app.passbook.ui.PbMotion.pageOut, easing = androidx.compose.animation.core.LinearEasing)
        val slide = app.passbook.ui.PbMotion.spatial<androidx.compose.ui.unit.IntOffset>()
        androidx.compose.animation.SharedTransitionLayout {
        androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalShared provides this, app.passbook.ui.LocalProfileNav provides profileNav) {
        // Every page gets its own transition scope, so a payment's logo can travel from whichever list it was tapped in (Home, an
        // account, Review, Search, a category) into its page, not only from Transactions.
        fun androidx.navigation.NavGraphBuilder.page(
            route: String, arguments: List<androidx.navigation.NamedNavArgument> = emptyList(),
            content: @androidx.compose.runtime.Composable androidx.compose.animation.AnimatedContentScope.(androidx.navigation.NavBackStackEntry) -> Unit,
        ) = composable(route, arguments) { e -> androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalPageScope provides this) { content(e) } }
        NavHost(nav, startDestination = if (start == "ask") Tab.Home.route else Tab.of(start)?.page ?: start,
            enterTransition = {
                if (isTab(targetState.destination.route) && isTab(initialState.destination.route)) androidx.compose.animation.fadeIn(fadeIn) + androidx.compose.animation.scaleIn(app.passbook.ui.PbMotion.spatial(), initialScale = 0.985f)
                else androidx.compose.animation.fadeIn(fadeIn) + androidx.compose.animation.slideInHorizontally(slide) { it / 8 }
            },
            exitTransition = {
                if (isTab(targetState.destination.route) && isTab(initialState.destination.route)) androidx.compose.animation.fadeOut(fadeOut)
                else androidx.compose.animation.fadeOut(fadeOut) + androidx.compose.animation.slideOutHorizontally(slide) { -it / 16 }
            },
            popEnterTransition = {
                if (isTab(targetState.destination.route) && isTab(initialState.destination.route)) androidx.compose.animation.fadeIn(fadeIn)
                else androidx.compose.animation.fadeIn(fadeIn) + androidx.compose.animation.slideInHorizontally(slide) { -it / 16 }
            },
            popExitTransition = {
                if (isTab(initialState.destination.route)) androidx.compose.animation.fadeOut(fadeOut)
                else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(app.passbook.ui.PbMotion.pageIn - 60, easing = app.passbook.ui.PbMotion.standard)) + androidx.compose.animation.slideOutHorizontally(slide) { it / 8 }
            },
        ) {
            page(Tab.Home.route) {
                HomeScreen(dao, homeDao, openBreakdown = { p -> go("breakdown/$p") }, openLedger = { go("review") }, openBills = { tabs.jump(Tab.Bills) }, openBudget = { go("budget") }, open = { go(it) },
                    billsDao = billsDao, openFlow = { p -> go("flow/$p") }, openAccount = { go("account/$it") }, openCards = { go("cards") }, openNetWorth = { go("networth") }, openProfile = { go("profile") },
                    openInvest = { tabs.jump(Tab.Invest) }, openSources = { go(app.passbook.ui.SourcesRoute.ROUTE) }, openCoverage = { go(app.passbook.ui.SourcesRoute.at("coverage")) }, onAdd = { go("manual/0") }, onSync = onSync)
            }
            page("profile") {
                app.passbook.ui.ProfileScreen(dao, billsDao, open = { go(it) }, onClose = { back() }, openInvest = { tabs.jump(Tab.Invest) },
                    openCards = { go("cards") }, openBills = { tabs.jump(Tab.Bills) }, openSettings = { go("settings") }, openDocuments = { go("documents") })
            }
            page("profile/more") {
                app.passbook.ui.ProfileScreen(dao, billsDao, open = { go(it) }, onClose = { back() }, openInvest = { tabs.jump(Tab.Invest) },
                    openCards = { go("cards") }, openBills = { tabs.jump(Tab.Bills) }, openSettings = { go("settings") }, openDocuments = { go("documents") }, more = true)
            }
            page("settings") {
                app.passbook.ui.SettingsScreen(dao, onBack = { back() }, openSources = { go(app.passbook.ui.SourcesRoute.ROUTE) }, openBackup = { go("backup") }, openPreview = { if (previewAllowed) go("workflow") },
                    openReader = { go("reader") })
            }
            page("review") {
                // Filed and put back through Decisions, as on a transaction's own page: one at a time, each in one database
                // transaction, on a scope that outlives the page, with an undo that waits for the change it undoes.
                val db = (rootContext.applicationContext as PassbookApp).db
                app.passbook.ui.ReviewScreen(dao, onBack = { back() },
                    file = { t, id, all, name -> app.passbook.data.Decisions.scope.async { app.passbook.data.Decisions.change(db, t, id, all, name) } },
                    undo = { change -> app.passbook.data.Decisions.scope.async { app.passbook.data.Decisions.undo(db, change) } },
                    openTxn = { go("txn/$it") }, openPayees = { go("payees") },
                    openList = { app.passbook.ui.LedgerRequest.open(app.passbook.ui.LedgerFilter.Attention); tabs.jump(Tab.Ledger) })
            }
            page("health") { app.passbook.ui.HealthScreen(dao, onBack = { back() }, openTxn = { go("txn/$it") }, openAccount = { go("account/$it") },
                openNotCounted = { app.passbook.ui.LedgerRequest.open(app.passbook.ui.LedgerFilter.NotCounted); tabs.jump(Tab.Ledger) }) }
            page("categories") { app.passbook.ui.CategoriesScreen(dao, homeDao, onBack = { back() }, openCategory = { go("category/this/$it") }) }
            page("tags") { app.passbook.ui.TagsScreen(dao, onBack = { back() }, open = { go(it) }) }
            page("tag/{name}") { e -> app.passbook.ui.TagScreen(dao, e.arguments?.getString("name").orEmpty(), onBack = { back() }, openTxn = { go("txn/$it") }, open = { go(it) }) }
            page("tagmore/{name}?from={from}", arguments = listOf(navArgument("from") { type = NavType.LongType; defaultValue = 0L })) { e ->
                app.passbook.ui.TagSuggestScreen(dao, e.arguments?.getString("name").orEmpty(), e.arguments?.getLong("from")?.takeIf { it != 0L }, onBack = { back() }, openTxn = { go("txn/$it") })
            }
            page("search") { app.passbook.ui.SearchScreen(dao, onBack = { back() }, open = { go(it) }) }
            page("ask?q={q}", arguments = listOf(navArgument("q") { defaultValue = "" })) { e -> app.passbook.ui.AskScreen(dao, onBack = { back() }, open = { go(it) }, initial = e.arguments?.getString("q").orEmpty()) }
            page("recurring") { app.passbook.ui.RecurringScreen(dao, onBack = { back() }, openBill = { go("bill/$it") }) }
            page("goals") { app.passbook.ui.GoalsScreen(dao, onBack = { back() }) }
            page("tax") { app.passbook.ui.TaxScreen(dao, onBack = { back() }) }
            page("owed") { app.passbook.ui.OwedScreen(dao, onBack = { back() }, openTxn = { go("txn/$it") }) }
            page("budget") { app.passbook.ui.BudgetScreen(homeDao, onBack = { back() }, dao = dao, open = { go(it) }) }
            page("routines") { app.passbook.ui.RoutinesScreen(dao, onBack = { back() }, openTxn = { go("txn/$it") }) }
            page("payees") { app.passbook.ui.PayeesScreen(dao, onBack = { back() }, onDecide = onDecide) }
            page("documents") { app.passbook.ui.DocumentsScreen(onBack = { back() }) }
            page("backup") { app.passbook.ui.BackupScreen(onBack = { back() }) }
            page("networth") {
                app.passbook.ui.NetWorthScreen(dao, onBack = { back() }, openAccount = { go("account/$it") }, openCards = { go("cards") },
                    openInvest = { tabs.jump(Tab.Invest) })
            }
            page("flow/{period}") { e -> app.passbook.ui.FlowScreen(homeDao, e.arguments?.getString("period") ?: "this", onBack = { back() }, openTxn = { go("txn/$it") }) }
            page("account/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.AccountScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { back() }, openTxn = { go("txn/$it") }, openProof = { go("proof/$it") })
            }
            page("accounts") { app.passbook.ui.AccountsScreen(dao, onBack = { back() }, openAccount = { go("account/$it") }) }
            page("cards") {
                app.passbook.ui.CardsScreen(dao, onBack = { back() }, openCard = { go("card/$it") })
            }
            page("card/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.CardDetailScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { back() }, openTxn = { go("txn/$it") })
            }
            page("breakdown/{period}") { e ->
                val period = e.arguments?.getString("period") ?: "this"
                BreakdownScreen(dao, homeDao, period, onBack = { back() }, openCategory = { id -> go("category/$period/${id ?: -1}") })
            }
            page("category/{period}/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments?.getLong("id") ?: -1L
                CategoryScreen(dao, homeDao, e.arguments?.getString("period") ?: "this", if (id == -1L) null else id, onBack = { back() }, openTxn = { go("txn/$it") },
                    openCategory = { go("category/${e.arguments?.getString("period") ?: "this"}/$it") })
            }
            page(Tab.Bills.route) { app.passbook.ui.BillsScreen(billsDao, onBack = null, openBill = { go("bill/$it") }, onAdd = { go("add-bill") }, openCards = { go("cards") }) }
            page("bill/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.BillDetailScreen(billsDao, e.arguments?.getLong("id") ?: 0L, onBack = { back() }, openTxn = { go("txn/$it") })
            }
            page(Tab.Ledger.route) { androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalPageScope provides this) { LedgerScreen(dao, openTxn = { go("txn/$it") }, onAdd = { go("manual/0") }) } }
            // 0 adds a new entry; any other id edits the entry typed in earlier.
            page("manual/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.ManualTransactionScreen(dao, e.arguments?.getLong("id")?.takeIf { it > 0 }, onBack = { back() },
                    // Saved: the form gives way to the payment's own page, which says so. An edit goes back to the page it came from;
                    // a new entry opens its page in the form's place, so Back from there does not return to a filled-in form.
                    onSaved = { txnId ->
                        app.passbook.ui.ManualSaved.mark(txnId)
                        if (nav.previousBackStackEntry?.destination?.route == "txn/{id}") nav.popBackStack()
                        else nav.navigate("txn/$txnId") { popUpTo("manual/{id}") { inclusive = true } }
                    },
                    // The entry is gone, so its own page has nothing to show: leave both the form and that page.
                    onDeleted = { nav.popBackStack(); if (nav.currentBackStackEntry?.destination?.route == "txn/{id}") nav.popBackStack() })
            }
            page("add-bill") { app.passbook.ui.ManualBillScreen(billsDao, onDone = { back() }) }
            page("txn/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalPageScope provides this) {
                    TransactionScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { back() }, onPickCategory = onPickCategory, onEdit = { go("manual/$it") }, open = { go(it) })
                }
            }
            page(Tab.Invest.route) { InvestmentsScreen(dao, priceDao, onRefreshPrices, openHolding = { go(app.passbook.ui.HoldingKey.route(it)) }) }
            // The key arrives already decoded by the navigation library; a second decode would spoil a fund name that holds a percent sign.
            page(app.passbook.ui.HoldingKey.ROUTE) { e ->
                app.passbook.ui.HoldingDetailScreen(dao, priceDao, e.arguments?.getString("key").orEmpty(), onBack = { back() }, openTxn = { go("txn/$it") })
            }
            // Sources can be asked to open at one of its parts: "reader" is the Email reader's row, in the block at the foot of the
            // page (keyed "settings" there). The page's own list does the scrolling; see Screen and LocalOpenAt.
            page(app.passbook.ui.SourcesRoute.PAGE, arguments = listOf(navArgument(Tab.SHOW) { defaultValue = "" })) { e ->
                val at = when (e.arguments?.getString(Tab.SHOW)) { "reader" -> "settings"; "coverage" -> "coverage-head"; else -> null }
                androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalOpenAt provides at) {
                    SourcesScreen(dao, gmail, onSync, reader, hasKey, onBack = { back() },
                        openStatements = { go("statements") }, openReader = { go("reader") }, openSenders = { go("senders") },
                        // The Transactions tile opens that tab over this page, so Back returns here (and to Settings under it).
                        openLedger = { tabs.jump(Tab.Ledger) },
                        openProof = { go("proof/$it") })
                }
            }
            page("statements") { app.passbook.ui.StatementsScreen(onBack = { back() }, openProof = { go("proof/-1") }) }
            // The statement proof page: every account (-1), or one account's statements.
            page("proof/{account}", arguments = listOf(navArgument("account") { type = NavType.LongType })) { e ->
                app.passbook.ui.ProofScreen(dao, e.arguments?.getLong("account") ?: -1L, onBack = { back() }, openTxn = { go("txn/$it") },
                    openStatements = { go("statements") }, openReader = { go("reader") })
            }
            page("reader") { app.passbook.ui.ReaderScreen(dao, reader, hasKey, onSaveKey, onForgetKey, onReadAgain, onBack = { back() }) }
            page("senders") { app.passbook.ui.SendersScreen(onBack = { back() }, openSender = { go("emails/" + android.net.Uri.encode(it)) }) }
            // A developer's page, with made-up figures: a build that is not debuggable has no such route.
            if (previewAllowed) page("workflow") { app.passbook.ui.workflow.WorkflowPreviewScreen(onBack = { back() }) }
            // The assistant orb's variants side by side: a debug build's page only (null, and so not registered, in perf and release).
            app.passbook.ui.orb.orbGallery?.let { gallery -> page("orbs") { gallery { back() } } }
            // Debug builds only (null elsewhere, so the route does not exist): motion is tried here before it reaches a money screen.
            app.passbook.ui.motion.motionPlayground?.let { playground -> page("motion") { playground { back() } } }
            app.passbook.ui.syncLab?.let { lab -> page("synclab") { lab { back() } } }
            page("emails/{sender}") { e -> EmailsScreen(e.arguments?.getString("sender").orEmpty(), onBack = { back() }) }
        }
        }
        }
        // The launcher's "Ask Passbook" shortcut opens Ask over Home, so going back lands on Home rather than leaving the app.
        LaunchedEffect(Unit) { if (start == "ask") nav.navigate("ask") }
        val onTab = Tab.of(route)
        if (onTab != null) {
            app.passbook.ui.BarScrim(Modifier.align(Alignment.BottomCenter))
            app.passbook.ui.SyncPill(pillShown, dao, onSync,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
            BottomBar(
                current = onTab.route,
                onSelect = { tabs.select(it) },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
                onAsk = { go("ask") },
            )
        }
        // Confirmations float here, above the bar on a tab and near the bottom edge elsewhere.
        app.passbook.ui.ToastHost(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = if (onTab != null) 96.dp else 24.dp))
        // Once, after a crash: the app says it closed, and where the details are.
        androidx.compose.runtime.LaunchedEffect(Unit) { if (app.passbook.ErrorLog.crashedLastTime()) app.passbook.ui.PbToast.show(app.passbook.ErrorLog.CRASH_NOTICE) }
    }
}

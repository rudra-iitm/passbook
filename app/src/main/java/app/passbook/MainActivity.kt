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

class PassbookApp : Application(), androidx.work.Configuration.Provider {
    /** WorkManager is set up on first use rather than by androidx.startup before onCreate (see the manifest), with default settings. */
    override val workManagerConfiguration: androidx.work.Configuration get() = androidx.work.Configuration.Builder().build()

    /**
     * Demo mode opens a separate database filled with generated data, leaving the real one untouched.
     * It is chosen at launch (`am start -n app.passbook/.MainActivity --ez demo true`) and lasts for the life of the process.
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

    /**
     * The launch flag's switch: to sample data, or with [on] false back to your own, if no database is open yet. Returns whether
     * sample data is now in use. The choice is written down as [restartWithDemo] writes it, so it outlives the process. Kept only
     * in memory, it was lost whenever the system closed the app: the next start, or a sync run on its own, was on the real ledger.
     */
    @Synchronized fun useDemo(on: Boolean = true): Boolean {
        if (!opened && demo != on) { demo = on; getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit().putBoolean("demo", on).commit(); loadOwnerAdditions() }
        return demo
    }

    /** The owner's own additions, from the files of the data now open ([app.passbook.data.OwnerPrefs]): read again when that changes. */
    fun loadOwnerAdditions() {
        app.passbook.ui.BudgetStore.load(this); app.passbook.ui.HeldValues.load(this)
        app.passbook.ui.TxnExtras.load(this); app.passbook.ui.GoalStore.load(this)
    }

    /**
     * Sample data is entered and left from inside the app: the choice is written down and the process restarted, so it starts on the
     * right pair of files. The real data is never touched by either move.
     */
    fun restartWithDemo(on: Boolean) {
        getSharedPreferences(APP_PREFS, MODE_PRIVATE).edit().putBoolean("demo", on).commit()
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
        app.passbook.ui.Profile.load(this)
        // Before any sync is scheduled: settles, once, whether statements go to Gemini cloud (see GeminiConsent.firstStatements).
        app.passbook.ai.GeminiConsent.load(this)
        app.passbook.ui.AppLock.onCreate()
        loadOwnerAdditions()
        app.passbook.sync.GmailAccounts.load(this)
        app.passbook.ui.DriftStore.load(this)
        // WorkManager builds itself (its database, its schedulers) on first use. Its first uses are here and in loadSyncState's queue
        // watcher, both off the main thread, since nothing on screen waits for them. Both jobs keep one already queued, so order is moot.
        Thread({ SyncWork.schedule(this); app.passbook.backup.DriveBackup.schedule(this) }, "schedule-work").start()
        // A backup brought down from Drive and left behind (the app was closed mid-restore) is not kept.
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

    override fun onStart() { super.onStart(); app.passbook.ui.AppLock.onStart() }
    override fun onStop() { super.onStop(); app.passbook.ui.AppLock.onStop() }
    override fun onDestroy() { app.passbook.sync.GmailAccounts.ask = null; super.onDestroy() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // The launch flag is a developer's tool (screenshots, checks). In a build that is not debuggable it is ignored, so no other app
        // can point Passbook at its sample files; there, sample data is entered only from the welcome page.
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        // `--ez demo true` enters sample data and stays there, as the welcome page's button does; `--ez demo false` (or Leave on Home) goes back.
        if (debuggable && intent?.hasExtra("demo") == true) (application as PassbookApp).useDemo(intent.getBooleanExtra("demo", false))
        // Also a developer's tool, and only on sample data: holds the sync's reported state at one stage so the real screens can be
        // looked at mid-sync. Nothing is fetched or read; the values exist only in memory and go when the app is closed.
        if (debuggable && intent?.getBooleanExtra("demo", false) == true) when (intent?.getStringExtra("pretend")) {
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
                    onSaveKey = { secrets.geminiKey = it; hasKey = secrets.geminiKey != null; SyncWork.now(this@MainActivity, fetch = false, again = true) },
                    onForgetKey = { secrets.geminiKey = null; hasKey = false },
                    onReadAgain = { SyncWork.now(this@MainActivity, fetch = false, again = true) }, onPickCategory = ::pickCategory,
                    onDecide = { t, id, similar, name -> lifecycleScope.launch { (application as PassbookApp).db.withTransaction { dao.decide(t, id, similar, name) } } },
                    priceDao = priceDao, onRefreshPrices = { lifecycleScope.launch { app.passbook.prices.Prices.refresh(priceDao, force = true) } },
                    // `--es open workflow` (or sources / invest / ledger) opens straight on that screen; used for previews and checks.
                    // A debuggable build also accepts the deeper pages, so each can be checked on its own.
                    start = intent?.getStringExtra("open")?.takeIf { it in setOf("workflow", "sources", "invest", "ledger", "ask") || (debuggable && (it in setOf("profile", "documents", "backup", "networth", "cards", "bills", "statements", "reader", "senders", "review", "payees", "budget", "health", "recurring", "goals", "tax", "owed", "search", "log", "tags", "flow/this", "breakdown/this", "add-bill", "accounts", "orbs") || Regex("(account|card|txn|bill|manual|proof)/-?\\d+").matches(it))) } ?: Tab.Home.route)
                }
                if (shut) app.passbook.ui.LockCover(unlock)
                }
            }
        }
        // Demo data for an empty app; otherwise catch up on anything fetched but not yet read.
        lifecycleScope.launch {
            // Seeded in one transaction: the screens see the demo ledger appear once, whole, and a launch cut short leaves nothing half written.
            // Generated data goes only into the sample database. The real one starts empty and holds nothing but what was read or typed in.
            if ((application as PassbookApp).demo) {
                val sdao = (application as PassbookApp).statements.dao()
                // The two sample files are written one after the other. A sample ledger left without its statements (the app was
                // closed between the two writes) is made again whole, so the sample never claims statements it does not have.
                val orphaned = dao.txnCount() > 0 && sdao.allDocs().isEmpty()
                val seeded = (application as PassbookApp).db.withTransaction {
                    if (orphaned) { dao.clearRecords(); dao.clearTxns(); dao.clearAccounts(); dao.clearCategories(); dao.clearFundBuys() }
                    FakeData.seedIfEmpty(dao)
                }
                // The sample statements live in the sample statements file, written once the ledger they describe is in place.
                if (seeded.isNotEmpty() && sdao.allDocs().isEmpty()) seeded.forEach { (doc, rows) -> sdao.saveReading(doc, rows) }
            }
            // Earlier versions put generated rows into the real database of an install that had no mail yet. They are taken out
            // once, by their own markers, leaving anything typed in by hand; such an install then sees the welcome page.
            else if (dao.emailCountNow() == 0) (application as PassbookApp).db.let { db ->
                db.withTransaction {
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
            if (dao.emailCountNow() > 0) SyncWork.now(this@MainActivity, fetch = false)
            // Fund prices are otherwise fetched only after a sync; this keeps Investments from opening on "not checked yet". A no-op when checked recently.
            app.passbook.prices.Prices.refresh(priceDao)
        }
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
        else GmailStatus.Failed("Google sign-in failed${code?.let { " (code $it)" } ?: ""}.", e.message ?: "")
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

    // Opens a page from the page that is on screen. A second tap that lands while the first page is still opening comes from
    // an entry that is no longer resumed and is dropped, so a quick double tap cannot stack the same page twice.
    fun go(to: String) { if (nav.currentBackStackEntry?.lifecycle?.currentState == androidx.lifecycle.Lifecycle.State.RESUMED) nav.navigate(to) }

    // Jumps from a page to a tab. The pages pushed over the tab they were opened from (Profile can now be opened from any tab) are
    // popped first and not saved: saved, they became that tab's state and came back (a Profile page with no bars) the next time the
    // tab was tapped. The tab underneath keeps its own state, saved as the bottom bar saves it, and the tab jumped to has its saved
    // state restored as usual unless [restore] is false. The bottom bar does not use this: it is shown only on a tab, where nothing is pushed.
    fun toTab(t: Tab, restore: Boolean = true) {
        // currentBackStack is marked for the navigation library's own use, but it is the only public view of the whole stack in
        // navigation 2.8; the tab beneath pushed pages cannot be found from the visible entries alone. Recheck on upgrading navigation.
        @android.annotation.SuppressLint("RestrictedApi")
        val under = app.passbook.ui.tabUnder(nav.currentBackStack.value.map { it.destination.route })
        if (t == under && !restore) {
            // A fresh copy of the tab underneath, for a request it reads as it opens.
            nav.popBackStack(Tab.Home.route, inclusive = false, saveState = false)
            if (t != Tab.Home) nav.navigate(t.route) { popUpTo(Tab.Home.route) { saveState = false }; launchSingleTop = true; restoreState = false }
            return
        }
        nav.popBackStack(under.route, inclusive = false, saveState = false)
        if (t == under) return
        nav.navigate(t.route) { popUpTo(Tab.Home.route) { saveState = true }; launchSingleTop = true; restoreState = restore }
    }
    // The avatar at the top-left of every tab opens these; a page opened from a tab goes back to that tab.
    val profileNav = remember { app.passbook.ui.ProfileNav(profile = { go("profile") }, settings = { go("settings") }) }

    Box(Modifier.fillMaxSize().nestedScroll(watchScroll)) {
        // Tabs are peers, so one fades through to the next. Everything else is a step deeper: it slides in a short way from the
        // trailing edge while fading, and going back plays the same move in reverse. Short distances keep it quick and calm.
        val tabs = remember { Tab.entries.map { it.route }.toSet() }
        val fade = androidx.compose.animation.core.tween<Float>(220, easing = app.passbook.ui.PbMotion.standard)
        val slide = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntOffset>(320, easing = app.passbook.ui.PbMotion.standard)
        androidx.compose.animation.SharedTransitionLayout {
        androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalShared provides this, app.passbook.ui.LocalProfileNav provides profileNav) {
        NavHost(nav, startDestination = if (start == "ask") Tab.Home.route else start,
            enterTransition = {
                if (targetState.destination.route in tabs && initialState.destination.route in tabs) androidx.compose.animation.fadeIn(fade) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(220, easing = app.passbook.ui.PbMotion.standard), initialScale = 0.985f)
                else androidx.compose.animation.fadeIn(fade) + androidx.compose.animation.slideInHorizontally(slide) { it / 8 }
            },
            exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) },
            popEnterTransition = { androidx.compose.animation.fadeIn(fade) },
            popExitTransition = {
                if (initialState.destination.route in tabs) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) + androidx.compose.animation.slideOutHorizontally(slide) { it / 8 }
            },
        ) {
            composable(Tab.Home.route) {
                HomeScreen(dao, homeDao, openBreakdown = { p -> go("breakdown/$p") }, openLedger = { go("review") }, openBills = { go("bills") }, openBudget = { go("budget") }, open = { go(it) },
                    billsDao = billsDao, openFlow = { p -> go("flow/$p") }, openAccount = { go("account/$it") }, openCards = { go("cards") }, openNetWorth = { go("networth") }, openProfile = { go("profile") },
                    openInvest = { toTab(Tab.Invest) }, openSources = { toTab(Tab.Sources) }, onAdd = { go("manual/0") })
            }
            composable("profile") {
                app.passbook.ui.ProfileScreen(dao, billsDao, open = { go(it) }, onClose = { nav.popBackStack() }, openInvest = { toTab(Tab.Invest) },
                    openCards = { go("cards") }, openBills = { go("bills") }, openSettings = { go("settings") }, openDocuments = { go("documents") })
            }
            composable("settings") {
                app.passbook.ui.SettingsScreen(dao, onBack = { nav.popBackStack() }, openSources = { toTab(Tab.Sources) }, openBackup = { go("backup") }, openPreview = { go("workflow") })
            }
            composable("review") {
                // Filed and put back through Decisions, as on a transaction's own page: one at a time, each in one database
                // transaction, on a scope that outlives the page, with an undo that waits for the change it undoes.
                val db = (rootContext.applicationContext as PassbookApp).db
                app.passbook.ui.ReviewScreen(dao, onBack = { nav.popBackStack() },
                    file = { t, id, all, name -> app.passbook.data.Decisions.scope.async { app.passbook.data.Decisions.change(db, t, id, all, name) } },
                    undo = { change -> app.passbook.data.Decisions.scope.async { app.passbook.data.Decisions.undo(db, change); change.await() } },
                    openTxn = { go("txn/$it") }, openPayees = { go("payees") },
                    openList = { app.passbook.ui.LedgerRequest.open(app.passbook.ui.LedgerFilter.Attention); toTab(Tab.Ledger, restore = false) })
            }
            composable("health") { app.passbook.ui.HealthScreen(dao, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }, openAccount = { go("account/$it") },
                openNotCounted = { app.passbook.ui.LedgerRequest.open(app.passbook.ui.LedgerFilter.NotCounted); toTab(Tab.Ledger, restore = false) }) }
            composable("log") { app.passbook.ui.LogScreen(onBack = { nav.popBackStack() }) }
            composable("categories") { app.passbook.ui.CategoriesScreen(dao, homeDao, onBack = { nav.popBackStack() }, openCategory = { go("category/this/$it") }) }
            composable("tags") { app.passbook.ui.TagsScreen(dao, onBack = { nav.popBackStack() }, open = { go(it) }) }
            composable("tag/{name}") { e -> app.passbook.ui.TagScreen(dao, android.net.Uri.decode(e.arguments?.getString("name").orEmpty()), onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }, open = { go(it) }) }
            composable("tagmore/{name}?from={from}", arguments = listOf(navArgument("from") { type = NavType.LongType; defaultValue = 0L })) { e ->
                app.passbook.ui.TagSuggestScreen(dao, android.net.Uri.decode(e.arguments?.getString("name").orEmpty()), e.arguments?.getLong("from")?.takeIf { it != 0L }, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") })
            }
            composable("search") { app.passbook.ui.SearchScreen(dao, onBack = { nav.popBackStack() }, open = { go(it) }) }
            composable("ask?q={q}", arguments = listOf(navArgument("q") { defaultValue = "" })) { e -> app.passbook.ui.AskScreen(dao, onBack = { nav.popBackStack() }, open = { go(it) }, initial = e.arguments?.getString("q").orEmpty()) }
            composable("recurring") { app.passbook.ui.RecurringScreen(dao, onBack = { nav.popBackStack() }) }
            composable("goals") { app.passbook.ui.GoalsScreen(dao, onBack = { nav.popBackStack() }) }
            composable("tax") { app.passbook.ui.TaxScreen(dao, onBack = { nav.popBackStack() }) }
            composable("owed") { app.passbook.ui.OwedScreen(dao, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }) }
            composable("budget") { app.passbook.ui.BudgetScreen(homeDao, onBack = { nav.popBackStack() }, dao = dao, open = { go(it) }) }
            composable("routines") { app.passbook.ui.RoutinesScreen(dao, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }) }
            composable("payees") { app.passbook.ui.PayeesScreen(dao, onBack = { nav.popBackStack() }, onDecide = onDecide) }
            composable("documents") { app.passbook.ui.DocumentsScreen(onBack = { nav.popBackStack() }) }
            composable("backup") { app.passbook.ui.BackupScreen(onBack = { nav.popBackStack() }) }
            composable("networth") {
                app.passbook.ui.NetWorthScreen(dao, onBack = { nav.popBackStack() }, openAccount = { go("account/$it") }, openCards = { go("cards") },
                    openInvest = { toTab(Tab.Invest) })
            }
            composable("flow/{period}") { e -> app.passbook.ui.FlowScreen(homeDao, e.arguments?.getString("period") ?: "this", onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }) }
            composable("account/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.AccountScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") }, openProof = { go("proof/$it") })
            }
            composable("accounts") { app.passbook.ui.AccountsScreen(dao, onBack = { nav.popBackStack() }, openAccount = { go("account/$it") }) }
            composable("cards") {
                app.passbook.ui.CardsScreen(dao, onBack = { nav.popBackStack() }, openCard = { go("card/$it") })
            }
            composable("card/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.CardDetailScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") })
            }
            composable("breakdown/{period}") { e ->
                val period = e.arguments?.getString("period") ?: "this"
                BreakdownScreen(dao, homeDao, period, onBack = { nav.popBackStack() }, openCategory = { id -> go("category/$period/${id ?: -1}") })
            }
            composable("category/{period}/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                val id = e.arguments?.getLong("id") ?: -1L
                CategoryScreen(dao, homeDao, e.arguments?.getString("period") ?: "this", if (id == -1L) null else id, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") },
                    openCategory = { go("category/${e.arguments?.getString("period") ?: "this"}/$it") })
            }
            composable("bills") { app.passbook.ui.BillsScreen(billsDao, onBack = { nav.popBackStack() }, openBill = { go("bill/$it") }, onAdd = { go("add-bill") }) }
            composable("bill/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.BillDetailScreen(billsDao, e.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") })
            }
            composable(Tab.Ledger.route) { androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalPageScope provides this) { LedgerScreen(dao, openTxn = { go("txn/$it") }, onAdd = { go("manual/0") }) } }
            // 0 adds a new entry; any other id edits the entry typed in earlier.
            composable("manual/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                app.passbook.ui.ManualTransactionScreen(dao, e.arguments?.getLong("id")?.takeIf { it > 0 }, onDone = { nav.popBackStack() },
                    // The entry is gone, so its own page has nothing to show: leave both the form and that page.
                    onDeleted = { nav.popBackStack(); if (nav.currentBackStackEntry?.destination?.route == "txn/{id}") nav.popBackStack() })
            }
            composable("add-bill") { app.passbook.ui.ManualBillScreen(billsDao, onDone = { nav.popBackStack() }) }
            composable("txn/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
                androidx.compose.runtime.CompositionLocalProvider(app.passbook.ui.LocalPageScope provides this) {
                    TransactionScreen(dao, e.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() }, onPickCategory = onPickCategory, onEdit = { go("manual/$it") }, open = { go(it) })
                }
            }
            composable(Tab.Invest.route) { InvestmentsScreen(dao, priceDao, onRefreshPrices, openHolding = { go(app.passbook.ui.HoldingKey.route(it)) }) }
            // The key arrives already decoded by the navigation library; a second decode would spoil a fund name that holds a percent sign.
            composable(app.passbook.ui.HoldingKey.ROUTE) { e ->
                app.passbook.ui.HoldingDetailScreen(dao, priceDao, e.arguments?.getString("key").orEmpty(), onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") })
            }
            composable(Tab.Sources.route) { SourcesScreen(dao, gmail, onSync, reader, hasKey,
                openStatements = { go("statements") }, openReader = { go("reader") }, openSenders = { go("senders") },
                // The Transactions tile moves to that tab exactly as the bar below would.
                openLedger = { nav.navigate(Tab.Ledger.route) { popUpTo(Tab.Home.route) { saveState = true }; launchSingleTop = true; restoreState = true } },
                openProof = { go("proof/$it") }) }
            composable("statements") { app.passbook.ui.StatementsScreen(onBack = { nav.popBackStack() }, openProof = { go("proof/-1") }) }
            // The statement proof page: every account (-1), or one account's statements.
            composable("proof/{account}", arguments = listOf(navArgument("account") { type = NavType.LongType })) { e ->
                app.passbook.ui.ProofScreen(dao, e.arguments?.getLong("account") ?: -1L, onBack = { nav.popBackStack() }, openTxn = { go("txn/$it") },
                    openStatements = { go("statements") }, openReader = { go("reader") })
            }
            composable("reader") { app.passbook.ui.ReaderScreen(dao, reader, hasKey, onSaveKey, onForgetKey, onReadAgain, onBack = { nav.popBackStack() }) }
            composable("senders") { app.passbook.ui.SendersScreen(onBack = { nav.popBackStack() }, openSender = { go("emails/" + android.net.Uri.encode(it)) }) }
            composable("workflow") { app.passbook.ui.workflow.WorkflowPreviewScreen(onBack = { if (!nav.popBackStack()) nav.navigate(Tab.Sources.route) }) }
            // The assistant orb's variants side by side: a debug build's page only (null, and so not registered, in perf and release).
            app.passbook.ui.orb.orbGallery?.let { gallery -> composable("orbs") { gallery { if (!nav.popBackStack()) nav.navigate(Tab.Home.route) } } }
            composable("emails/{sender}") { e -> EmailsScreen(e.arguments?.getString("sender").orEmpty(), onBack = { nav.popBackStack() }) }
        }
        }
        }
        // The launcher's "Ask Passbook" shortcut opens Ask over Home, so going back lands on Home rather than leaving the app.
        LaunchedEffect(Unit) { if (start == "ask") nav.navigate("ask") }
        if (Tab.entries.any { it.route == route }) {
            app.passbook.ui.BarScrim(Modifier.align(Alignment.BottomCenter))
            app.passbook.ui.SyncPill(pillShown && route != Tab.Sources.route, dao, onSync,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
            BottomBar(
                current = route,
                onSelect = { tab ->
                    nav.navigate(tab.route) {
                        popUpTo(Tab.Home.route) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
                onAsk = { go("ask") },
            )
        }
    }
}

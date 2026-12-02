package app.passbook.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.Secrets
import app.passbook.bills.Bill
import app.passbook.bills.BillsDao
import app.passbook.data.PassbookDao
import app.passbook.statements.StatementDoc
import app.passbook.sync.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The one thing the app keeps about its owner: the name to show. Stored in preferences on this phone only. */
object Profile {
    private const val PREFS = "passbook-profile"
    val name = MutableStateFlow("")
    /** "system", "light" or "dark". Follows the phone until the owner picks one. */
    val theme = MutableStateFlow("system")
    /** Whether opening the app asks for the phone's fingerprint, face or screen lock ([AppLock]). */
    val lock = MutableStateFlow(false)
    /** Whether merchant logos are fetched from the internet. Off: every merchant shows its initials and nothing is asked of any server. */
    val webLogos = MutableStateFlow(false)
    /** Whether the first-run guide on Home has been dismissed. */
    val guided = MutableStateFlow(true)
    fun setGuided(context: Context, done: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("guided", done).apply(); guided.value = done }
    fun setLock(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("lock", on).apply(); lock.value = on; PassbookWidget.refresh(context) }
    fun setWebLogos(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("webLogos", on).apply(); webLogos.value = on }
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Decided once and written down. Called as the app starts, before the ledger is opened: a ledger file already there means an install from before.
        if (!p.contains("webLogos")) p.edit().putBoolean("webLogos", firstWebLogos(context.getDatabasePath("passbook.db").exists())).commit()
        name.value = p.getString("name", "").orEmpty()
        theme.value = p.getString("theme", "system").takeIf { it in setOf("system", "light", "dark") } ?: "system"
        lock.value = p.getBoolean("lock", false); webLogos.value = p.getBoolean("webLogos", false); guided.value = p.getBoolean("guided", false)
    }
    fun setTheme(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("theme", value).apply()
        theme.value = value
    }
    fun setName(context: Context, value: String) {
        val v = value.trim().take(40)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("name", v).apply()
        name.value = v
    }
    /** Logos from the web start off on a new install, since each one asks a Google server about a merchant; an install that already had them keeps them. */
    fun firstWebLogos(existingInstall: Boolean): Boolean = existingInstall
    fun initials(name: String): String = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }
}

/** The owner's mark: initials once a name is set, a person outline until then. With [onClick] it is a button. */
@Composable
fun Avatar(modifier: Modifier = Modifier, size: Dp = 40.dp, onClick: (() -> Unit)? = null) {
    val c = LocalPb.current
    val name by Profile.name.collectAsStateWithLifecycle()
    val letters = Profile.initials(name)
    Box(
        modifier.size(size).clip(CircleShape).background(c.surfaceRaised)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics { contentDescription = if (onClick != null) "Profile" else "Your profile picture" },
        contentAlignment = Alignment.Center,
    ) {
        if (letters.isEmpty()) LineIcon(Glyph.Person, c.ink, size * 0.55f)
        else T(letters, PbType.bodyStrong.copy(fontSize = (size.value * 0.36f).sp, fontWeight = FontWeight.SemiBold), c.ink)
    }
}

/** The institution in an account name, without "Card" or "Account" after it. */

/**
 * The profile page, opened from the avatar on Home: who you are, the places you would go to change how the app is fed,
 * a grid counting what it holds for you, and how complete the ledger is. The gear opens the few settings there are.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    dao: PassbookDao, billsDao: BillsDao, open: (String) -> Unit = {}, onClose: () -> Unit, openSources: () -> Unit, openInvest: () -> Unit, openLedger: () -> Unit,
    openCards: () -> Unit, openNetWorth: () -> Unit, openBills: () -> Unit, openPreview: () -> Unit, openBackup: () -> Unit = {}, openDocuments: () -> Unit = {},
) {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val name by Profile.name.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val emails by androidx.compose.runtime.remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(0)
    val buys by androidx.compose.runtime.remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val held by remember(host) { host.statements.dao().latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val bills by androidx.compose.runtime.remember(billsDao) { billsDao.bills() }.collectAsStateWithLifecycle(emptyList())
    val lastSync by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val hasKey = remember { Secrets(context).geminiKey != null }
    var sheet by remember { mutableStateOf<String?>(null) }   // "name", "look" or "data"
    // Read each time the page is shown, so it is right on the way back from the Backup page.
    val backupAt = listOfNotNull(app.passbook.backup.BackupRunner.lastBackupAt(context), app.passbook.backup.DriveBackup.lastAt(context)).maxOrNull()
    val documentCount by remember { (context.applicationContext as app.passbook.PassbookApp).db.documentDao().count() }.collectAsStateWithLifecycle(0)

    val theme by Profile.theme.collectAsStateWithLifecycle()
    val lockOn by Profile.lock.collectAsStateWithLifecycle()
    // Large payments, budget warnings, payments due and a failing sync. Off until switched on; Android asks its own permission once.
    var noticesOn by remember { mutableStateOf(app.passbook.sync.Notices.enabled(context) && app.passbook.sync.Notices.allowed(context)) }
    val askNotices = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        app.passbook.sync.Notices.setEnabled(context, granted); noticesOn = granted
    }
    val logosOn by Profile.webLogos.collectAsStateWithLifecycle()
    val banks = accounts.filter { it.kind == "bank" }
    val cards = accounts.filter { it.kind == "card" }
    val fundCount = if (held.isNotEmpty()) held.size else buys.map { it.scheme }.distinct().size
    val connected = emails > 0
    val total = rows.size.toFloat()
    fun pct(n: Int) = if (rows.isEmpty()) "—" else "${(n / total * 100).toInt()}%"

    // After the settings pages of finance apps on Mobbin (Plata Card, Ubank, Monarch): picture and name centred, then short
    // one-line rows in small labelled groups, each with its current value at the trailing edge.
    Screen(c.toneNeutral, "", root = false, onBack = onClose) {
        item(key = "me") {
            Column(Modifier.fillMaxWidth().padding(bottom = PbSpace.s3), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(size = 88.dp, onClick = { sheet = "name" })
                Gap(PbSpace.s3)
                T(name.ifBlank { "Add your name" }, PbType.title, if (name.isBlank()) c.accent else c.ink, Modifier.androidxMinTouch().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.sm)).clickable(role = Role.Button, onClickLabel = "Edit name") { sheet = "name" }.padding(horizontal = PbSpace.s2), maxLines = 1)
                T(if (rows.isEmpty()) "Kept on this phone" else "${rows.size} transactions · kept on this phone", PbType.caption, c.inkMuted, Modifier.padding(top = 2.dp))
            }
        }
        group("Your money") {
            SettingRow(Glyph.Bank, "Accounts", banks.size.toString(), { open("accounts") }, extra = { banks.map { it.name }.distinctBy { Brands.bank(it)?.name ?: it }.take(3).forEach { Logo(Brands.bank(it), it, size = 24.dp) } })
            SettingRow(Glyph.CardIcon, "Cards", cards.size.toString(), openCards, extra = { cards.map { it.name }.distinctBy { Brands.bank(it)?.name ?: it }.take(3).forEach { Logo(Brands.bank(it), it, size = 24.dp) } })
            SettingRow(Glyph.Chart, "Investments", if (fundCount == 1) "1 fund" else "$fundCount funds", openInvest)
            SettingRow(Glyph.Receipt, "Bills", bills.count { it.status == Bill.ACTIVE }.let { if (it == 0) "None tracked" else "$it tracked" }, openBills, last = true)
        }
        group("Where it comes from") {
            SettingRow(Glyph.Mail, "Gmail", if (connected) "Connected" else "Not connected", openSources, valueColor = if (connected) c.gain else c.stale)
            SettingRow(Glyph.Scan, "Email reader", if (hasKey) "Gemini" else "On this phone", openSources)
            SettingRow(Glyph.Doc, "Statements", docs.count { it.status == StatementDoc.READ && it.filename.isNotEmpty() }.let { if (it == 0) "None read" else "$it read" }, openSources, last = true)
        }
        if (rows.isNotEmpty()) group("How complete the ledger is") {
            SettingRow(null, "Categorised", pct(rows.count { it.categoryId != null }), openLedger)
            SettingRow(null, "Payee named", pct(rows.count { it.payee != null || it.isOwnTransfer }), openLedger)
            // Counted, not a percentage: the same "109 of 140" Ledger health and the account pages give.
            SettingRow(null, "Confirmed by a statement", "${rows.count { it.inStatement }} of ${rows.size}", { open("proof/-1") }, last = true)
        }
        // Pages reached by name, so a new one needs no new parameter here.
        group("Planning") {
            SettingRow(Glyph.Wallet, "Budget", "", { open("budget") })
            SettingRow(Glyph.History, "Regular money", "", { open("recurring") })
            SettingRow(Glyph.Target, "Goals", "", { open("goals") })
            SettingRow(Glyph.Hourglass, "Owed to you", "", { open("owed") })
            SettingRow(Glyph.Calendar, "Tax year", "", { open("tax") }, last = true)
        }
        group("Keeping it right") {
            SettingRow(Glyph.Tag, "Tags", "", { open("tags") })
            SettingRow(Glyph.Person, "Payees", "", { open("payees") })
            SettingRow(Glyph.Clock, "Routines", routinesSummary(rows), { open("routines") })
            SettingRow(Glyph.Check, "Ledger health", "", { open("health") })
            SettingRow(Glyph.List, "Activity log", "", { open("log") }, last = true)
        }
        group("Safekeeping") {
            SettingRow(Glyph.Archive, "Backup", backupAt?.let { Dates.dayMonth(it) } ?: "Never", openBackup, valueColor = if (backupAt == null) c.stale else null)
            SettingRow(Glyph.Copy, "Documents", if (documentCount == 0) "None" else documentCount.toString(), openDocuments, last = host.demo)
            // Not offered while sample data is open: it would delete the real data kept beside the sample, which is not on screen.
            if (!host.demo) SettingRow(Glyph.Trash, "Delete all my data", "", { sheet = "wipe" }, last = true)
        }
        group("App") {
            SettingRow(Glyph.Gear, "Appearance", when (theme) { "light" -> "Light"; "dark" -> "Dark"; else -> "System" }, { sheet = "look" })
            SettingRow(Glyph.Lock, "App lock", if (lockOn) "On" else "Off", {
                val activity = context as? android.app.Activity
                when {
                    lockOn -> Profile.setLock(context, false)
                    activity == null || !AppLock.possible(context) -> sheet = "nolock"
                    // Turning it on asks once now, so nobody is locked out by a lock they cannot pass.
                    else -> AppLock.ask(activity, "Turn on app lock") { ok -> if (ok) Profile.setLock(context, true) }
                }
            })
            SettingRow(Glyph.Bell, "Notifications", if (noticesOn) "On" else "Off", {
                if (noticesOn) { app.passbook.sync.Notices.setEnabled(context, false); noticesOn = false }
                else if (app.passbook.sync.Notices.allowed(context)) { app.passbook.sync.Notices.setEnabled(context, true); noticesOn = true }
                else askNotices.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            })
            SwitchRow(Glyph.Image, "Merchant logos", if (logosOn) "Fetched from the internet" else "Initials only", logosOn) { Profile.setWebLogos(context, it) }
            // The stage-by-stage preview is a developer's tool with test chips, so only a debuggable build lists it, and says so.
            val debuggable = remember { context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 }
            SettingRow(Glyph.Info, "What leaves this phone", "", { sheet = "data" }, last = !debuggable)
            if (debuggable) SettingRow(Glyph.Clock, "Sync stages (developer preview)", "", openPreview, last = true)
        }
        item(key = "foot") {
            Box(Modifier.fillMaxWidth().padding(top = PbSpace.s3), contentAlignment = Alignment.Center) {
                T("Passbook " + runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty(), PbType.caption, c.inkFaint)
            }
        }
    }

    if (sheet != null) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = c.surface, contentColor = c.ink) {
        // Ends above the keyboard and scrolls, so the button under the typed word stays reachable.
        Column(Modifier.imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            when (sheet) {
                "nolock" -> {
                    T("App lock", PbType.section)
                    T("This phone has no screen lock. Set a PIN, pattern or fingerprint in the phone's settings first; Passbook uses that and keeps no password of its own.", PbType.body, c.inkMuted)
                    PrimaryButton("OK", { sheet = null })
                }
                "wipe" -> if (!host.demo) {
                    // Two steps: the sheet says what goes, and the button works only once the word is typed.
                    var typed by remember { mutableStateOf("") }
                    var wiping by remember { mutableStateOf(false) }
                    T("Delete all my data", PbType.section)
                    T("Everything Passbook holds on this phone is deleted: emails and what was read from them, transactions, rules, bills, budgets, goals, statements and their PDFs, documents, the copies kept before restores and updates, the Gemini key, statement passwords and the backup password. Google is asked to withdraw the Gmail and Drive access you gave. Passbook then starts again as if newly installed.", PbType.body)
                    T("This cannot be undone. Backup files you saved elsewhere or in Google Drive are not touched; delete those yourself if you want them gone.", PbType.body, c.inkMuted)
                    EntryField(typed, { typed = it }, "Type DELETE to confirm")
                    QuietButton(if (wiping) "Deleting…" else "Delete everything", danger = true, enabled = !wiping && typed.trim() == "DELETE", onClick = {
                        wiping = true
                        // Not tied to this screen: once begun it runs to the restart.
                        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) { Wipe.everything(host) }
                    })
                }
                "name" -> {
                    var draft by remember { mutableStateOf(name) }
                    T("Your name", PbType.section)
                    EntryField(draft, { draft = it }, "Name")
                    T("Shown here and as your initials on Home. It stays on this phone.", PbType.caption, c.inkMuted)
                    PrimaryButton("Save", { Profile.setName(context, draft); sheet = null })
                }
                "look" -> {
                    T("Appearance", PbType.section)
                    // Each choice is drawn as the page it gives you, as a small picture, with its name beneath.
                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        listOf("light" to "Light", "dark" to "Dark", "system" to "System").forEach { (key, label) -> LookChoice(key, label, theme == key, Modifier.weight(1f)) { Profile.setTheme(context, key) } }
                    }
                }
                else -> {
                    T("What leaves this phone", PbType.section)
                    T("What Passbook reads and works out is stored on this phone. These are the only places it talks to, with what each one gets:", PbType.body)
                    // Worked out from the settings as they are now, so the list names exactly what is switched on.
                    val sendStatements by app.passbook.ai.GeminiConsent.statements.collectAsStateWithLifecycle()
                    val drive = app.passbook.backup.DriveBackup.auto(context) || app.passbook.backup.DriveBackup.lastAt(context) != null
                    Privacy.destinations(gemini = hasKey, statements = sendStatements, drive = drive, logos = logosOn).forEach { T("• $it", PbType.body, c.inkMuted) }
                }
            }
        }
    }
}

/** Every place anything goes from this phone, as the "What leaves this phone" sheet lists it. Plain Kotlin, so the list is tested. */
object Privacy {
    fun destinations(gemini: Boolean, statements: Boolean, drive: Boolean, logos: Boolean): List<String> = buildList {
        add("Gmail: Passbook asks Google for your bank emails and statement attachments, with read-only access you approved.")
        if (gemini) add("Google's Gemini service: the text of your bank alert emails, to be read, on every sync including those in the background." +
            if (statements) " Also statement text: the whole of each statement, with account numbers and every row, and the names of what you hold." else " Statements are not sent; that is switched off.")
        if (drive) add("Google Drive: your backup file, locked with your backup password, when you back up there.")
        add("AMFI (amfiindia.com): the day's mutual fund prices are downloaded. Nothing about you is sent.")
        add("Your bank's own website: when a statement email has a link instead of a PDF, that link is opened there to download the statement.")
        if (logos) add("Google's icon service: the web address of a merchant or bank, to fetch its logo.")
    }
}

/** A small labelled group of rows in one card. */
private fun androidx.compose.foundation.lazy.LazyListScope.group(label: String, rows: @Composable () -> Unit) {
    item(key = "g-$label") {
        Column {
            T(label, PbType.caption.copy(fontWeight = FontWeight.Medium), LocalPb.current.inkMuted, Modifier.padding(start = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s2))
            Card(padded = false) { rows() }
        }
    }
}

/** A setting that is on or off: the whole row flips it, and a switch (not a chevron) says so. [caption] says what "on" means now. */
@Composable
private fun SwitchRow(glyph: Glyph, title: String, caption: String, checked: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
        .padding(start = PbSpace.s4, end = PbSpace.s3).height(62.dp), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(glyph, c.ink, 22.dp, Modifier.padding(end = 14.dp))
        Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
            T(title, PbType.body, maxLines = 1)
            T(caption, PbType.caption, c.inkMuted, maxLines = 1)
        }
        // Drawn only: the row above takes the touch, so the switch and its label are one target.
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = null,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent, uncheckedTrackColor = c.surfaceRaised, uncheckedThumbColor = c.inkMuted, uncheckedBorderColor = c.borderControl))
    }
    if (!last) Rule(Modifier.padding(start = 52.dp))
}

/** One line of a settings group: a line icon, what it is, its current value at the trailing edge, and a chevron. */
@Composable
private fun SettingRow(glyph: Glyph?, title: String, value: String, onClick: () -> Unit, last: Boolean = false, valueColor: androidx.compose.ui.graphics.Color? = null, extra: (@Composable () -> Unit)? = null) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(start = PbSpace.s4, end = PbSpace.s3).height(54.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) LineIcon(glyph, c.ink, 22.dp, Modifier.padding(end = 14.dp))
        T(title, PbType.body, modifier = Modifier.weight(1f).padding(end = PbSpace.s2), maxLines = 1)
        if (extra != null) Row(Modifier.padding(end = PbSpace.s2), horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) { extra() }
        if (value.isNotEmpty()) T(value, PbType.body.copy(fontFeatureSettings = "tnum"), valueColor ?: c.inkMuted, maxLines = 1)
        LineIcon(Glyph.Chevron, c.inkFaint, 18.dp, Modifier.padding(start = PbSpace.s1))
    }
    if (!last) Rule(Modifier.padding(start = if (glyph != null) 52.dp else PbSpace.s4))
}

/** One appearance choice, drawn as a little page in that theme (the system choice is half and half). */
@Composable
private fun LookChoice(key: String, label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalPb.current
    Column(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = PbSpace.s2), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(width = 64.dp, height = 104.dp).clearAndSetSemantics { }) {
            val r = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
            fun page(p: PbColors, left: Float, right: Float) {
                clipRect(left = left, right = right) {
                    drawRoundRect(p.bg, cornerRadius = r)
                    val pad = 8.dp.toPx(); val line = 7.dp.toPx()
                    drawRoundRect(p.ink, Offset(pad, 16.dp.toPx()), Size(size.width * 0.5f, line), androidx.compose.ui.geometry.CornerRadius(line / 2))
                    listOf(36, 58, 80).forEach { y -> drawRoundRect(p.surfaceRaised.copy(alpha = 1f).let { if (p === InkColors) androidx.compose.ui.graphics.Color(0xFF2A2A31) else androidx.compose.ui.graphics.Color(0xFFDCDCD8) }, Offset(pad, y.dp.toPx()), Size(size.width - pad * 2, 14.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx())) }
                }
            }
            when (key) { "light" -> page(PaperColors, 0f, size.width); "dark" -> page(InkColors, 0f, size.width); else -> { page(PaperColors, 0f, size.width / 2); page(InkColors, size.width / 2, size.width) } }
            drawRoundRect(if (selected) c.accent else c.borderControl.copy(alpha = 0.5f), cornerRadius = r, style = Stroke((if (selected) 2.5f else 1f).dp.toPx()))
        }
        T(label, PbType.control, if (selected) c.ink else c.inkMuted, Modifier.padding(top = PbSpace.s2), maxLines = 1)
    }
}

/** At least 48dp to touch, however small the text inside is. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun Modifier.androidxMinTouch(): Modifier = this.then(Modifier.minimumInteractiveComponentSize())

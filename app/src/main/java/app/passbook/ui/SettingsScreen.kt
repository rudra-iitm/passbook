package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ai.Secrets
import app.passbook.data.PassbookDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * How the app behaves, apart from your money: how it looks, what it keeps private, how it reads mail, your data, and which version this
 * is. Opened from the gear on Profile, or by a long press on the avatar at the top-left of any tab. A row that flips something flips
 * it here, with a switch or the choices drawn in place; only a row that opens something has a chevron.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(dao: PassbookDao, onBack: () -> Unit, openSources: () -> Unit, openBackup: () -> Unit, openPreview: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val emails by remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(0)
    val hasKey = remember { Secrets(context).geminiKey != null }
    var sheet by remember { mutableStateOf<String?>(null) }   // "data", "nolock", "wipe" or "coverage"
    // Read each time the page is shown, so it is right on the way back from the Backup page.
    val backupAt = listOfNotNull(app.passbook.backup.BackupRunner.lastBackupAt(context), app.passbook.backup.DriveBackup.lastAt(context)).maxOrNull()
    val theme by Profile.theme.collectAsStateWithLifecycle()
    val lockOn by Profile.lock.collectAsStateWithLifecycle()
    // Large payments, budget warnings, payments due and a failing sync. Off until switched on; Android asks its own permission once.
    var noticesOn by remember { mutableStateOf(app.passbook.sync.Notices.enabled(context) && app.passbook.sync.Notices.allowed(context)) }
    val askNotices = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        app.passbook.sync.Notices.setEnabled(context, granted); noticesOn = granted
    }
    val logosOn by Profile.webLogos.collectAsStateWithLifecycle()
    // The sheet below lists full context too, and Ask may not have been opened yet in this run.
    androidx.compose.runtime.LaunchedEffect(Unit) { app.passbook.ask.AskSettings.load(context); app.passbook.ask.AskSettings.loadFull(context) }
    val askCloudOn by app.passbook.ask.AskSettings.cloud.collectAsStateWithLifecycle()
    val connected = emails > 0
    val debuggable = remember { context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    val version = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            "${info.versionName.orEmpty()} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrDefault("")
    }

    Screen(c.toneNeutral, "Settings", root = false, onBack = onBack) {
        Places.settings(debuggable = debuggable, demo = host.demo).forEach { g ->
            group(g.title) {
                g.places.forEachIndexed { i, p ->
                    val last = i == g.places.lastIndex
                    when (p) {
                        Place.Appearance -> {
                            // The three choices are drawn in place, each as the page it gives you, so picking one is one tap.
                            Column(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s3, bottom = PbSpace.s2)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LineIcon(p.glyph, c.ink, 22.dp, Modifier.padding(end = 14.dp))
                                    T(p.title, PbType.body, modifier = Modifier.weight(1f), maxLines = 1)
                                }
                                Row(Modifier.fillMaxWidth().padding(top = PbSpace.s2).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                                    listOf("light" to "Light", "dark" to "Dark", "system" to "System").forEach { (key, label) -> LookChoice(key, label, theme == key, Modifier.weight(1f)) { Profile.setTheme(context, key) } }
                                }
                            }
                            if (!last) Rule(Modifier.padding(start = 52.dp))
                        }
                        Place.Logos -> SwitchRow(p, if (logosOn) "Fetched from the internet" else "Initials only", logosOn, last) { Profile.setWebLogos(context, it) }
                        Place.Lock -> SwitchRow(p, if (lockOn) "Asks for the phone's lock when the app opens" else "Opens without asking", lockOn, last) { on ->
                            val activity = context as? android.app.Activity
                            when {
                                // Turning it off asks too, so it is not open to whoever holds a phone with Passbook already open.
                                !on -> if (activity == null) Profile.setLock(context, false) else AppLock.confirm(activity, "Turn off app lock") { Profile.setLock(context, false) }
                                activity == null || !AppLock.possible(context) -> sheet = "nolock"
                                // Turning it on asks once now, so nobody is locked out by a lock they cannot pass.
                                else -> AppLock.ask(activity, "Turn on app lock") { ok -> if (ok) Profile.setLock(context, true) }
                            }
                        }
                        Place.Leaves -> SettingRow(p, "", { sheet = "data" }, last)
                        // The same row as on Ask's own sheet, with this page's icon beside it.
                        Place.AskCloud -> {
                            Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                                LineIcon(p.glyph, c.ink, 22.dp, Modifier.padding(end = 14.dp))
                                androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { AskCloudRow(askCloudOn, hasKey, openKey = openSources) { app.passbook.ask.AskSettings.set(context, it) } }
                            }
                            if (!last) Rule(Modifier.padding(start = 52.dp))
                        }
                        Place.Notices -> SwitchRow(p, if (noticesOn) "Large payments, budgets, bills due, a failing sync" else "Off", noticesOn, last) { on ->
                            if (!on) { app.passbook.sync.Notices.setEnabled(context, false); noticesOn = false }
                            else if (app.passbook.sync.Notices.allowed(context)) { app.passbook.sync.Notices.setEnabled(context, true); noticesOn = true }
                            else askNotices.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                        Place.Gmail -> SettingRow(p, if (connected) "Connected" else "Not connected", openSources, last, valueColor = if (connected) c.gain else c.stale)
                        Place.Reader -> SettingRow(p, if (hasKey) "Gemini" else "On this phone", openSources, last)
                        Place.Backup -> SettingRow(p, backupAt?.let { Dates.dayMonth(it) } ?: "Never", openBackup, last, valueColor = if (backupAt == null) c.stale else null)
                        // Last in its group, in the loss colour. Not offered while sample data is open (see [Places.settings]).
                        Place.Wipe -> SettingRow(p, "", { sheet = "wipe" }, last, danger = true)
                        Place.Version -> SettingRow(p, version, null, last)
                        Place.Coverage -> SettingRow(p, "", { sheet = "coverage" }, last, caption = "What was read, as counts only")
                        Place.Feedback -> SettingRow(p, "", {
                            val subject = Feedback.subject(version)
                            val text = Feedback.body(version, android.os.Build.VERSION.RELEASE)
                            Feedback.open(context, Feedback.intent(Support.EMAIL, subject, text), subject, text)
                        }, last)
                        // Listed only once the policy has a web address (see [Places.settings]).
                        Place.Policy -> SettingRow(p, "", {
                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Support.POLICY_URL.toUri())) }
                        }, last)
                        Place.Stages -> SettingRow(p, "", openPreview, last)
                        else -> Unit
                    }
                }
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
                        val go = {
                            wiping = true
                            // Not tied to this screen: once begun it runs to the restart.
                            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                            kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) { Wipe.everything(host) }
                            Unit
                        }
                        // With the app lock on, the phone's lock is asked for first.
                        val activity = context as? android.app.Activity
                        if (activity == null) go() else AppLock.confirm(activity, "Delete all my data") { go() }
                    })
                }
                "coverage" -> {
                    // Counted once when the sheet opens, from the files now open: sample data's own while sample data is open.
                    val report by androidx.compose.runtime.produceState<String?>(null) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            // A count that fails (the files are being replaced by a restore, say) is said, not left as "Counting…" for ever.
                            runCatching {
                                val banks = CoverageReport.banks(host.db.sourcesDao().senderSummaries().first(), host.statements.dao().allDocs())
                                CoverageReport.text(banks, version, android.os.Build.VERSION.RELEASE, java.time.LocalDate.now(), hasKey, sample = host.demo)
                            }.getOrElse { app.passbook.ErrorLog.note("Coverage report", it); "" }
                        }
                    }
                    T("Coverage report", PbType.section)
                    T("How well Passbook read your bank mail, as counts only. It tells the developer which banks fail without sending your money. Below is all of it; nothing is added when you share it.", PbType.body, c.inkMuted)
                    val text = report
                    if (text == null) T("Counting…", PbType.body, c.inkMuted)
                    else if (text.isEmpty()) T("The report could not be counted just now. Close this and try again.", PbType.body, c.inkMuted)
                    else {
                        SourceBlock("What is shared", text)
                        PrimaryButton("Share report", {
                            val subject = "Passbook coverage report ($version)"
                            Feedback.open(context, Feedback.intent(Support.EMAIL, subject, text), subject, text)
                        })
                    }
                }
                else -> {
                    Heading("What leaves this phone")
                    T("What Passbook reads and works out is stored on this phone. It talks only to the places below.", PbType.body)
                    // Worked out from the settings as they are now, so the first list names exactly what is in use and the second what is not.
                    val sendStatements by app.passbook.ai.GeminiConsent.statements.collectAsStateWithLifecycle()
                    val fullContext by app.passbook.ask.AskSettings.fullContext.collectAsStateWithLifecycle()
                    val drive = app.passbook.backup.DriveBackup.auto(context) || app.passbook.backup.DriveBackup.lastAt(context) != null
                    // Fund prices are asked for only when a fund is held, by email or on a statement, in the data now open.
                    val funds by androidx.compose.runtime.produceState(false) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { dao.fundBuys().first().isNotEmpty() || host.statements.dao().latestHoldingsNow().isNotEmpty() }.getOrDefault(false)
                        }
                    }
                    val switches = Privacy.Switches(gmail = connected, gemini = hasKey, statements = sendStatements, askCloud = askCloudOn, fullContext = fullContext, drive = drive, logos = logosOn, funds = funds)
                    val now = Privacy.now(switches)
                    Heading("On now", PbType.bodyStrong)
                    if (now.isEmpty()) T("Nothing. As it is set up now, nothing leaves this phone.", PbType.body, c.inkMuted)
                    now.forEach { T("• $it", PbType.body, c.inkMuted) }
                    val more = Privacy.wouldAdd(switches)
                    if (more.isNotEmpty()) {
                        Heading("Off now, and what each would send", PbType.bodyStrong)
                        more.forEach { T("• $it", PbType.body, c.inkMuted) }
                    }
                    Heading("Whatever is switched on", PbType.bodyStrong)
                    Privacy.also().forEach { T("• $it", PbType.body, c.inkMuted) }
                }
            }
        }
    }
}

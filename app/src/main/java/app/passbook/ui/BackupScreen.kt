package app.passbook.ui

import app.passbook.backup.BackupCrypto
import app.passbook.ai.Secrets
import app.passbook.ui.workflow.OpState
import app.passbook.ui.workflow.Mark
import androidx.compose.foundation.layout.Column
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.passbook.PassbookApp
import app.passbook.backup.BackupFormat
import app.passbook.backup.BackupRunner
import app.passbook.backup.BeforeRestore
import app.passbook.backup.DriveApi
import app.passbook.backup.DriveBackup
import app.passbook.backup.DrivePolicy
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** "304 transactions, 400 emails, 12 rules, 3 bills, 11 statements": what a backup holds, from its own description. */
internal fun backupContents(m: BackupFormat.Manifest): String = listOfNotNull(
    m.counts["transactions"]?.let { plural(it, "transaction") }, m.counts["emails"]?.let { plural(it, "email") },
    m.counts["rules"]?.let { plural(it, "rule") }, m.counts["bills"]?.let { plural(it, "bill") },
    m.counts["statements"]?.takeIf { it > 0 }?.let { plural(it, "statement") },
    m.counts["documents"]?.takeIf { it > 0 }?.let { plural(it, "document") },
).joinToString(", ")

/** What went wrong, in words for the owner. Never the raw exception text of something unexpected. */
private fun reason(e: Exception): String = when (e) {
    is BackupRunner.Busy, is BackupRunner.SampleOpen, is BackupFormat.BadBackup -> e.message.orEmpty()
    is java.util.zip.ZipException -> "This file is not a Passbook backup."
    is java.io.IOException -> "The file could not be read or written. Check that it is still there and that there is space."
    else -> "Something unexpected stopped it (${e.javaClass.simpleName})."
}

/**
 * Backup and restore. Saving writes one zip to a place the owner picks; restoring reads one back, shows what is in it,
 * and replaces what is on the phone only after a second, explicit confirmation.
 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val app = context.applicationContext as PassbookApp
    val scope = rememberCoroutineScope()

    var lastAt by remember { mutableStateOf(BackupRunner.lastBackupAt(context)) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<BackupFormat.Manifest?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    var reading by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Pair<Uri, BackupFormat.Manifest>?>(null) }   // read and restorable; waiting for the owner's yes
    var restoring by remember { mutableStateOf(false) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    // What the last restore replaced is kept on the phone for a while and can be put back. Looked at off the main thread: its
    // ledger is opened to count what it holds.
    var kept by remember { mutableStateOf<BeforeRestore.Kept?>(null) }
    var askPutBack by remember { mutableStateOf(false) }
    var puttingBack by remember { mutableStateOf(false) }
    var putBackError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { kept = try { BeforeRestore.look(app) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }
    val busy = saving || reading || restoring || puttingBack
    /** The databases were swapped, or closed and put back, under the running app: start it afresh on the files now in place. */
    fun restart() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("demo", app.demo))
        Runtime.getRuntime().exit(0)
    }
    // A backup may be locked with a password. This phone's own one opens the backups it made; any other file asks.
    val secrets = remember { Secrets(app) }
    var hasPassword by remember { mutableStateOf(secrets.backupPassword != null) }
    var settingPassword by remember { mutableStateOf(false) }
    // Something for Google Drive waiting on a backup password: nothing goes there unlocked, so it is asked for first and the step then carries on.
    var afterPassword by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun withPassword(action: () -> Unit) { if (hasPassword) action() else { afterPassword = action; settingPassword = true } }
    var locked by remember { mutableStateOf<Uri?>(null) }             // a chosen file that needs a password typed
    var filePassword by remember { mutableStateOf<String?>(null) }    // what was typed for the file now chosen
    var unlockedNote by remember { mutableStateOf<String?>(null) }    // the file now chosen is unlocked while this phone locks its own
    suspend fun look(uri: Uri, password: String? = null) {
        try {
            val (m, refusal) = BackupRunner.inspect(app, uri, password)
            val own = secrets.backupPassword
            unlockedNote = BackupFormat.restoreWarning(BackupRunner.isLocked(app, uri), ownPassword = password == null || password == own, passwordSet = own != null)
            filePassword = password; locked = null
            if (refusal != null) { restoreError = refusal; DriveBackup.discardDownload(app, uri) } else chosen = uri to m
        } catch (e: BackupCrypto.NeedsPassword) { locked = uri }
        catch (e: BackupCrypto.WrongPassword) { locked = uri; restoreError = e.message }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult   // the owner backed out of the file picker: nothing happened, nothing to say
        saving = true; saved = null; saveError = null
        scope.launch {
            try { saved = BackupRunner.export(app, uri); lastAt = BackupRunner.lastBackupAt(context) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { saveError = reason(e) }
            finally { saving = false }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true; chosen = null; restoreError = null
        scope.launch {
            try {
                // One copy, in the app's own storage, is what is described, warned about and restored.
                look(BackupRunner.take(app, uri))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { restoreError = reason(e) }
            finally { reading = false }
        }
    }

    // ---- Google Drive ----
    var driveAt by remember { mutableStateOf(DriveBackup.lastAt(context)) }
    var driveError by remember { mutableStateOf(DriveBackup.lastError(context)) }
    var driveAuto by remember { mutableStateOf(DriveBackup.auto(context)) }
    var driveBusy by remember { mutableStateOf<String?>(null) }           // what is being done, for the button
    var driveSaved by remember { mutableStateOf<DriveApi.Remote?>(null) }
    var driveList by remember { mutableStateOf<List<DriveApi.Remote>?>(null) }   // shown in a sheet when not null
    var afterApproval by remember { mutableStateOf<(suspend (String) -> Unit)?>(null) }

    fun driveRun(what: String, action: suspend () -> Unit) {
        if (driveBusy != null) return
        driveBusy = what; driveError = null; driveSaved = null
        scope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { driveError = DrivePolicy.explain(e) }
            finally { driveBusy = null; driveAt = DriveBackup.lastAt(context) }
        }
    }
    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val next = afterApproval; afterApproval = null
        val token = try { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data).accessToken } catch (e: Exception) { null }
        if (token == null || next == null) { driveBusy = null; driveError = "Drive access was not granted, so nothing was sent." }
        else { driveBusy = null; driveRun("Working") { next(token) } }
    }
    /** Runs [action] with Drive access, first showing Google's approval screen when it asks for one. */
    fun withDrive(what: String, action: suspend (String) -> Unit) {
        if (driveBusy != null) return
        driveBusy = what; driveError = null; driveSaved = null
        scope.launch {
            try {
                when (val a = DriveBackup.access(context)) {
                    is DriveBackup.Access.Granted -> { driveBusy = null; driveRun(what) { action(a.token) } }
                    is DriveBackup.Access.NeedsApproval -> { afterApproval = action; approve.launch(androidx.activity.result.IntentSenderRequest.Builder(a.prompt.intentSender).build()) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                driveBusy = null
                val code = (e as? com.google.android.gms.common.api.ApiException)?.statusCode
                driveError = if (code != null) "Google sign-in failed (code $code)." + (if (code == 10) " The app's package and signing fingerprint must be registered in Google Cloud." else "") else DrivePolicy.explain(e)
            }
        }
    }

    driveList?.let { files ->
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { driveList = null }, containerColor = c.surface, contentColor = c.ink) {
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
                Heading("Backups in Google Drive")
                Gap(PbSpace.s1)
                T(if (files.isEmpty()) "There are none in the \"${DriveApi.FOLDER}\" folder yet." else "Choose one to see what is in it. Nothing changes until you confirm.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s3)
                files.forEachIndexed { i, f ->
                    if (i > 0) Rule()
                    ListRow(Dates.shortDateTime(f.createdAt), caption = f.name + " · " + DrivePolicy.size(f.sizeBytes), modifier = Modifier.padding(horizontal = 0.dp), onClick = {
                        driveList = null
                        withDrive("Downloading") { token ->
                            val uri = DriveBackup.fetch(app, token, f)
                            look(uri)
                        }
                    })
                }
            }
        }
    }

    locked?.let { uri ->
        var draft by remember(uri) { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(onDismissRequest = { DriveBackup.discardDownload(app, uri); locked = null }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
            title = { androidx.compose.material3.Text("This backup is locked", style = PbType.heading) },
            text = { Column { androidx.compose.material3.Text("Type the backup password that was set on the phone that made it.", style = PbType.body); Gap(PbSpace.s3); EntryField(draft, { draft = it }, "Backup password", secret = true) } },
            confirmButton = { QuietButton("Open", enabled = draft.isNotEmpty() && !reading, onClick = {
                reading = true; restoreError = null
                scope.launch { try { look(uri, draft) } catch (e: CancellationException) { throw e } catch (e: Exception) { restoreError = reason(e); locked = null } finally { reading = false } }
            }) },
            dismissButton = { QuietButton("Cancel", onClick = { DriveBackup.discardDownload(app, uri); locked = null }) })
    }
    if (settingPassword) {
        var draft by remember { mutableStateOf("") }
        var again by remember { mutableStateOf("") }
        val close = { settingPassword = false; afterPassword = null }
        androidx.compose.material3.AlertDialog(onDismissRequest = close, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
            title = { androidx.compose.material3.Text("Backup password", style = PbType.heading) },
            text = { Column {
                if (afterPassword != null) { androidx.compose.material3.Text("Backups sent to Google Drive are always locked with a backup password. Set one now to carry on.", style = PbType.body.copy(color = c.ink)); Gap(PbSpace.s2) }
                androidx.compose.material3.Text("Every backup made from now on, to a file or to Google Drive, is locked with it. If you forget it, those backups cannot be opened by anyone. It is kept on this phone, so daily backups need no typing; another phone will ask for it.", style = PbType.body)
                if (hasPassword && driveAuto) { Gap(PbSpace.s2); androidx.compose.material3.Text("Removing it also stops the daily Google Drive backup.", style = PbType.caption) }
                Gap(PbSpace.s3); EntryField(draft, { draft = it }, if (hasPassword) "New password" else "Password", secret = true)
                // Typed twice: it is hidden while typed and never asked for again on this phone, so a slip would go unnoticed until a restore.
                Gap(PbSpace.s2); EntryField(again, { again = it }, "Type it again", secret = true)
                NewPassword.problem(draft, again)?.let { Gap(PbSpace.s1); androidx.compose.material3.Text(it, style = PbType.caption.copy(color = c.stale)) }
            } },
            confirmButton = { QuietButton(if (afterPassword != null) "Save and continue" else "Save", enabled = NewPassword.ok(draft, again), onClick = {
                secrets.backupPassword = draft; hasPassword = true; settingPassword = false
                val next = afterPassword; afterPassword = null; next?.invoke()
            }) },
            dismissButton = { Row {
                if (hasPassword) QuietButton("Remove", danger = true, onClick = {
                    secrets.backupPassword = null; hasPassword = false; close()
                    // Daily backups cannot go to Drive without it, so they stop rather than fail every day.
                    if (driveAuto) { driveAuto = false; DriveBackup.setAuto(context, false) }
                })
                QuietButton("Cancel", onClick = close)
            } })
    }

    chosen?.let { (uri, m) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!restoring) { DriveBackup.discardDownload(app, uri); chosen = null } },
            containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
            title = { androidx.compose.material3.Text("Replace what is on this phone?", style = PbType.heading) },
            text = {
                // The warning leads and the text scrolls, so on a small screen with large text it is never the part cut off.
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                unlockedNote?.let { Banner(if (it.startsWith("This file is not locked")) "Not locked." else "Another password.", it, PillTone.Stale); Gap(PbSpace.s3) }
                androidx.compose.material3.Text(
                    "The backup from ${Dates.shortDateTime(m.createdAt)} holds ${backupContents(m)}." +
                        "\n\nEverything now in the app is replaced by it. What is on the phone now is kept for ${BeforeRestore.KEEP_DAYS} days, and you can put it back from this page. Passbook then restarts.",
                    style = PbType.body)
                // Restoring replaces the databases and restarts the app; while it runs, the dialog shows that work is going on and cannot be dismissed.
                if (restoring) {
                    Gap(PbSpace.s4)
                    WorkArc(null, Mark.Files, OpState.Running, "Restoring the backup", Modifier.align(Alignment.CenterHorizontally), width = 168.dp)
                    androidx.compose.material3.Text("Restoring. Keep Passbook open; it restarts when this is done.", Modifier.fillMaxWidth(), style = PbType.caption.copy(color = c.inkMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
                }
                }
            },
            confirmButton = {
                QuietButton(if (restoring) "Restoring…" else "Replace and restart", enabled = !restoring, danger = true, onClick = {
                    restoring = true
                    // Not tied to this screen: once the databases are being replaced, the work and the restart that follows must finish
                    // even if the screen is rebuilt (a rotation, a theme change) or left.
                    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        try {
                            BackupRunner.restore(app, uri, filePassword)
                            restart()
                        } catch (e: CancellationException) { throw e }
                        catch (e: BackupRunner.RolledBack) {
                            // The data from before the restore is back in place, but the app's databases were closed on the way: restart on them.
                            android.widget.Toast.makeText(context, "Restore failed. Your earlier data was put back.", android.widget.Toast.LENGTH_LONG).show()
                            restart()
                        }
                        catch (e: Exception) { restoreError = reason(e) + " Nothing on the phone was changed."; chosen = null; restoring = false }
                    }
                })
            },
            dismissButton = { QuietButton("Cancel", enabled = !restoring, onClick = { DriveBackup.discardDownload(app, uri); chosen = null }) },
        )
    }

    val keptNow = kept
    if (askPutBack && keptNow != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!puttingBack) askPutBack = false },
            containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
            title = { androidx.compose.material3.Text("Put back what was here before?", style = PbType.heading) },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    androidx.compose.material3.Text(BeforeRestore.question(keptNow, Dates.dayMonth(keptNow.madeAt)), style = PbType.body)
                    if (puttingBack) {
                        Gap(PbSpace.s4)
                        WorkArc(null, Mark.Files, OpState.Running, "Putting the earlier data back", Modifier.align(Alignment.CenterHorizontally), width = 168.dp)
                        androidx.compose.material3.Text("Putting it back. Keep Passbook open; it restarts when this is done.", Modifier.fillMaxWidth(), style = PbType.caption.copy(color = c.inkMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
                    }
                }
            },
            confirmButton = {
                QuietButton(if (puttingBack) "Putting back…" else "Put back and restart", enabled = !puttingBack, danger = true, onClick = {
                    puttingBack = true
                    // Not tied to this screen, for the reason the restore is not: once the databases are closed, the swap and the restart must finish.
                    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        try {
                            BeforeRestore.putBack(app)
                            restart()
                        } catch (e: CancellationException) { throw e }
                        catch (e: BackupRunner.RolledBack) {
                            // What was on the phone is in place again, but the app's databases were closed on the way: restart on them.
                            android.widget.Toast.makeText(context, "It could not be put back. What was on the phone is still here.", android.widget.Toast.LENGTH_LONG).show()
                            restart()
                        }
                        catch (e: Exception) {
                            putBackError = reason(e); askPutBack = false; puttingBack = false
                            // The copy may be what was refused, or its time may have run out while the question was up: look again.
                            kept = try { BeforeRestore.look(app) } catch (again: CancellationException) { throw again } catch (again: Exception) { null }
                        }
                    }
                })
            },
            dismissButton = { QuietButton("Cancel", enabled = !puttingBack, onClick = { askPutBack = false }) },
        )
    }

    Screen(c.toneNeutral, "Backup", root = false, onBack = onBack) {
        if (app.demo) {
            // Nothing else is offered here, the way back from a restore included: it would put the owner's data over the sample.
            item(key = "sample") { EmptyState(Glyph.Info, "Sample data is open", "A backup is made from your own data, and what is open now is the sample. So nothing can be backed up, restored or put back here. Leave sample data from the banner on Home first.") }
            return@Screen
        }
        item(key = "save") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Last backup", Modifier.weight(1f))
                    InfoButton("What a backup holds", listOf(
                        "One zip file with everything the app has read: your emails and what was read from them, your category rules, bills, statements and their PDFs, the documents you added, fund purchases and prices.",
                        "It also holds the same data as spreadsheets (CSV), so it can be opened without Passbook.",
                        "Not included: the Gemini key and statement passwords. They are locked to this phone's hardware and would not open anywhere else; enter them again after restoring on another phone.",
                        if (hasPassword) "The file is locked with your backup password. Without that password nobody can read it, including you." else "The file is not encrypted unless you set a backup password. It contains bank email text and statement text, so keep it somewhere only you can reach.",
                    ))
                }
                T(lastAt?.let { Dates.shortDateTime(it) } ?: "Never", PbType.amountLg, if (lastAt == null) c.inkFaint else c.ink)
                Gap(PbSpace.s1)
                T(when {
                    lastAt == null -> "Nothing has been saved outside the app yet. If the phone is lost or the app is removed, the data goes with it."
                    Dates.daysOld(lastAt!!) >= 30 -> "That was ${Dates.daysOld(lastAt!!)} days ago. Rules, bills and anything read since are not in it."
                    else -> "Saved to the place you chose. Passbook does not keep track of that file; keep it somewhere safe."
                }, PbType.caption, if (lastAt == null || Dates.daysOld(lastAt!!) >= 30) c.stale else c.inkMuted)
                Gap(PbSpace.s4)
                PrimaryButton(if (saving) "Saving backup" else "Save a backup file", { create.launch(BackupRunner.suggestedName()) }, enabled = !busy, loading = saving)
                saved?.let { Gap(PbSpace.s3); Banner("Backup saved.", "It holds ${backupContents(it)}." + if (hasPassword) " It is locked with your backup password." else "", PillTone.Ok) }
                Gap(PbSpace.s1)
                QuietButton(if (hasPassword) "Backups are locked with a password · Change" else "Lock backups with a password", { settingPassword = true }, enabled = !busy)
                saveError?.let { Gap(PbSpace.s3); Banner("The backup was not saved.", it, PillTone.Error) }
            }
        }
        item(key = "drive") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label("Google Drive", Modifier.weight(1f))
                    InfoButton("Backups in Google Drive", listOf(
                        "The same backup file, sent to a folder called \"${DriveApi.FOLDER}\" in your own Google Drive. You can see and download it there.",
                        "Passbook asks only for access to the files it puts there itself. It cannot see anything else in your Drive.",
                        "The newest ${DrivePolicy.KEEP} are kept; older ones the app made are removed after each new backup.",
                        if (hasPassword) "The file is locked with your backup password before it leaves the phone. Google, and anyone who can open your Google Drive, sees only a locked file."
                        else "Nothing is sent to Google Drive unlocked. The first time, you are asked to set a backup password, and every backup sent there is locked with it.",
                        "The Gemini key and statement passwords are not included.",
                    ))
                }
                T(driveAt?.let { Dates.shortDateTime(it) } ?: "Not backed up here yet", PbType.heading, if (driveAt == null) c.inkFaint else c.ink)
                Gap(PbSpace.s3)
                // While Drive is being reached, and then while the file is on its way, the same pictures the sync uses say so.
                androidx.compose.animation.AnimatedVisibility(driveBusy != null, enter = androidx.compose.animation.expandVertically(PbMotion.spatial()) + androidx.compose.animation.fadeIn(PbMotion.effects()), exit = androidx.compose.animation.shrinkVertically(PbMotion.spatial()) + androidx.compose.animation.fadeOut(PbMotion.effects())) {
                    Column {
                        // The Drive call reports no byte count, so the next coin pulses; once it answers, the row fills and shows the tick as
                        // it folds away (or the amber coin, when it failed).
                        WorkArc(null, Mark.Drive, when { driveBusy != null -> OpState.Running; driveError != null -> OpState.Failed; else -> OpState.Done },
                            if (driveBusy == "Working") "Uploading to Google Drive" else "Connecting to Google Drive", Modifier.align(Alignment.CenterHorizontally))
                        Gap(PbSpace.s3)
                    }
                }
                PrimaryButton(driveBusy?.let { if (it == "Working") "Backing up" else it } ?: "Back up to Google Drive now", {
                    withPassword { withDrive("Backing up") { token -> driveSaved = DriveBackup.backupNow(app, token); driveAt = DriveBackup.lastAt(context) } }
                }, enabled = !busy && driveBusy == null, loading = driveBusy != null, second = true)
                driveSaved?.let { Gap(PbSpace.s3); Banner("Saved to Google Drive.", it.name + (if (it.sizeBytes > 0) ", " + DrivePolicy.size(it.sizeBytes) else "") + ", in \"${DriveApi.FOLDER}\".", PillTone.Ok) }
                driveError?.let { Gap(PbSpace.s3); Banner("Google Drive backup did not finish.", it, PillTone.Error) }
                Gap(PbSpace.s2); Rule(); Gap(PbSpace.s1)
                ToggleRow("Back up every day", driveAuto, onChange = { on ->
                    // Turning it on means little until Drive access exists, so the first backup is made now; it stays off if that fails.
                    if (!on) { driveAuto = false; DriveBackup.setAuto(context, false) }
                    else withPassword { withDrive("Backing up") { token -> driveSaved = DriveBackup.backupNow(app, token); driveAuto = true; DriveBackup.setAuto(context, true) } }
                }, caption = if (driveAuto) "About once a day, when online and the battery is not low." else "Off. Backups are made only when you tap the button.")
                Rule(); Gap(PbSpace.s1)
                Row { QuietButton("Restore from Google Drive", enabled = !busy && driveBusy == null, onClick = { withDrive("Looking in Drive") { token -> driveList = DriveBackup.list(token) } }) }
            }
        }
        item(key = "restore") {
            Card {
                Heading("Restore from a file", PbType.heading)
                Gap(PbSpace.s1)
                T("Choose a backup file to see what is in it. Nothing changes until you confirm.", PbType.body, c.inkMuted)
                Gap(PbSpace.s3)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (reading) { Loader(22.dp, c.accent); GapW(PbSpace.s2) }
                    QuietButton(if (reading) "Reading the file…" else "Choose a backup file", enabled = !busy,
                        onClick = { open.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) })
                }
                restoreError?.let { Gap(PbSpace.s2); Banner("Not restored.", it, PillTone.Error) }
            }
        }
        // The way back from a restore that turned out wrong. A quiet row: it is there only while something is kept, and it asks before it does anything.
        if (keptNow != null || putBackError != null) item(key = "before") {
            Column {
                keptNow?.let { k ->
                    Card(padded = false) {
                        ListRow("Put back what was here before the restore",
                            caption = BeforeRestore.line(k, Dates.dayMonth(k.madeAt)) + " Kept on this phone until ${Dates.dayMonth(k.madeAt + BeforeRestore.KEEP_DAYS * 86_400_000L)}.",
                            onClick = { if (!busy) { putBackError = null; askPutBack = true } })
                    }
                }
                putBackError?.let { if (keptNow != null) Gap(PbSpace.s2); Banner("Nothing on the phone was changed.", it, PillTone.Error) }
            }
        }
        item(key = "note") {
            T("Before the app updates its database, it keeps a copy of the data it is about to change in its own storage. Before a restore, it keeps what is on the phone for ${BeforeRestore.KEEP_DAYS} days, so you can put it back from here.", PbType.caption, c.inkMuted)
        }
    }
}

/** The rule for a new backup password, apart from the dialog so it is tested. */
internal object NewPassword {
    fun ok(password: String, again: String): Boolean = password.length >= 8 && password == again
    /** What to say under the fields, or null while there is nothing wrong yet (the second one may still be being typed). */
    fun problem(password: String, again: String): String? = when {
        password.isNotEmpty() && password.length < 8 -> "Use at least 8 characters."
        again.isNotEmpty() && !password.startsWith(again) -> "The two do not match."
        else -> null
    }
}

package app.passbook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import app.passbook.PassbookApp
import app.passbook.ai.Pipeline
import app.passbook.ui.workflow.WorkflowStatusCard
import app.passbook.ui.workflow.OpState
import app.passbook.ui.workflow.liveWorkflowStatus
import app.passbook.data.EmailWithReading
import app.passbook.data.PassbookDao
import app.passbook.data.SenderSummary
import app.passbook.data.SourcesDao
import app.passbook.sync.SyncOutcome
import app.passbook.sync.SyncState
import app.passbook.sync.SyncStep
import app.passbook.sync.headline
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// ---- Sources ----

/** What the Gmail connection is doing right now. Held by the activity, shown by SourcesScreen. */
sealed interface GmailStatus {
    data object Idle : GmailStatus
    data object Connecting : GmailStatus
    data class Syncing(val done: Int, val total: Int) : GmailStatus
    data class Done(val found: Int, val added: Int) : GmailStatus
    data class Failed(val what: String, val detail: String) : GmailStatus
}

/** The part of the Gmail card that changes: work in progress, the last failure, or the last result. */
private sealed interface SyncView {
    /** [fraction] is null while the amount of work is not known yet. */
    data class Working(val text: String, val fraction: Float?) : SyncView
    data class Failed(val what: String, val detail: String, val at: Long?) : SyncView
    data class Result(val outcome: SyncOutcome) : SyncView
    data object Nothing : SyncView
}

private fun plural(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

private fun readerName(readBy: String?) = when (readBy) {
    "cloud" -> "Gemini cloud"; "device" -> "on-device Gemini"; "rules" -> "the exact rules"; else -> "a reader"
}

/** "today, 9:40 pm", "yesterday, 9:40 pm" or "12 Nov, 9:40 pm". */
private fun whenText(ms: Long): String {
    val full = Dates.shortDateTime(ms)
    return when (Dates.daysOld(ms)) { 0L -> "today, " + full.substringAfter(", "); 1L -> "yesterday, " + full.substringAfter(", "); else -> full }
}

private fun syncView(gmail: GmailStatus, reader: Pipeline.Status, step: SyncStep, starting: Boolean, outcome: SyncOutcome?): SyncView = when {
    step == SyncStep.Fetching -> when {
        gmail is GmailStatus.Syncing && gmail.total > 0 -> SyncView.Working("Fetched ${gmail.done} of ${plural(gmail.total, "new email")} from Gmail", gmail.done.toFloat() / gmail.total)
        else -> SyncView.Working("Checking Gmail for new email", null)
    }
    step == SyncStep.Reading -> when {
        reader is Pipeline.Status.Working && reader.total > 0 -> {
            val at = minOf(reader.done + 1, reader.total)
            val how = when (reader.using) {
                "Gemini cloud", "on-device Gemini" -> "with ${reader.using}"
                "rules" -> "with the exact rules"
                else -> "· ${reader.using}"   // a pause while the cloud reader is busy
            }
            SyncView.Working("Reading $at of ${reader.total} $how", reader.done.toFloat() / reader.total)
        }
        reader is Pipeline.Status.Working && reader.using != "starting" -> SyncView.Working(reader.using, null)   // statements report their own wording
        else -> SyncView.Working("Looking for emails that still need reading", null)
    }
    step == SyncStep.Updating -> SyncView.Working("Updating the ledger", 1f)
    gmail is GmailStatus.Connecting -> SyncView.Working("Asking Google for read-only access", null)
    starting -> SyncView.Working("Starting…", null)
    gmail is GmailStatus.Failed -> SyncView.Failed(gmail.what, gmail.detail, null)
    outcome == null -> SyncView.Nothing
    !outcome.ok -> SyncView.Failed(outcome.failure.orEmpty(), outcome.failureDetail.orEmpty(), outcome.at)
    else -> SyncView.Result(outcome)
}

/** The one-line answer to "is everything all right?". */
private fun statusLine(view: SyncView, connected: Boolean, needsApproval: Boolean, lastSync: Long?, now: Long): Pair<String, PillTone> = when {
    view is SyncView.Working -> (if (view.text == "Starting…") "Starting…" else "Syncing…") to PillTone.Neutral
    needsApproval -> "Needs attention: Google approval" to PillTone.Stale
    view is SyncView.Failed -> "Needs attention: the last sync failed" to PillTone.Error
    !connected -> "Gmail is not connected" to PillTone.Neutral
    lastSync == null -> "Connected · not checked yet" to PillTone.Neutral
    now - lastSync > 24 * 3600_000L -> "Needs attention: not checked since ${whenText(lastSync)}" to PillTone.Stale
    now - lastSync <= 2 * 3600_000L -> "Up to date · checked ${Dates.shortDateTime(lastSync).substringAfter(", ")}" to PillTone.Ok
    else -> "Checked ${whenText(lastSync)}" to PillTone.Neutral
}

@Composable
private fun rememberSourcesDao(): SourcesDao {
    val app = LocalContext.current.applicationContext as PassbookApp
    return remember(app) { app.db.sourcesDao() }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    dao: PassbookDao, status: GmailStatus, onSync: () -> Unit, reader: Pipeline.Status, hasKey: Boolean,
    openStatements: () -> Unit = {}, openReader: () -> Unit = {}, openSenders: () -> Unit = {},
) {
    val c = LocalPb.current
    val sources = rememberSourcesDao()
    val count by androidx.compose.runtime.remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(0)
    val latest by androidx.compose.runtime.remember(dao) { dao.latestEmailAt() }.collectAsStateWithLifecycle(null)
    val senders by sources.senderSummaries().collectAsStateWithLifecycle(emptyList())
    val lastSync by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val needsApproval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val step by SyncState.step.collectAsStateWithLifecycle()
    val requested by SyncState.requested.collectAsStateWithLifecycle()
    val queued by SyncState.queued.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val phase by SyncState.phase.collectAsStateWithLifecycle()
    val statementDocs by (LocalContext.current.applicationContext as PassbookApp).let { app -> remember(app) { app.statements.dao().docs() } }.collectAsStateWithLifecycle(emptyList())

    // A tap shows at once, before the activity or the system has answered. The flag lives only until real state takes over.
    var tapped by remember { mutableStateOf(false) }
    val engaged = step != SyncStep.Idle || status is GmailStatus.Connecting || requested > 0 || queued?.fetch == true || queued?.running == true
    val engagedNow by rememberUpdatedState(engaged)
    LaunchedEffect(tapped) {
        if (tapped) { withTimeoutOrNull(8_000) { snapshotFlow { engagedNow }.first { it } }; tapped = false }
    }
    val busy = tapped || engaged
    val view = syncView(status, reader, step, starting = busy, outcome = outcome)
    val sync = { if (!busy) { tapped = true; onSync() } }
    // The first day wanted in the ledger. It is asked for once, before Gmail is first connected, and can be changed from the row below.
    val context = LocalContext.current
    val startDay by app.passbook.sync.SyncStart.day.collectAsStateWithLifecycle()
    var askingStart by remember { mutableStateOf(false) }
    val firstConnect = count == 0 && !needsApproval && view !is SyncView.Failed
    val extraAccounts by app.passbook.sync.GmailAccounts.extra.collectAsStateWithLifecycle()
    var accountsSheet by remember { mutableStateOf(false) }

    Screen(c.toneSources, "Sources", root = true) {
        item(key = "status") {
            val (text, tone) = statusLine(view, count > 0, needsApproval, lastSync, System.currentTimeMillis())
            val dot = when (tone) { PillTone.Ok -> c.gain; PillTone.Stale -> c.stale; PillTone.Error -> c.loss; PillTone.Neutral -> c.inkMuted }
            Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                // The one place this screen says a sync is running.
                if (view is SyncView.Working) Loader(20.dp, c.ink) else Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                T(if (view is SyncView.Working) "Syncing" else text, PbType.bodyStrong, maxLines = 2)
            }
        }
        item(key = "gmail") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    Logo(Brands.gmail, "Gmail")
                    Column(Modifier.weight(1f)) {
                        T("Gmail", PbType.heading)
                        T(if (count > 0) "Connected · read-only" else "Not connected", PbType.caption, c.inkMuted, maxLines = 1)
                    }
                    // Only a problem earns a badge; the line under the name already says the normal state.
                    if (needsApproval) Pill("Needs approval", PillTone.Stale) else if (view is SyncView.Failed) Pill("Sync failed", PillTone.Error)
                    if (count > 0) InfoButton("Gmail", listOf(
                        "Read-only access to mail from your banks and Groww. Nothing is sent, changed or deleted.",
                        "${plural(count, "email")} stored on this phone. Newest: ${latest?.let { Dates.shortDateTime(it) } ?: "none yet"}.",
                        "Last checked ${lastSync?.let { whenText(it) } ?: "not yet"}. Checked in the background about every 30 minutes while there is a network.",
                    ))
                }
                Gap(PbSpace.s4)
                // The illustration belongs to the work: it is shown while a run is going and when one needs you, not as decoration afterwards.
                val workflow = liveWorkflowStatus(status, reader, step, phase, starting = busy, outcome = outcome, connected = count > 0, needsApproval = needsApproval, docs = statementDocs)
                when {
                    workflow != null && (busy || workflow.state == OpState.Failed || workflow.state == OpState.Empty) -> WorkflowStatusCard(workflow)
                    view is SyncView.Result -> Row {
                        Field("Last sync", whenText(view.outcome.at).replaceFirstChar { it.uppercase() }, Modifier.weight(1f))
                        Field("Result", view.outcome.headline(), Modifier.weight(1f))
                    }
                    count > 0 -> T("Connected. Mail is checked about every 30 minutes.", PbType.caption, c.inkMuted)
                    else -> T("Passbook reads mail only from your banks and Groww, and keeps it on this phone.", PbType.caption, c.inkMuted)
                }
                // While a run is going there is nothing to press, so there is no button; the block above shows the work.
                if (view !is SyncView.Working) {
                    Gap(PbSpace.s4)
                    PrimaryButton(when { needsApproval -> "Approve Gmail access"; view is SyncView.Failed -> "Retry"; count > 0 -> "Sync now"; else -> "Connect Gmail" }, { if (firstConnect && startDay == null) askingStart = true else sync() }, enabled = !busy)
                }
            }
        }
        // Everything else about where the data comes from is one tap away, not stacked on this page.
        item(key = "more") {
            val readDocs = statementDocs.filter { it.filename.isNotEmpty() }
            val locked = readDocs.count { it.status == app.passbook.statements.StatementDoc.LOCKED || it.status == app.passbook.statements.StatementDoc.WRONG }
            Card(padded = false) {
                ValueRow("Statements", if (readDocs.isEmpty()) "None yet" else "${readDocs.count { it.status == app.passbook.statements.StatementDoc.READ }} of ${readDocs.size} read · ${readDocs.count { it.balanced == true }} add up",
                    onClick = openStatements, leading = { IconTile(Glyph.Doc, PbData.hues(c)[1]) }, trailing = { if (locked > 0) Pill("Needs password", PillTone.Stale); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                Rule()
                ValueRow("Email reader", if (hasKey) "Gemini cloud, with the phone as fallback" else "On this phone", onClick = openReader,
                    leading = { IconTile(Glyph.Scan, PbData.hues(c)[0]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                if (count > 0) {
                    Rule()
                    ValueRow("Gmail accounts", if (extraAccounts.isEmpty()) "One. Add another if your banks write to a second address." else "${extraAccounts.size + 1} accounts", onClick = { accountsSheet = true },
                        leading = { IconTile(Glyph.Person, PbData.hues(c)[4]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                }
                Rule()
                ValueRow("Start from", startDay?.let { startFormat.format(it) } ?: "Not chosen: the last four months of mail", onClick = { askingStart = true },
                    leading = { IconTile(Glyph.Clock, PbData.hues(c)[2]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                if (senders.isNotEmpty()) {
                    Rule()
                    ValueRow("Senders", "${plural(senders.size, "sender")} · ${plural(count, "email")}", onClick = openSenders,
                        leading = { IconTile(Glyph.Mail, PbData.hues(c)[3]) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                }
            }
        }
    }
    if (accountsSheet) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { accountsSheet = false }, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
            T("Gmail accounts", PbType.section)
            Gap(PbSpace.s1)
            T("The account you first connected is always read. Others are read after it on every sync, each with its own approval, into the same ledger.", PbType.body, c.inkMuted)
            Gap(PbSpace.s3)
            extraAccounts.forEach { email -> Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8), verticalAlignment = Alignment.CenterVertically) { T(email, PbType.body, modifier = Modifier.weight(1f), maxLines = 1); QuietButton("Remove", { app.passbook.sync.GmailAccounts.remove(context, email) }, danger = true) } }
            if (extraAccounts.isNotEmpty()) T("Removing an account stops new mail being read from it. Mail already stored stays in the ledger.", PbType.caption, c.inkMuted)
            Gap(PbSpace.s3)
            PrimaryButton("Add another Gmail account", { accountsSheet = false; app.passbook.sync.GmailAccounts.ask?.invoke() })
        }
    }
    if (askingStart) StartFromSheet(startDay, connecting = firstConnect, onDismiss = { askingStart = false }) { picked ->
        app.passbook.sync.SyncStart.set(context, picked); askingStart = false
        // A first connect carries on to Google's sign-in; a change is applied by the next sync, started here when Gmail is already connected.
        if (firstConnect || count > 0) sync()
    }
}

private val startFormat: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)

/** The first-day choices offered: the start of this month, and of the month two, five and eleven months back. Pure, so it is tested. */
internal fun startChoices(today: java.time.LocalDate): List<Pair<String, java.time.LocalDate>> =
    listOf("This month" to 0L, "Last 3 months" to 2L, "Last 6 months" to 5L, "Last 12 months" to 11L).map { (label, back) -> label to today.withDayOfMonth(1).minusMonths(back) }

/**
 * Asks where the ledger should begin. Mail before the chosen day is not fetched and payments before it are left out.
 * Shown before Gmail is first connected ([connecting]) and from the "Start from" row afterwards.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun StartFromSheet(current: java.time.LocalDate?, connecting: Boolean, onDismiss: () -> Unit, onPick: (java.time.LocalDate) -> Unit) {
    val c = LocalPb.current
    val today = remember { java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")) }
    val earliest = today.minusDays(app.passbook.sync.SyncStart.MAX_DAYS - 1L)
    var chosen by remember { mutableStateOf(current ?: startChoices(today)[1].second) }
    var picking by remember { mutableStateOf(false) }
    val choices = startChoices(today)
    // Opened at its full height: half-open, the button that carries on to Gmail sat below the edge of the screen.
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
            T("Start from", PbType.section)
            Gap(PbSpace.s1)
            T("Passbook reads bank mail from this day on. Earlier mail is not fetched and earlier payments are left out. You can change this later.", PbType.body, c.inkMuted)
            Gap(PbSpace.s3)
            Column(Modifier.selectableGroup()) {
                choices.forEach { (label, day) -> StartRow(label, "From " + startFormat.format(day), chosen == day) { chosen = day } }
                val custom = choices.none { it.second == chosen }
                StartRow("Pick a date", if (custom) "From " + startFormat.format(chosen) else "Any day in the last two years", custom) { picking = true }
            }
            Gap(PbSpace.s4)
            PrimaryButton(if (connecting) "Continue to Gmail" else "Save", { onPick(chosen) })
        }
    }
    if (picking) {
        val utc = java.time.ZoneOffset.UTC
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = chosen.atStartOfDay(utc).toInstant().toEpochMilli(),
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = java.time.Instant.ofEpochMilli(utcTimeMillis).atZone(utc).toLocalDate().let { it >= earliest && it <= today }
                override fun isSelectableYear(year: Int): Boolean = year in earliest.year..today.year
            })
        androidx.compose.material3.DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { state.selectedDateMillis?.let { chosen = java.time.Instant.ofEpochMilli(it).atZone(utc).toLocalDate() }; picking = false }) { androidx.compose.material3.Text("Choose") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { picking = false }) { androidx.compose.material3.Text("Cancel") } },
        ) { androidx.compose.material3.DatePicker(state) }
    }
}

@Composable
private fun StartRow(title: String, caption: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick).padding(horizontal = PbSpace.s2),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(title, PbType.bodyStrong); T(caption, PbType.caption, c.inkMuted) }
        // A filled dot in a ring for the chosen one, an empty ring otherwise.
        Box(Modifier.size(22.dp).clip(CircleShape).background(if (selected) c.ink else c.surfaceRaised), contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (selected) 8.dp else 18.dp).clip(CircleShape).background(if (selected) c.bg else c.surface))
        }
    }
}

/** Every statement found in the mail, with password entry where one is still locked. */
@Composable
fun StatementsScreen(onBack: () -> Unit, openProof: () -> Unit = {}) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    Screen(c.toneSources, "Statements", root = false, onBack = onBack) {
        item(key = "statements") { StatementsCard(step != SyncStep.Idle, full = true, openProof = openProof) }
        item(key = "add") { AddStatement() }
    }
}

/** How emails are read, the Gemini key, and reading everything again. */
@Composable
fun ReaderScreen(dao: PassbookDao, reader: Pipeline.Status, hasKey: Boolean, onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit, onBack: () -> Unit) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val queued by SyncState.queued.collectAsStateWithLifecycle()
    // A request to read stored emails that the system is holding until the phone is online. The card says so, where the unread count is.
    val waitingForNetwork = step == SyncStep.Idle && queued?.let { !it.running && !it.fetch } == true
    Screen(c.toneSources, "Email reader", root = false, onBack = onBack) {
        item(key = "reader") { ReaderCard(dao, reader, outcome?.note, hasKey, step != SyncStep.Idle, waitingForNetwork, onSaveKey, onForgetKey, onReadAgain) }
        item(key = "device") { OnDeviceCard() }
    }
}

/** Who the stored emails came from. Each sender opens its emails and what was read from them. */
@Composable
fun SendersScreen(onBack: () -> Unit, openSender: (String) -> Unit) {
    val c = LocalPb.current
    val sources = rememberSourcesDao()
    val senders by sources.senderSummaries().collectAsStateWithLifecycle(emptyList())
    Screen(c.toneSources, "Senders", root = false, onBack = onBack) {
        if (senders.isEmpty()) { item(key = "none") { EmptyState(Glyph.Mail, "No emails stored yet", "Senders appear here after the first sync, each with how many of its emails became transactions.", PbData.hues(c)[3]) }; return@Screen }
        item(key = "senders") { Card(padded = false) { senders.forEachIndexed { i, s -> if (i > 0) Rule(); SenderRow(s) { openSender(s.sender) } } } }
        item(key = "note") { T("Emails are stored as received. A reading becomes a transaction only when its amount, account digits and reference are found in the email itself.", PbType.caption, c.inkMuted) }
    }
}

@Composable
private fun SenderRow(s: SenderSummary, onClick: () -> Unit) {
    val c = LocalPb.current
    val became = listOfNotNull(
        plural(s.total, "email"),
        if (s.txns > 0) plural(s.txns, "transaction") else "no transactions",
        if (s.balances > 0) plural(s.balances, "balance") else null,
        if (s.funds > 0) plural(s.funds, "fund purchase") else null,
        if (s.unread > 0) "${s.unread} not read yet" else null,
    ).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
    ) {
        Logo(Brands.bank(s.senderName) ?: Brands.bank(s.sender), s.senderName)
        Column(Modifier.weight(1f)) {
            T(s.senderName, PbType.bodyStrong, maxLines = 1)
            T(became, PbType.caption, c.inkMuted)
            T("${s.sender} · newest ${Dates.dayMonth(s.latest)}", PbType.caption, c.inkMuted, maxLines = 1)
        }
        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
    }
}

// ---- One sender's emails ----

@Suppress("UNUSED_PARAMETER")
@Composable
fun EmailsScreen(sender: String, onBack: () -> Unit) {
    val c = LocalPb.current
    val sources = rememberSourcesDao()
    val emails by sources.emailsWithReadings(sender).collectAsStateWithLifecycle(emptyList())
    val name = emails.firstOrNull()?.email?.senderName
    Screen(c.toneSources, name ?: "Emails", root = false, onBack = onBack) {
        item(key = "sum") {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    Logo(Brands.bank(name) ?: Brands.bank(sender), name ?: sender)
                    Column(Modifier.weight(1f)) {
                        T(sender, PbType.bodyStrong, maxLines = 1)
                        T(if (emails.size >= 200) "Showing the newest 200 emails" else "${plural(emails.size, "email")}, newest first", PbType.caption, c.inkMuted)
                    }
                }
                Gap(PbSpace.s4)
                Row {
                    Field("Transactions", emails.count { it.readKind == "txn" }.toString(), Modifier.weight(1f))
                    Field("Balances, funds", emails.count { it.readKind == "balance" || it.readKind == "fund" }.toString(), Modifier.weight(1f))
                    Field("Not transactions", emails.count { it.readKind == "none" }.toString(), Modifier.weight(1f))
                }
                val waiting = emails.count { it.readKind == null }
                if (waiting > 0) { Gap(PbSpace.s3); T("${plural(waiting, "email is", "emails are")} waiting to be read at the next sync.", PbType.caption, c.stale) }
            }
        }
        items(emails, key = { "e-${it.email.id}" }) { EmailCard(it) }
    }
}

@Composable
private fun EmailCard(row: EmailWithReading) {
    val c = LocalPb.current
    val e = row.email
    var whole by rememberSaveable(e.id) { mutableStateOf(false) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(Dates.shortDateTime(e.receivedAt), PbType.caption, c.inkMuted, Modifier.weight(1f))
            when (row.readKind) {
                "txn" -> Pill("Transaction", PillTone.Ok)
                "balance" -> Pill("Balance", PillTone.Ok)
                "fund" -> Pill("Fund purchase", PillTone.Ok)
                "none" -> Pill("Not a transaction", PillTone.Neutral)
                else -> Pill("Not read yet", PillTone.Stale)
            }
        }
        Gap(PbSpace.s2)
        T(e.subject, PbType.bodyStrong)
        if (row.readKind != null && row.readKind != "none" && row.readAmountMinor != null) {
            Gap(PbSpace.s3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Amount(row.readAmountMinor, PbType.amountLg, Modifier.weight(1f), showSign = row.readKind == "txn")
                if (!row.readLast4.isNullOrEmpty()) T(Masked.digits(row.readLast4), PbType.bodyStrong, c.inkMuted)
            }
            val what = when (row.readKind) { "txn" -> row.readPayee; "fund" -> row.readScheme; else -> "Balance stated in the email" }
            if (!what.isNullOrBlank()) T(what, PbType.body, c.inkMuted, maxLines = 2)
        }
        Gap(PbSpace.s2)
        T(
            when (row.readKind) {
                null -> "Waiting to be read at the next sync."
                "none" -> "Read by ${readerName(row.readBy)} · nothing to record."
                else -> "Read by ${readerName(row.readBy)}."
            }, PbType.caption, c.inkMuted,
        )
        if (row.readAgrees == false) T("Differs from what the exact rules read. Check it against the text below.", PbType.caption, c.stale)
        Gap(PbSpace.s3)
        val long = e.body.length > 600
        Column(Modifier.animateContentSize()) {
            SourceBlock(e.sender, if (whole || !long) e.body else e.body.take(600) + " …")
        }
        if (long) {
            Box(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).clip(RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button) { whole = !whole }, contentAlignment = Alignment.CenterStart) {
                T(if (whole) "Show less" else "Show the whole email", PbType.control, c.accent)
            }
        }
    }
}

// ---- Reader ----

@Composable
private fun ReaderCard(
    dao: PassbookDao, status: Pipeline.Status, lastNote: String?, hasKey: Boolean, syncBusy: Boolean, waitingForNetwork: Boolean,
    onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit,
) {
    val c = LocalPb.current
    val counts by androidx.compose.runtime.remember(dao) { dao.readerCounts() }.collectAsStateWithLifecycle(emptyList())
    val unread by androidx.compose.runtime.remember(dao) { dao.unreadCount() }.collectAsStateWithLifecycle(0)
    val disputes by androidx.compose.runtime.remember(dao) { dao.disagreements() }.collectAsStateWithLifecycle(0)
    fun by(reader: String) = counts.filter { it.readBy == reader && it.kind != "none" }.sumOf { it.n }
    fun kind(k: String) = counts.filter { it.kind == k }.sumOf { it.n }
    var settings by rememberSaveable { mutableStateOf(false) }
    val working = status is Pipeline.Status.Working
    // The note from a run that just finished, or the one saved with the last result.
    val note = (status as? Pipeline.Status.Finished)?.note ?: if (status is Pipeline.Status.Idle) lastNote else null

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T("Email reader", PbType.heading)
                T(if (working) "Reading" else if (hasKey) "Gemini cloud, with the phone as fallback" else "On this phone", PbType.caption, c.inkMuted)
            }
            InfoButton("Email reader", listOf(
                "Readings kept: ${by("cloud")} by Gemini cloud, ${by("device")} by on-device Gemini, ${by("rules")} by the exact rules.",
                "${plural(kind("txn"), "transaction")}, ${plural(kind("balance"), "balance")} and ${plural(kind("fund"), "fund purchase")}. ${plural(kind("none"), "email was", "emails were")} not transactions" + if (unread > 0) "; $unread waiting to be read." else ".",
                "A reading becomes a transaction only when its amount, account digits and reference are found in the email itself.",
            ))
        }
        if (waitingForNetwork && unread > 0) { Gap(PbSpace.s3); Banner("Waiting for a network connection.", "The $unread unread emails are read as soon as the phone is online.") }
        if (disputes > 0) { Gap(PbSpace.s3); Banner("${plural(disputes, "reading differs", "readings differ")} from the exact rules.", "Gemini's reading is used. Check those transactions against their source text.") }
        if (note != null) { Gap(PbSpace.s3); Banner("Fallback used.", note) }

        Gap(PbSpace.s3); Rule()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { settings = !settings }.semantics { contentDescription = if (settings) "Hide reader settings" else "Show reader settings" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                T("Reader settings", PbType.control, c.accent)
                T(if (hasKey) "Gemini key saved · read again · remove key" else "Add a Gemini API key", PbType.caption, c.inkMuted)
            }
            T(if (settings) "Hide" else "Show", PbType.control, c.accent)
        }
        AnimatedVisibility(settings) { ReaderSettings(hasKey, syncBusy, onSaveKey, onForgetKey, onReadAgain) }
    }
}

@Composable
private fun ReaderSettings(hasKey: Boolean, syncBusy: Boolean, onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit) {
    val c = LocalPb.current
    var draft by remember { mutableStateOf("") }
    var confirmRemove by remember(hasKey) { mutableStateOf(false) }
    val context = LocalContext.current
    val sendStatements by app.passbook.ai.GeminiConsent.statements.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }             // the "what will be sent" question before a key is saved
    var askingStatements by remember { mutableStateOf(false) }   // the same question for statements alone, when switched on later
    if (asking) GeminiQuestion(withStatements = true, onUse = { statementsToo ->
        asking = false
        app.passbook.ai.GeminiConsent.setStatements(context, statementsToo)
        onSaveKey(draft); draft = ""
    }, onKeep = { asking = false; draft = "" })
    if (askingStatements) GeminiQuestion(withStatements = false, onUse = { askingStatements = false; app.passbook.ai.GeminiConsent.setStatements(context, true); app.passbook.sync.SyncWork.now(context, fetch = false) },
        onKeep = { askingStatements = false })
    Column(Modifier.fillMaxWidth().padding(top = PbSpace.s2)) {
        if (hasKey) {
            T("A Gemini API key is saved on this phone, encrypted. The text of your bank alert emails is sent to Google's Gemini service to be read, on every sync, including those that run in the background." +
                if (sendStatements) " So is the whole text of each statement." else "", PbType.caption, c.inkMuted)
            Gap(PbSpace.s2)
            Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).toggleable(sendStatements, role = Role.Switch, onValueChange = { on ->
                if (on) askingStatements = true else app.passbook.ai.GeminiConsent.setStatements(context, false)
            }), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = PbSpace.s3)) {
                    T("Send statements to Gemini cloud", PbType.body)
                    T(if (sendStatements) "Statement text, with account numbers and every row, is read by Gemini cloud." else "Off. Statements are opened on this phone but not read, except Canara Bank pass sheets, which the phone reads itself.", PbType.caption, c.inkMuted)
                }
                androidx.compose.material3.Switch(checked = sendStatements, onCheckedChange = null,
                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
            }
            Gap(PbSpace.s3)
            PrimaryButton(if (syncBusy) "Sync in progress" else "Read all again", onReadAgain, enabled = !syncBusy)
            Gap(PbSpace.s2)
            T("Reading again throws away every stored reading and reads all stored emails afresh. Your category choices are kept.", PbType.caption, c.inkMuted)
            Gap(PbSpace.s2)
            QuietButton("Remove key", { confirmRemove = true }, Modifier.fillMaxWidth(), danger = true)
            if (confirmRemove) androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmRemove = false },
                title = { androidx.compose.material3.Text("Remove the Gemini key?") },
                text = { androidx.compose.material3.Text("Emails and statements will no longer be read by Gemini cloud. Stored readings and your category choices are kept.") },
                confirmButton = { QuietButton("Remove", { confirmRemove = false; onForgetKey() }, danger = true) },
                dismissButton = { QuietButton("Keep", { confirmRemove = false }) },
            )
        } else {
            T("Paste a Gemini API key to use Gemini cloud as the main reader. Without one, emails are read on the phone and nothing is sent to Gemini.", PbType.caption, c.inkMuted)
            Gap(PbSpace.s3)
            EntryField(draft, { draft = it }, "Gemini API key", secret = true)
            Gap(PbSpace.s3)
            // The key is saved only after the owner has been told exactly what will leave the phone and has said yes.
            // Saving then stops any reading in progress and starts again with Gemini cloud.
            PrimaryButton("Save key and read emails", { asking = true }, enabled = draft.trim().length >= 20)
            if (draft.isNotEmpty() && draft.trim().length < 20) { Gap(PbSpace.s2); T("That looks too short to be an API key.", PbType.caption, c.stale) }
        }
    }
}

/**
 * Asked before anything goes to Gemini cloud: what is sent, to whom, how often, and what Google may do with it. Nothing is saved
 * until the owner picks "Use Gemini cloud". [withStatements] asks about alert emails, with statements as a separate choice
 * (off until switched on); without it, the question is about statements alone.
 */
@Composable
private fun GeminiQuestion(withStatements: Boolean, onUse: (statementsToo: Boolean) -> Unit, onKeep: () -> Unit) {
    val c = LocalPb.current
    var statementsToo by remember { mutableStateOf(false) }
    androidx.compose.material3.AlertDialog(onDismissRequest = onKeep, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { androidx.compose.material3.Text(if (withStatements) "Send your bank emails to Google?" else "Send your statements to Google?", style = PbType.heading) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            androidx.compose.material3.Text(
                if (withStatements) "With a key saved, Passbook sends the text of your bank alert emails to Google's Gemini service to be read. This happens on every sync, including the ones that run in the background while the app is closed."
                else "Passbook will send the whole text of each statement to Google's Gemini service to be read: account numbers, every row, and the names of what you hold. This happens on every sync that finds a new statement, including in the background.",
                style = PbType.body)
            Gap(PbSpace.s3)
            androidx.compose.material3.Text("With a free-tier key, Google may use that text to improve its products. With a paid key, it does not.", style = PbType.body)
            if (withStatements) {
                Gap(PbSpace.s3)
                Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).toggleable(statementsToo, role = Role.Switch, onValueChange = { statementsToo = it }), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PbSpace.s3)) {
                        T("Also send statements", PbType.body)
                        T("The whole text of each statement, with account numbers and every row, and the names of what you hold.", PbType.caption, c.inkMuted)
                    }
                    androidx.compose.material3.Switch(checked = statementsToo, onCheckedChange = null,
                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
                }
            }
        } },
        confirmButton = { QuietButton("Use Gemini cloud", { onUse(statementsToo) }) },
        dismissButton = { QuietButton("Keep it on this phone", onKeep) },
    )
}

/**
 * For a bank that emails a link to its statement and attaches nothing (HDFC's SmartStatement): the owner downloads the PDF from
 * the bank's page and adds it here. It is then read and checked exactly like an attached one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AddStatement() {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val accounts by remember(host) { host.db.dao().accounts() }.collectAsStateWithLifecycle(emptyList())
    val banks = remember(accounts) { accounts.filter { it.kind == "bank" || it.kind == "card" }.map { it.name.removeSuffix(" Card") }.distinct() }
    var bank by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        val forBank = bank
        if (uri == null || forBank == null) return@rememberLauncherForActivityResult
        val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "statement.pdf"
        scope.launch {
            val refusal = app.passbook.statements.Statements.addByHand(host, host.statements.dao(), uri, forBank, name)
            failed = refusal != null
            said = refusal ?: "Added. It is being opened and read now; if it needs a password, the card above will ask."
            if (refusal == null) app.passbook.sync.SyncWork.now(host, fetch = false)
        }
    }
    Card {
        T("Add a statement yourself", PbType.heading)
        Gap(PbSpace.s1)
        T("Some banks email a link to the statement and attach nothing. Open that link, download the PDF, then add it here.", PbType.caption, c.inkMuted)
        if (banks.isEmpty()) { Gap(PbSpace.s2); T("An account must be known first; it appears after the first sync.", PbType.caption, c.inkMuted); return@Card }
        Gap(PbSpace.s3)
        T("Which bank is it from?", PbType.body)
        Gap(PbSpace.s2)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            banks.forEach { b -> Chip(b, selected = b == bank, onClick = { bank = b }) }
        }
        Gap(PbSpace.s3)
        PrimaryButton("Choose the PDF", { said = null; pick.launch(arrayOf("application/pdf")) }, enabled = bank != null)
        said?.let { Gap(PbSpace.s2); T(it, PbType.caption, if (failed) c.stale else c.inkMuted) }
    }
}

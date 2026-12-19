package app.passbook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.PassbookDao
import app.passbook.sync.SyncState
import app.passbook.sync.SyncStep
import app.passbook.sync.headline
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** The pill as a screen reader says it. Null when the pill has no state to show: then it says nothing, and is not announced. */
internal fun syncPillSaid(text: String?): String? = text?.takeIf { it.isNotBlank() }?.let { "Sync status. $it" }

/** What the pill says, from what the sync really reports. Null means there is nothing worth saying (Gmail was never connected). */
internal fun syncPillText(step: SyncStep, lastSyncAt: Long?, needsApproval: Boolean, failed: Boolean, now: Long): String? = when {
    step != SyncStep.Idle -> "Syncing"
    needsApproval -> "Needs approval"
    failed -> "Sync failed"
    lastSyncAt == null -> null
    else -> {
        // Background sync runs about every 30 minutes; the wait is an estimate, so it is said as one.
        val left = 30 - (now - lastSyncAt) / 60_000L
        // Well past due means the system is holding the work back (no network, battery saver); "any minute" would then be said for days.
        when { left < -30 -> "overdue"; left <= 1 -> "any minute"; else -> "in ~$left min" }
    }
}

/**
 * What the floating pill says, or null when it is not drawn. It floats over the page above the bar, so it is there only while
 * there is something to say: a sync running or just finished, an approval waiting, a failure. The time to the next sync is in
 * the sync panel and on the sync line at the foot of Home ([SyncLine]), not drawn over Home's content.
 */
internal fun syncPill(step: SyncStep, lastSyncAt: Long?, needsApproval: Boolean, failed: Boolean, now: Long): String? = when {
    step != SyncStep.Idle || needsApproval || failed -> syncPillText(step, lastSyncAt, needsApproval, failed, now)
    lastSyncAt != null && now - lastSyncAt in 0L until JUST_SYNCED_MS -> "Synced"
    else -> null
}
// Long enough to be seen, short enough not to sit over the page: a minute of "Synced" covered the words under it on Home and
// Transactions long after anyone needed telling. The pill's clock ticks every 5 s, so it leaves 10 to 15 s after the sync.
private const val JUST_SYNCED_MS = 10_000L

private fun ago(ms: Long, now: Long): String {
    val m = (now - ms) / 60_000L
    return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 120 -> "1 hour ago"; m < 48 * 60 -> "${m / 60} hours ago"; else -> "${m / 1440} days ago" }
}

/**
 * The status capsule that floats just above the navigation bar, the same width as the bar: an hourglass for the sync and
 * the banks being read, shown only while a sync runs or has just finished, or needs the owner ([syncPill]). It slides away as a page is scrolled into and returns on the
 * way back up. Tapping it opens the sync panel.
 */
@Composable
fun SyncPill(visible: Boolean, dao: PassbookDao, onSync: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    val last by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val approval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Every few seconds, so "Synced" leaves on time.
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = System.currentTimeMillis() } }
    var panel by remember { mutableStateOf(false) }
    val failed = outcome?.ok == false
    // A run ends well after mail was fetched (reading and rebuilding follow), so "just finished" is timed from its outcome.
    val text = syncPill(step, listOfNotNull(last, outcome?.at).maxOrNull(), approval, failed, now)
    val banks = accounts.map { bankOf(it) }.distinct().take(4)

    AnimatedVisibility(visible && text != null, modifier, enter = fadeIn() + slideInVertically { it }, exit = fadeOut() + slideOutVertically { it }) {
        Row(
            // One button that says the state in words and nothing else (the bank logos are pictures). The state changes on its own
            // ("Syncing", then "Synced" or "Sync failed"), so a change is spoken once whatever is being read has finished.
            Modifier.width(288.dp).heightIn(min = PbSpace.s8).clip(CircleShape).background(c.bar).clickable(role = Role.Button, onClickLabel = "open the sync panel") { panel = true }
                // Nothing is set once there is no state to say: the pill is then on its way out, and "Sync status." with nothing
                // after it was announced as it left.
                .padding(horizontal = PbSpace.s4).clearAndSetSemantics { syncPillSaid(text)?.let { contentDescription = it; liveRegion = LiveRegionMode.Polite } },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3),
        ) {
            // The state as a mark: going, done, or needing the owner. (An hourglass stood for all three, and read as "waiting".)
            when { step != SyncStep.Idle -> Loader(22.dp, c.gain); approval || failed -> ProofMark(ProofTone.Off, 20.dp); else -> SolidTick(c.gain, c.bar, 20.dp) }
            Box(Modifier.width(1.dp).height(18.dp).background(c.borderControl.copy(alpha = 0.5f)))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                banks.forEach { name -> Logo(Brands.bank(name), name, size = 22.dp) }
            }
            T(text.orEmpty(), PbType.caption.copy(fontWeight = FontWeight.Medium), if (approval || failed) c.stale else c.inkMuted, maxLines = 1)
        }
    }
    if (panel) SyncPanel(dao, now, onSync = { onSync() }, onDismiss = { panel = false })
}

/**
 * What the sync line says: when mail was last checked and when it will be next, or the one thing that is wrong. Null before
 * the line has a state to say.
 */
internal fun syncLineText(step: SyncStep, lastSyncAt: Long?, needsApproval: Boolean, stopped: Boolean, now: Long): String = when {
    step != SyncStep.Idle -> "Syncing now"
    needsApproval -> "Waiting for your approval"
    stopped -> "Sync stopped"
    lastSyncAt == null -> "Connect Gmail in Settings"
    else -> "Last sync ${ago(lastSyncAt, now)} · Next sync " + (syncPillText(step, lastSyncAt, false, false, now) ?: "soon").replace("~", "about ")
}

/**
 * The sync's state as one quiet line at the foot of Home, where the Sources tab used to say it: Gmail and statements are set up
 * once in Settings, and from then on this line is all that needs to be seen. A tap opens the sync panel, with "Sync now".
 */
@Composable
fun SyncLine(dao: PassbookDao, onSync: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    val last by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val approval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    var panel by remember { mutableStateOf(false) }
    val wrong = approval || outcome?.ok == false
    val text = syncLineText(step, last, approval, outcome?.ok == false, now)
    Row(modifier.fillMaxWidth().clip(CircleShape).clickable(role = Role.Button, onClickLabel = "open the sync panel") { panel = true }.heightIn(min = PbSpace.s8).padding(horizontal = PbSpace.s3),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2, Alignment.CenterHorizontally)) {
        if (step != SyncStep.Idle) Loader(16.dp, c.gain) else LineIcon(if (wrong) Glyph.Alert else Glyph.Clock, if (wrong) c.stale else c.inkMuted, 16.dp, Modifier.unspoken())
        T(text, PbType.caption, if (wrong) c.stale else c.inkMuted, maxLines = 2)
    }
    if (panel) SyncPanel(dao, now, onSync = { onSync() }, onDismiss = { panel = false })
}

/**
 * How fresh everything is, in a Material bottom sheet: the same row of coins and the same state as the top of Sources, when mail was
 * last and will next be checked, a button to check now, and for each account how old its balance and its newest transaction are.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SyncPanel(dao: PassbookDao, now: Long, onSync: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalPb.current
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as PassbookApp
    val step by SyncState.step.collectAsStateWithLifecycle()
    val last by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val approval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val gmail by SyncState.gmail.collectAsStateWithLifecycle()
    val reader by SyncState.reader.collectAsStateWithLifecycle()
    val phase by SyncState.phase.collectAsStateWithLifecycle()
    val requested by SyncState.requested.collectAsStateWithLifecycle()
    val queued by SyncState.queued.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val count by remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(-1)
    val senders by remember(host) { host.db.sourcesDao().senderSummaries() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())

    // The same state as the top of Sources, worked out by the same rules, so the two never disagree.
    var tapped by remember { mutableStateOf(false) }
    val engaged = app.passbook.ui.SyncCoins.engaged(step, gmail, requested, queued)
    LaunchedEffect(tapped, engaged) { if (tapped) { if (engaged) tapped = false else { delay(8_000); tapped = false } } }
    val busy = tapped || engaged
    val connected = count > 0 || PretendSources.connected
    val hero = SourcesHero.of(connected, busy, step, gmail, reader, phase, approval, outcome, Proof.shut(docs).size, last, now)
    val reason = if (busy) null else SyncCoins.stopReason(approval, (gmail as? GmailStatus.Failed)?.what, outcome?.takeIf { !it.ok }?.let { it.failure.orEmpty() })
    val mode = SyncCoins.mode(busy, reason != null, connected)
    val mem = SyncRunMemory
    // This sheet only reads what Sources remembers of the run it watched, and the last part it saw itself.
    val watchedStop = mem.endedWith != null && mem.endedWith == outcome?.at
    val seen = remember { intArrayOf(-1) }   // the last part of this run the sheet saw
    val stoppedAt = SyncCoins.stopStage(if (watchedStop) mem.lastStage else seen[0].takeIf { it >= 0 })
    val still = reducedMotion()
    var finishing by remember { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect {
        if (busy) hero.stage?.let { seen[0] = it }
        else if (mode == SyncCoins.Mode.Idle && !finishing) seen[0] = -1
    }
    val found = if (senders.isNotEmpty()) senders.map { it.senderName to it.total }
        else if (host.demo) accounts.filter { it.kind == "bank" || it.kind == "card" }.map { SyncCoins.bankOfAccount(it.name) to 1 } else emptyList()
    val banks = SyncCoins.banks(mem.banks, found)
    val counted = when (hero.stage) {
        0 -> (gmail as? GmailStatus.Syncing)?.let { it.done to it.total }
        1 -> (reader as? app.passbook.ai.Pipeline.Status.Working)?.let { it.done to it.total }
        2 -> phase?.takeIf { it.total > 0 }?.let { it.done to it.total }
        else -> null
    }
    val shownStage = if (mode == SyncCoins.Mode.Stopped) stoppedAt else hero.stage
    val spoken = SyncCoins.spoken(mode, shownStage, banks, counted?.first, counted?.second, upToDate = hero.title == SourcesHero.UP_TO_DATE)

    // A run that ends while the sheet is open shows "Synced" for a moment before the sheet goes back to its resting card.
    var watched by remember { mutableStateOf(busy) }
    LaunchedEffect(busy) {
        if (busy) { watched = true; return@LaunchedEffect }
        if (!watched) return@LaunchedEffect
        watched = false
        if (outcome?.ok == false || approval || gmail is GmailStatus.Failed || still) return@LaunchedEffect
        finishing = true
        try {
            delay(SYNC_DONE_MS)
        } finally { finishing = false }
    }

    PbSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        // Scrolls: one block per account soon outgrows the sheet.
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            // The same card as the top of the Gmail page (SyncCard), worked out by the same rules.
            val attention = mode == SyncCoins.Mode.Stopped || approval
            val card = syncCardOf(hero, if (mode == SyncCoins.Mode.Stopped) SyncCoins.stoppedCaption(stoppedAt, reason) else last?.let { "Last sync ${ago(it, now)}" } ?: "Not synced yet",
                attention, if (approval) "Approve" else "Sync", counted, finished = finishing, added = outcome?.txnsAdded,
                stoppedAt = if (mode == SyncCoins.Mode.Stopped) stoppedAt else null, parsing = phase?.kind == app.passbook.sync.SyncPhase.Kind.Parsing)
            SyncCardView(card, spoken, { tapped = true; if (approval) onSync() else (PretendSources.sync ?: onSync)() })
            accounts.filter { it.kind != app.passbook.data.Manual.KIND_CASH }.forEach { a ->
                val newest = rows.firstOrNull { it.accountName == a.name && it.masked == a.masked }?.postedAt
                // One account, one stop: its name, then how old its balance and its newest transaction are.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.lg)).background(c.surfaceRaised).readAsOne().padding(PbSpace.s4)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        Logo(Brands.bank(a.name), a.name, size = 28.dp, modifier = Modifier.unspoken())
                        T(bankOf(a) + " ··" + a.masked, PbType.bodyStrong,
                            modifier = Modifier.says((bankOf(a) + " " + Masked.spoken(a.masked)).trim()), maxLines = 1)
                    }
                    Gap(PbSpace.s2); Rule(); Gap(PbSpace.s2)
                    Row { T(if (a.kind == "card") "Amount owed" else "Balance", PbType.body, c.inkMuted, Modifier.weight(1f)); T(a.balanceAsOf?.let { ago(it, now) } ?: "not known", PbType.bodyStrong) }
                    Row { T("Newest transaction", PbType.body, c.inkMuted, Modifier.weight(1f)); T(newest?.let { ago(it, now) } ?: "none read", PbType.bodyStrong) }
                }
            }
            val o = outcome
            if (o != null) Banner(if (o.ok) "Last sync worked." else "Last sync failed.", if (o.ok) o.headline() else o.failure.orEmpty(), if (o.ok) PillTone.Ok else PillTone.Error)
        }
    }
}



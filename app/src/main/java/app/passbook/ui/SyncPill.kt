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
 * the sync panel and on Sources, not drawn over Home's content.
 */
internal fun syncPill(step: SyncStep, lastSyncAt: Long?, needsApproval: Boolean, failed: Boolean, now: Long): String? = when {
    step != SyncStep.Idle || needsApproval || failed -> syncPillText(step, lastSyncAt, needsApproval, failed, now)
    lastSyncAt != null && now - lastSyncAt in 0L until JUST_SYNCED_MS -> "Synced"
    else -> null
}
private const val JUST_SYNCED_MS = 60_000L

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
            if (step != SyncStep.Idle) Loader(22.dp, c.gain) else LineIcon(Glyph.Hourglass, if (approval || failed) c.stale else c.gain, 20.dp)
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
    // This sheet only reads what Sources remembers of the run it watched; its own floor keeps the row from going back meanwhile.
    val sameRun = mem.running && mem.runOf == outcome?.at
    val watchedStop = mem.endedWith != null && mem.endedWith == outcome?.at
    val seen = remember { intArrayOf(0, -1) }   // the most lit this sheet showed in this run, the last part it saw
    val stoppedAt = SyncCoins.stopStage(if (watchedStop) mem.lastStage else seen[1].takeIf { it >= 0 })
    val still = reducedMotion()
    var finishing by remember { mutableStateOf(false) }
    val coins = SyncCoins.of(mode, hero.stage, hero.fraction, maxOf(seen[0], if (sameRun) mem.floor else 0), stoppedAt,
        if (watchedStop) mem.lit else seen[0], finishing)
    androidx.compose.runtime.SideEffect {
        if (busy) { seen[0] = coins.lit; hero.stage?.let { seen[1] = it } }
        else if (mode == SyncCoins.Mode.Idle && !finishing) { seen[0] = 0; seen[1] = -1 }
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

    // Open while a run goes, when it stopped, and while a finished run's end plays; otherwise the compact Gmail coin beside the words.
    val open = mode == SyncCoins.Mode.Running || mode == SyncCoins.Mode.Stopped || finishing
    val openAnim = remember { androidx.compose.animation.core.Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open, still) { if (still) openAnim.snapTo(if (open) 1f else 0f) else openAnim.animateTo(if (open) 1f else 0f, arcSpring()) }
    // A run that ends while the sheet is open: the row finishes filling, holds every coin lit with the tick, then folds onto the tick.
    // Only the picture waits; the words and the button follow the run at once.
    val arcShown = remember { ArcShown() }
    var watched by remember { mutableStateOf(busy) }
    LaunchedEffect(busy) {
        if (busy) { watched = true; return@LaunchedEffect }
        if (!watched) return@LaunchedEffect
        watched = false
        if (outcome?.ok == false || approval || gmail is GmailStatus.Failed || still) return@LaunchedEffect
        finishing = true
        try {
            kotlinx.coroutines.withTimeoutOrNull(1_500) { androidx.compose.runtime.snapshotFlow { arcShown.shown >= 0.999f }.first { it } }
            delay(SyncCoins.HOLD_MS)
        } finally { finishing = false }
    }

    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        // Scrolls: one block per account soon outgrows the sheet.
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            val align = if (open) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start
            ArcAndWords(open = { openAnim.value }, centred = open,
                arc = {
                    ProgressArc(coins, if (finishing) app.passbook.ui.workflow.Mark.Tick else SyncCoins.mark(hero.stage.takeIf { busy }, phase?.kind == app.passbook.sync.SyncPhase.Kind.Parsing), spoken,
                        mode = mode, badge = SyncCoins.badge(mode, hero), banks = if (mode == SyncCoins.Mode.Off) emptyList() else banks,
                        open = { openAnim.value }, display = arcShown)
                },
                words = {
                    T(when {
                        mode == SyncCoins.Mode.Running -> SyncCoins.stageLine(hero.stage ?: 0)
                        mode == SyncCoins.Mode.Stopped -> SyncCoins.stoppedCaption(stoppedAt, reason)
                        else -> last?.let { "Last sync ${ago(it, now)}" } ?: "Not synced yet"
                    }, PbType.body.copy(textAlign = align), if (mode == SyncCoins.Mode.Stopped) c.stale else c.inkMuted,
                        // The stage of a run, and why it stopped, are spoken as they change. "Last sync 4 min ago" is not: it ticks every minute.
                        if (mode == SyncCoins.Mode.Running || mode == SyncCoins.Mode.Stopped) Modifier.announced() else Modifier)
                    T(when { mode == SyncCoins.Mode.Running -> hero.caption; busy -> "Syncing now"; approval -> "Waiting for your approval"; mode == SyncCoins.Mode.Stopped -> "Sync stopped"; last == null -> "Connect Gmail in Sources"; else -> "Next sync " + (syncPillText(step, last, false, false, now) ?: "soon").replace("~", "about ") },
                        PbType.heading.copy(textAlign = align), modifier = Modifier.padding(top = 2.dp))
                })
            if (!busy) PrimaryButton(if (approval) "Approve Gmail access" else "Sync now", { tapped = true; if (approval) onSync() else (PretendSources.sync ?: onSync)() })
            accounts.filter { it.kind != app.passbook.data.Manual.KIND_CASH }.forEach { a ->
                val newest = rows.firstOrNull { it.accountName == a.name && it.masked == a.masked }?.postedAt
                // One account, one stop: its name, then how old its balance and its newest transaction are.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.lg)).background(c.surfaceRaised).readAsOne().padding(PbSpace.s4)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        Logo(Brands.bank(a.name), a.name, size = 28.dp, modifier = Modifier.unspoken())
                        T(bankOf(a).uppercase() + "  ··" + a.masked, PbType.bodyStrong.copy(letterSpacing = PbType.label.letterSpacing),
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

/**
 * The sheet's head: the row of coins and the two lines of words. Closed up ([open] 0) the compact coin sits beside the words, the
 * pair centred; open (1) the arc is centred above them. [open] is read during layout, so the move follows the row's own spring.
 */
@Composable
private fun ArcAndWords(open: () -> Float, centred: Boolean, arc: @Composable () -> Unit, words: @Composable () -> Unit) {
    Layout(content = {
        Box { arc() }
        Column(horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) { words() }
    }, modifier = Modifier.fillMaxWidth()) { ms, cons ->
        val o = open().coerceIn(0f, 1f)
        val gap = PbSpace.s3.toPx()
        val a = ms[0].measure(androidx.compose.ui.unit.Constraints())
        val sideW = (cons.maxWidth - a.width - gap).toInt().coerceAtLeast(0)
        val t = ms[1].measure(androidx.compose.ui.unit.Constraints(maxWidth = if (o < 0.5f) sideW else cons.maxWidth))
        val w = cons.maxWidth
        val rowH = maxOf(a.height, t.height).toFloat()
        val colH = a.height + gap + t.height
        val h = (rowH + (colH - rowH) * o).toInt()
        layout(w, h) {
            val rowX = (w - (a.width + gap + t.width)) / 2f
            fun mix(x: Float, y: Float) = (x + (y - x) * o).toInt()
            a.place(mix(rowX, (w - a.width) / 2f), mix((rowH - a.height) / 2f, 0f))
            t.place(mix(rowX + a.width + gap, (w - t.width) / 2f), mix((rowH - t.height) / 2f, a.height + gap))
        }
    }
}

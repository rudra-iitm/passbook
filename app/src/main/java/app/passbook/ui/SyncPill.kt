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
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.PassbookDao
import app.passbook.sync.SyncState
import app.passbook.sync.SyncStep
import app.passbook.sync.headline
import kotlinx.coroutines.delay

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
            Modifier.width(288.dp).height(44.dp).clip(CircleShape).background(c.bar).clickable(role = Role.Button) { panel = true }
                .padding(horizontal = PbSpace.s4).semantics(mergeDescendants = true) { contentDescription = "Sync status. " + text.orEmpty() },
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
 * How fresh everything is, in a Material bottom sheet: when mail was last and will next be checked, a button to check now,
 * and for each account how old its balance and its newest transaction are.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SyncPanel(dao: PassbookDao, now: Long, onSync: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    val last by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val approval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val busy = step != SyncStep.Idle
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        // Scrolls: one block per account soon outgrows the sheet.
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                T(last?.let { "Last sync ${ago(it, now)}" } ?: "Not synced yet", PbType.body, c.inkMuted)
                T(when { busy -> "Syncing now"; approval -> "Waiting for your approval"; last == null -> "Connect Gmail in Sources"; else -> "Next sync " + (syncPillText(step, last, false, false, now) ?: "soon").replace("~", "about ") },
                    PbType.heading, modifier = Modifier.padding(top = 2.dp))
            }
            // The same coins the Sources page shows, with the mark of what the sync is doing now.
            if (busy) app.passbook.ui.workflow.CoinArc(app.passbook.ui.workflow.OpState.Running, null,
                mark = if (step == SyncStep.Updating) app.passbook.ui.workflow.Mark.Book else app.passbook.ui.workflow.Mark.Gmail, width = 168.dp)
            else PrimaryButton(if (approval) "Approve Gmail access" else "Sync now", onSync)
            accounts.filter { it.kind != app.passbook.data.Manual.KIND_CASH }.forEach { a ->
                val newest = rows.firstOrNull { it.accountName == a.name && it.masked == a.masked }?.postedAt
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.lg)).background(c.surfaceRaised).padding(PbSpace.s4)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        Logo(Brands.bank(a.name), a.name, size = 28.dp)
                        T(bankOf(a).uppercase() + "  ··" + a.masked, PbType.bodyStrong.copy(letterSpacing = PbType.label.letterSpacing), maxLines = 1)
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

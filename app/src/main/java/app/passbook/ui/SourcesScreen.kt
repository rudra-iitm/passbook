package app.passbook.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import app.passbook.PassbookApp
import app.passbook.ai.Pipeline
import app.passbook.data.Account
import app.passbook.data.EmailWithReading
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.SenderSummary
import app.passbook.data.SourcesDao
import app.passbook.data.TxnRow
import app.passbook.statements.StatementDoc
import app.passbook.statements.Statements
import app.passbook.sync.SyncState
import app.passbook.sync.SyncStep
import app.passbook.sync.headline
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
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

private fun plural(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

private fun readerName(readBy: String?) = when (readBy) {
    "cloud" -> "Gemini cloud"; "device" -> "on-device Gemini"; "rules" -> "the exact rules"; else -> "a reader"
}

/** "today, 9:40 pm", "yesterday, 9:40 pm" or "12 Nov, 9:40 pm". */
private fun whenText(ms: Long): String {
    val full = Dates.shortDateTime(ms)
    return when (Dates.daysOld(ms)) { 0L -> "today, " + full.substringAfter(", "); 1L -> "yesterday, " + full.substringAfter(", "); else -> full }
}

/** "today", "yesterday" or "12 Nov": when a sender's newest email came. */
private fun dayText(ms: Long): String = when (Dates.daysOld(ms)) { 0L -> "today"; 1L -> "yesterday"; else -> Dates.dayMonth(ms) }

@Composable
private fun rememberSourcesDao(): SourcesDao {
    val app = LocalContext.current.applicationContext as PassbookApp
    return remember(app) { app.db.sourcesDao() }
}

/**
 * Sources answers one question: is what Passbook knows complete and current? The state of the mail sync is set alone at the top,
 * three counts sit under it, and then, account by account, which days the banks' own statements vouch for. Where the mail comes
 * from and the settings follow, quietly.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    dao: PassbookDao, status: GmailStatus, onSync: () -> Unit, reader: Pipeline.Status, hasKey: Boolean,
    openStatements: () -> Unit = {}, openReader: () -> Unit = {}, openSenders: () -> Unit = {},
    openLedger: () -> Unit = {}, openProof: (Long) -> Unit = {},
    /** Gmail and statements is a page opened from Settings; null draws it as a page of its own with no way back (previews). */
    onBack: (() -> Unit)? = null,
) {
    val c = LocalPb.current
    val sources = rememberSourcesDao()
    val host = LocalContext.current.applicationContext as PassbookApp
    // -1 and null: not read yet. A count not known is shown as a dash, never as 0.
    val count by remember(dao) { dao.emailCount() }.collectAsStateWithLifecycle(-1)
    val unread by remember(dao) { dao.unreadCount() }.collectAsStateWithLifecycle(-1)
    val latest by remember(dao) { dao.latestEmailAt() }.collectAsStateWithLifecycle(null)
    val senders by sources.senderSummaries().collectAsStateWithLifecycle(emptyList())
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle<List<Account>?>(null)
    val txns by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
    val lastSync by SyncState.lastSyncAt.collectAsStateWithLifecycle()
    val needsApproval by SyncState.needsApproval.collectAsStateWithLifecycle()
    val step by SyncState.step.collectAsStateWithLifecycle()
    val requested by SyncState.requested.collectAsStateWithLifecycle()
    val queued by SyncState.queued.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val phase by SyncState.phase.collectAsStateWithLifecycle()
    val sendStatements by app.passbook.ai.GeminiConsent.statements.collectAsStateWithLifecycle()
    val statementDocs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle<List<StatementDoc>?>(null)
    // The caption says when the next check is due, so the page's clock moves on while it is open.
    val now by produceState(System.currentTimeMillis()) { while (true) { kotlinx.coroutines.delay(20_000); value = System.currentTimeMillis() } }

    // A tap shows at once, before the activity or the system has answered. The flag lives only until real state takes over.
    var tapped by remember { mutableStateOf(false) }
    val engaged = SyncCoins.engaged(step, status, requested, queued)
    val engagedNow by rememberUpdatedState(engaged)
    LaunchedEffect(tapped) {
        if (tapped) { withTimeoutOrNull(8_000) { snapshotFlow { engagedNow }.first { it } }; tapped = false }
    }
    val busy = tapped || engaged
    // On sample data a debug launch can stand in a pretend run for the real one (see PretendSources); otherwise this is the app's sync.
    val sync = { if (!busy) { tapped = true; (PretendSources.sync ?: onSync)() } }
    val connected = count > 0 || PretendSources.connected
    val failed = status is GmailStatus.Failed || outcome?.ok == false
    // The first day wanted in the ledger. It is asked for once, before Gmail is first connected, and can be changed from Settings.
    val context = LocalContext.current
    val startDay by app.passbook.sync.SyncStart.day.collectAsStateWithLifecycle()
    var askingStart by remember { mutableStateOf(false) }
    val firstConnect = count == 0 && !needsApproval && !failed
    val extraAccounts by app.passbook.sync.GmailAccounts.extra.collectAsStateWithLifecycle()
    var accountsSheet by remember { mutableStateOf(false) }

    val docs = statementDocs.orEmpty()
    val coverage = remember(accounts, txns, statementDocs) { Coverage.perAccount(accounts, txns, statementDocs) }
    // Sample data with nothing pretended: no mail is behind what is shown, and what the owner's own Gmail last reported is not shown over it.
    val sampleOnly = host.demo && !connected
    val hero = SourcesHero.of(connected, busy, step, status, reader, phase, needsApproval, outcome, Proof.shut(docs).size, lastSync, now, sample = host.demo)
    val onAction: () -> Unit = {
        when (hero.action) {
            SourcesHero.Action.Password -> openStatements()
            // The app's own connect, never a pretend run: on sample data it leaves sample data and starts again on the owner's own ledger.
            SourcesHero.Action.Leave -> onSync()
            SourcesHero.Action.Connect -> if (firstConnect && startDay == null) askingStart = true else sync()
            else -> sync()
        }
    }

    // ---- The run: what the card shows ----
    val still = reducedMotion()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val mem = SyncRunMemory
    // True from a run's end until its finish has played: the coins stay lit to fall.
    var finishLit by remember { mutableStateOf(false) }
    val reason = if (busy || sampleOnly) null else SyncCoins.stopReason(needsApproval, (status as? GmailStatus.Failed)?.what, outcome?.takeIf { !it.ok }?.let { it.failure.orEmpty() })
    val mode = SyncCoins.mode(busy, reason != null, connected)
    // A run is the same run while the outcome it will replace stays the same; a new one starts the row from nothing.
    val sameRun = mem.running && mem.runOf == outcome?.at
    // A stop belongs to the run this page watched only if that run's outcome is the one now shown.
    val watchedStop = mem.endedWith != null && mem.endedWith == outcome?.at
    val stoppedAt = SyncCoins.stopStage(if (watchedStop) mem.lastStage else null)
    // The banks on the coins: the senders this page already lists under "Where it comes from". Sample data stores no email, so there
    // the sample accounts' banks stand in.
    val found = if (senders.isNotEmpty()) senders.map { it.senderName to it.total }
        else if (host.demo) accounts.orEmpty().filter { it.kind == "bank" || it.kind == "card" }.map { SyncCoins.bankOfAccount(it.name) to 1 } else emptyList()
    val banks = SyncCoins.banks(mem.banks, found)
    val counted = when (hero.stage) {
        0 -> (status as? GmailStatus.Syncing)?.let { it.done to it.total }
        1 -> (reader as? Pipeline.Status.Working)?.let { it.done to it.total }
        2 -> phase?.takeIf { it.total > 0 }?.let { it.done to it.total }
        else -> null
    }
    val spoken = SyncCoins.spoken(mode, if (mode == SyncCoins.Mode.Stopped) stoppedAt else hero.stage, banks, counted?.first, counted?.second, upToDate = hero.title == SourcesHero.UP_TO_DATE)

    // The tiles' figures. While a run goes they hold what they showed when it began, so its end can count up to the new ones.
    val readDocs = docs.filter { it.status == StatementDoc.READ && it.filename.isNotEmpty() && it.accountKind != Statements.HOLDINGS }
    val live = Figures(
        if (count < 0 || unread < 0) null else (count - unread), txns?.size?.minus(PretendSources.txnsHeldBack),
        if (statementDocs == null || readDocs.isEmpty()) null else readDocs.count { it.balanced == true }, if (statementDocs == null) null else readDocs.size,
    )
    androidx.compose.runtime.SideEffect {
        if (busy) {
            if (!sameRun) { mem.running = true; mem.runOf = outcome?.at; mem.frozen = live; mem.lastStage = null; mem.endedWith = null }
            if (hero.stage != null) mem.lastStage = hero.stage
        } else if (mem.running) { mem.running = false; mem.endedWith = outcome?.at }
        mem.banks = banks
    }

    // ---- The run: how its end plays ----
    // seenBusy: this page watched a run going; its end is played here. A run that ended while the page was away is simply over.
    var seenBusy by remember { mutableStateOf(busy) }
    var finish by remember { mutableStateOf<FinishRun?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(busy) {
        if (busy) { seenBusy = true; note = null; return@LaunchedEffect }
        if (!seenBusy) return@LaunchedEffect
        seenBusy = false; finishLit = true
        val frozen = mem.frozen; mem.frozen = null
        try {
            if (outcome?.ok == false || needsApproval || status is GmailStatus.Failed) return@LaunchedEffect
            val o = outcome
            val from = Figures(
                live.emails?.let { SyncCoins.countFrom(frozen?.emails, it, o?.emailsRead ?: 0) }, live.txns?.let { SyncCoins.countFrom(frozen?.txns, it, o?.txnsAdded ?: 0) },
                live.adds?.let { SyncCoins.countFrom(frozen?.adds, it, 0) }, live.docs?.let { SyncCoins.countFrom(frozen?.docs, it, 0) },
            )
            val changed = listOf(from.emails != live.emails, from.txns != live.txns, from.adds != live.adds || from.docs != live.docs)
            val run = FinishRun(from, live, changed, Animatable(if (still) 1f else 0f))
            finish = run
            // The card says what the run brought ("5 new transactions") with its divider full, and one tick is felt; meanwhile the
            // figures that changed roll up to their new values where they stand. Then the card goes back to rest.
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
            if (!still && run.anyNew) run.count.animateTo(1f, tween(700, easing = PbMotion.standard))
            kotlinx.coroutines.delay(if (still) SYNC_DONE_MS else (SYNC_DONE_MS - 700).coerceAtLeast(0))
        } finally { finish = null; finishLit = false }
    }
    LaunchedEffect(note) { if (note != null) { kotlinx.coroutines.delay(4_000); note = null } }

    // ---- Pull to sync ----
    val pull = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    val canPull = connected && !busy
    LaunchedEffect(pull, canPull) {
        if (canPull) snapshotFlow { pull.distanceFraction >= 1f }.collect { past -> if (past) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.GestureThresholdActivate) }
    }
    val heroCaption = note ?: if (mode == SyncCoins.Mode.Stopped) SyncCoins.stoppedCaption(stoppedAt, reason) else hero.caption
    val frozenNow = if (busy || mem.running) mem.frozen else null
    // A tile's figure: counting toward the new one while a run's end plays, held while a run goes, otherwise as it is. Called from
    // inside each figure, so the count redraws that figure alone.
    val counting = finish
    fun figure(pick: (Figures) -> Int?): Int? = counting?.let { f -> pick(f.to)?.let { to -> SyncCoins.countAt(pick(f.from) ?: to, to, f.count.value, still) } }
        ?: frozenNow?.let(pick) ?: pick(live)

    Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = false, state = pull, enabled = !busy, onRefresh = {
        // The same as "Sync now", with its guards: not while a run goes (pulling is off then), and nothing at all when not connected.
        if (canPull) sync()
    })) {
    Screen(c.toneSources, PlaceWords.GMAIL, root = onBack == null, onBack = onBack, trailing = { InfoButton("Gmail", info(connected, count, latest, lastSync, outcome)) }) {
        item(key = "hero") {
            // The sync as one card that keeps its size (SyncCard): its divider is the run's progress, and the figures under it move as
            // the run moves them.
            val stage = hero.stage.takeIf { busy }
            val card = syncCardOf(hero, heroCaption, hero.tone == SourcesHero.Tone.Attention && note == null, hero.action?.short, counted,
                finished = finishLit && mode == SyncCoins.Mode.Idle, added = outcome?.txnsAdded,
                stoppedAt = if (mode == SyncCoins.Mode.Stopped) stoppedAt else null, parsing = phase?.kind == app.passbook.sync.SyncPhase.Kind.Parsing)
            val addedNow = outcome?.txnsAdded?.takeIf { finishLit && it > 0 }
            SyncCardView(card, spoken, onAction, Modifier.padding(top = PbSpace.s3, bottom = PbSpace.s2)) {
                SyncFigure("Emails read", { figure { it.emails }?.toString() },
                    when {
                        stage == 0 && counted != null -> "+${counted.first} new"
                        stage == 1 && counted != null -> "+${counted.first} read"
                        count < 0 -> " "; sampleOnly -> SampleWords.NO_MAIL; !connected -> "not connected"
                        else -> "from ${plural(senders.size, "sender")}"
                    }, live = (stage == 0 && counted != null) || stage == 1, onClick = openSenders)
                SyncFigure("Transactions", { figure { it.txns }?.toString() },
                    when { addedNow != null -> "+$addedNow new"; stage == 3 -> "updating"; else -> "in the ledger" },
                    live = stage == 3 || addedNow != null, onClick = openLedger)
                SyncFigure("Statements", { val adds = figure { it.adds }; val total = figure { it.docs }; if (adds == null || total == null) null else "$adds of $total" },
                    when {
                        stage == 2 && counted != null -> "${counted.first} of ${counted.second} opened"
                        stage == 2 -> "reading"
                        statementDocs != null && readDocs.isEmpty() -> "none read yet"
                        statementDocs != null && (live.adds ?: 0) < readDocs.size -> "${readDocs.size - (live.adds ?: 0)} don't add up"
                        else -> "add up"
                    }, live = stage == 2, onClick = openStatements)
            }
        }
        coverage(coverage, openProof, openStatements)
        // Sample data has no mail behind it, so there are no senders to list and none of the owner's own Gmail settings.
        if (!sampleOnly) item(key = "from") { WhereFrom(senders, connected, openSenders) }
        if (!host.demo) item(key = "settings") {
            Column {
                T("Settings", PbType.caption.copy(fontWeight = FontWeight.Medium), c.inkMuted, Modifier.padding(start = PbSpace.s4, top = PbSpace.s3, bottom = PbSpace.s2).semantics { heading() })
                Card(padded = false) {
                    SettingLine(Glyph.Clock, "Start from", StartFrom.value(startDay?.let { startFormat.format(it) }, connecting = firstConnect), { askingStart = true })
                    if (connected) {
                        Rule(Modifier.padding(start = 52.dp))
                        SettingLine(Glyph.Person, "Gmail accounts", if (extraAccounts.isEmpty()) "One. Add another if your banks write to a second address." else "${extraAccounts.size + 1} accounts", { accountsSheet = true })
                    }
                }
            }
        }
    }
    }
    if (accountsSheet) PbSheet(onDismissRequest = { accountsSheet = false }, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
            Heading("Gmail accounts")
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

/** What the (i) beside the page's title says about Gmail. */
private fun info(connected: Boolean, count: Int, latest: Long?, lastSync: Long?, outcome: app.passbook.sync.SyncOutcome?): List<String> = buildList {
    add("Read-only access to mail from your banks and Groww. Nothing is sent, changed or deleted in your mailbox.")
    if (connected) {
        add("${plural(count, "email")} stored on this phone. Newest: ${latest?.let { Dates.shortDateTime(it) } ?: "none yet"}.")
        add("Last checked ${lastSync?.let { whenText(it) } ?: "not yet"}. Checked in the background about every 30 minutes while there is a network.")
        outcome?.let { o -> add("Last run, ${whenText(o.at)}: ${o.headline()}." + (o.failureDetail?.takeIf { !o.ok && it.isNotBlank() }?.let { " $it" } ?: "")) }
        outcome?.note?.let { add("Fallback used: $it") }
    }
    add("Pull down on this page to sync.")
}

/** The tiles' three figures: emails read, transactions, and statements that add up of those read. Null: not known yet. */
internal data class Figures(val emails: Int?, val txns: Int?, val adds: Int?, val docs: Int?)

/** A run's end as it plays: each figure counting [from] to [to]. */
internal class FinishRun(val from: Figures, val to: Figures, changed: List<Boolean>, val count: Animatable<Float, *>) {
    val anyNew = changed.any { it }
}

/**
 * What the page remembers of the run it last watched, kept while the app runs so leaving the tab and coming back keeps the row where
 * it was. Presentation only: nothing here is read by the sync.
 */
internal object SyncRunMemory {
    var running = false
    var runOf: Long? = null          // the outcome the run will replace
    var endedWith: Long? = null      // the outcome it left
    var lastStage: Int? = null
    var frozen: Figures? = null
    var banks: List<String> = emptyList()
}

// ---- Coverage ----


/** [results] is null until the accounts, transactions and statements have been read. */
private fun androidx.compose.foundation.lazy.LazyListScope.coverage(results: Map<Account, Coverage.Result>?, openProof: (Long) -> Unit, openStatements: () -> Unit) {
    item(key = "coverage-head") {
        val c = LocalPb.current
        Column(Modifier.padding(top = PbSpace.s3)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Coverage", PbType.section, modifier = Modifier.weight(1f).semantics { heading() })
                QuietButton("All statements", openStatements)
            }
            T("Which days each account's own statements vouch for.", PbType.caption, c.inkMuted)
            val kinds = results.orEmpty().values.flatMap { r -> r.segments.map { it.kind } }.toSet()
            if (kinds.isNotEmpty()) CoverageKey(kinds, Modifier.padding(top = PbSpace.s2))
        }
    }
    if (results == null) return
    if (results.isEmpty()) {
        item(key = "coverage-none") {
            Card { T("No accounts yet", PbType.heading); Gap(PbSpace.s1); T("Each bank account and card gets a line here once its first alert or statement is read.", PbType.body, LocalPb.current.inkMuted) }
        }
        return
    }
    items(results.keys.toList(), key = { "cov-${it.id}" }) { a -> CoverageCard(a, results.getValue(a)) { openProof(a.id) } }
}

/** What the line's fills mean, in the same marks the line uses. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CoverageKey(kinds: Set<Coverage.Kind>, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    @Composable fun key(label: String, fill: androidx.compose.ui.graphics.Color?) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val shape = RoundedCornerShape(3.dp)
        Box(Modifier.size(width = 14.dp, height = 8.dp).clip(shape).then(if (fill != null) Modifier.background(fill) else Modifier.border(1.dp, c.inkFaint.copy(alpha = 0.6f), shape)))
        T(label, PbType.caption, c.inkMuted, maxLines = 1)
    }
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        if (Coverage.Kind.AddsUp in kinds) key("Adds up", c.gain)
        if (Coverage.Kind.Off in kinds) key("Does not add up", c.stale)
        if (Coverage.Kind.Unchecked in kinds) key("No totals to check", c.inkMuted.copy(alpha = 0.55f))
        if (Coverage.Kind.Uncovered in kinds) key("Alerts only", null)
    }
}

@Composable
internal fun CoverageCard(a: Account, r: Coverage.Result, onClick: () -> Unit) {
    val c = LocalPb.current
    val tone = when {
        r.segments.any { it.kind == Coverage.Kind.Off } -> ProofTone.Off
        r.segments.any { it.kind == Coverage.Kind.AddsUp } -> ProofTone.Ok
        else -> ProofTone.Unknown
    }
    Card(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Logo(Brands.bank(a.name), a.name, modifier = Modifier.unspoken())
            Column(Modifier.weight(1f)) {
                T(a.name, PbType.bodyStrong, maxLines = 2)
                T((if (a.kind == "card") "Card " else "Account ") + Masked.digits(a.masked), PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
            }
            ProofMark(tone, 20.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f))
            LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
        }
        if (r.from != null && r.to != null) {
            Gap(PbSpace.s4)
            CoverageLine(r, r.caption)
        }
        Gap(PbSpace.s3)
        // Said once to TalkBack, by the line above.
        T(r.caption, PbType.caption, c.inkMuted, Modifier.clearAndSetSemantics { })
    }
}

/**
 * The timeline: the whole span as a hollow track, each stretch a statement vouches for filled (teal where it adds up, amber where
 * it does not, muted where it gives no totals), cut at each month with the month's name beneath. The fills sweep in from the left
 * the first time it is drawn. Its spoken description is the caption.
 */
@Composable
private fun CoverageLine(r: Coverage.Result, description: String) {
    val c = LocalPb.current
    val from = r.from ?: return; val to = r.to ?: return
    val calm = reducedMotion()
    // Swept in once: a card scrolled away and back keeps its line drawn.
    var seen by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { Animatable(if (calm || seen) 1f else 0f) }
    LaunchedEffect(Unit) { if (reveal.value < 1f) reveal.animateTo(1f, tween(PbMotion.long * 2, easing = PbMotion.standard)); seen = true }
    val measurer = rememberTextMeasurer()
    val labelStyle = PbType.label.copy(color = c.inkMuted, letterSpacing = 0.02.sp)
    val density = LocalDensity.current
    val labelH = with(density) { measurer.measure("Sep", labelStyle).size.height.toDp() }
    val track = 10.dp
    val months = remember(from, to) { generateSequence(YearMonth.from(from)) { it.plusMonths(1) }.takeWhile { !it.isAfter(YearMonth.from(to)) }.toList() }
    val crossesYear = from.year != to.year
    Canvas(Modifier.fillMaxWidth().height(track + PbSpace.s2 + labelH).semantics { contentDescription = description }) {
        val w = size.width; val th = track.toPx(); val total = r.days.toFloat()
        fun x(d: LocalDate) = (ChronoUnit.DAYS.between(from, d).toFloat() / total * w).coerceIn(0f, w)
        val radius = CornerRadius(th / 2)
        val line = 1.dp.toPx()
        drawRoundRect(c.inkFaint.copy(alpha = 0.6f), topLeft = Offset(line / 2, line / 2), size = Size(w - line, th - line), cornerRadius = radius, style = Stroke(line))
        clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, w, th, radius)) }) {
            clipRect(right = w * reveal.value) {
                r.segments.forEach { s ->
                    val fill = when (s.kind) { Coverage.Kind.AddsUp -> c.gain; Coverage.Kind.Off -> c.stale; Coverage.Kind.Unchecked -> c.inkMuted.copy(alpha = 0.55f); Coverage.Kind.Uncovered -> null }
                    if (fill != null) drawRect(fill, topLeft = Offset(x(s.from), 0f), size = Size(x(s.to.plusDays(1)) - x(s.from), th))
                }
            }
            // A thin cut at each month's first day, in the card's own colour, so the line reads month by month.
            months.drop(1).forEach { m -> val mx = x(m.atDay(1)); drawLine(c.glass, Offset(mx, 0f), Offset(mx, th), 2.dp.toPx()) }
        }
        // Month names under the middle of each month's part, left out where one would run into the last one drawn.
        var lastEnd = Float.NEGATIVE_INFINITY
        val gap = 6.dp.toPx()
        months.forEach { m ->
            val a = x(maxOf(m.atDay(1), from)); val b = x(minOf(m.atEndOfMonth(), to).plusDays(1))
            val text = m.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) + if (crossesYear && (m.monthValue == 1 || m == months.first())) " ’" + (m.year % 100).toString().padStart(2, '0') else ""
            val layout = measurer.measure(text, labelStyle)
            val lw = layout.size.width.toFloat()
            val left = ((a + b) / 2 - lw / 2).coerceIn(0f, (w - lw).coerceAtLeast(0f))
            if (left >= lastEnd + gap) { drawText(layout, topLeft = Offset(left, th + PbSpace.s2.toPx())); lastEnd = left + lw }
        }
    }
}

// ---- Where the mail comes from ----

@Composable
private fun WhereFrom(senders: List<SenderSummary>, connected: Boolean, openSenders: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false, onClick = openSenders) {
        Row(Modifier.padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s4, bottom = PbSpace.s1), verticalAlignment = Alignment.CenterVertically) {
            Label("Where it comes from", Modifier.weight(1f))
            LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
        }
        if (senders.isEmpty()) T(if (connected) "No bank or Groww mail stored yet." else "Once Gmail is connected, each bank and Groww appears here with how much of its mail was read.",
            PbType.body, c.inkMuted, Modifier.padding(horizontal = PbSpace.s4, vertical = PbSpace.s2))
        senders.take(4).forEach { s ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Logo(Brands.bank(s.senderName) ?: Brands.bank(s.sender), s.senderName, 36.dp, Modifier.unspoken())
                Column(Modifier.weight(1f)) {
                    T(s.senderName, PbType.bodyStrong, maxLines = 1)
                    T("${plural(s.total, "email")} · last one ${dayText(s.latest)}", PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
                }
            }
        }
        if (senders.size > 4) T("and ${plural(senders.size - 4, "more sender")}", PbType.caption, c.inkMuted, Modifier.padding(horizontal = PbSpace.s4, vertical = PbSpace.s1))
        Gap(PbSpace.s2)
    }
}

// ---- Settings ----

/** A settings line, kept quiet: a line icon rather than a tinted tile, the value under the name, a chevron. */
@Composable
private fun SettingLine(glyph: Glyph, title: String, value: String, onClick: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(start = PbSpace.s4, end = PbSpace.s3, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LineIcon(glyph, c.inkMuted, 22.dp, Modifier.padding(end = 14.dp))
        Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
            T(title, PbType.body, maxLines = 1)
            T(value, PbType.caption, c.inkMuted, maxLines = 2)
        }
        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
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
    // None picked means "Not chosen": the sync's own moving window, which stays in use until a day is picked ([StartFrom]).
    var chosen by remember { mutableStateOf(StartFrom.first(current, connecting, today)) }
    var picking by remember { mutableStateOf(false) }
    val choices = startChoices(today)
    // Opened at its full height: half-open, the button that carries on to Gmail sat below the edge of the screen.
    PbSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
            Heading("Start from")
            Gap(PbSpace.s1)
            T("Passbook reads bank mail from this day on. Earlier mail is not fetched and earlier payments are left out. You can change this later.", PbType.body, c.inkMuted)
            Gap(PbSpace.s3)
            Column(Modifier.selectableGroup()) {
                // What is in use now is the first choice and stays picked until another is, so the row's words and these choices agree
                // and Save with nothing touched changes nothing.
                if (StartFrom.offersUnchosen(current, connecting)) StartRow(StartFrom.NOT_CHOSEN, StartFrom.unchosen(), chosen == null) { chosen = null }
                choices.forEach { (label, day) -> StartRow(label, "From " + startFormat.format(day), chosen == day) { chosen = day } }
                val picked = chosen
                val custom = picked != null && choices.none { it.second == picked }
                StartRow("Pick a date", if (picked != null && custom) "From " + startFormat.format(picked) else "Any day in the last two years", custom) { picking = true }
            }
            Gap(PbSpace.s4)
            PrimaryButton(if (connecting) "Continue to Gmail" else "Save", { chosen?.let(onPick) ?: onDismiss() })
        }
    }
    if (picking) {
        val utc = java.time.ZoneOffset.UTC
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = (chosen ?: today).atStartOfDay(utc).toInstant().toEpochMilli(),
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

/** Gemini: its key, and reading everything again. With a key Gemini reads mail and statements and answers questions; without one the phone does. */
@Composable
fun ReaderScreen(dao: PassbookDao, reader: Pipeline.Status, hasKey: Boolean, onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit, onBack: () -> Unit) {
    val c = LocalPb.current
    val step by SyncState.step.collectAsStateWithLifecycle()
    val outcome by SyncState.outcome.collectAsStateWithLifecycle()
    val queued by SyncState.queued.collectAsStateWithLifecycle()
    // A request to read stored emails that the system is holding until the phone is online. The card says so, where the unread count is.
    val waitingForNetwork = step == SyncStep.Idle && queued?.let { !it.running && !it.fetch } == true
    Screen(c.toneSources, "Gemini", root = false, onBack = onBack) {
        item(key = "reader") { ReaderCard(dao, reader, hasKey, step != SyncStep.Idle, waitingForNetwork, onSaveKey, onForgetKey, onReadAgain) }
        // Without a key everything is read by the phone's own model, so whether it is ready (or can be fetched) is shown.
        if (!hasKey) item(key = "device") { OnDeviceCard() }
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
        Logo(Brands.bank(s.senderName) ?: Brands.bank(s.sender), s.senderName, modifier = Modifier.unspoken())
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
                    Logo(Brands.bank(name) ?: Brands.bank(sender), name ?: sender, modifier = Modifier.unspoken())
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

// ---- Gemini ----

@Composable
private fun ReaderCard(
    dao: PassbookDao, status: Pipeline.Status, hasKey: Boolean, syncBusy: Boolean, waitingForNetwork: Boolean,
    onSaveKey: (String) -> Unit, onForgetKey: () -> Unit, onReadAgain: () -> Unit,
) {
    val c = LocalPb.current
    val unread by androidx.compose.runtime.remember(dao) { dao.unreadCount() }.collectAsStateWithLifecycle(0)
    // The key and "Read all again" act on the owner's own key, which has no copy for sample data, so on sample data they are not offered.
    val sample = (LocalContext.current.applicationContext as? PassbookApp)?.demo == true
    var draft by remember { mutableStateOf("") }
    var confirmRemove by remember(hasKey) { mutableStateOf(false) }
    Card {
        T(if (hasKey) "Gemini is on" else "Running on this phone", PbType.heading)
        Gap(PbSpace.s1)
        T(if (hasKey) "Gemini reads your bank emails and statements, and answers your questions using your records."
            else "Emails are read and questions answered on this phone. Add your Gemini API key to have Gemini do all of it, with your records.", PbType.body, c.inkMuted)
        if (status is Pipeline.Status.Working) { Gap(PbSpace.s2); T("Reading emails now", PbType.caption, c.accent) }
        if (waitingForNetwork && unread > 0) { Gap(PbSpace.s3); Banner("Waiting for a network connection.", "The $unread unread emails are read as soon as the phone is online.") }
        Gap(PbSpace.s4)
        when {
            sample -> T(SampleWords.READER, PbType.caption, c.inkMuted)
            hasKey -> {
                PrimaryButton(if (syncBusy) "Sync in progress" else "Read all emails again", onReadAgain, enabled = !syncBusy)
                Gap(PbSpace.s2)
                QuietButton("Remove key", { confirmRemove = true }, Modifier.fillMaxWidth(), danger = true)
            }
            else -> {
                EntryField(draft, { draft = it }, "Gemini API key", secret = true)
                Gap(PbSpace.s3)
                // Saving stops any reading in progress and reads everything again with Gemini.
                PrimaryButton("Save key", { onSaveKey(draft); draft = "" }, enabled = draft.trim().length >= 20)
                if (draft.isNotEmpty() && draft.trim().length < 20) { Gap(PbSpace.s2); T("That looks too short to be an API key.", PbType.caption, c.stale) }
                Gap(PbSpace.s2)
                T(GEMINI_TERMS, PbType.caption, c.inkMuted)
            }
        }
    }
    if (confirmRemove) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmRemove = false }, containerColor = c.surface,
        title = { androidx.compose.material3.Text("Remove the Gemini key?") },
        text = { androidx.compose.material3.Text("Emails, statements and questions will be read on this phone instead. What was already read is kept.") },
        confirmButton = { QuietButton("Remove", { confirmRemove = false; onForgetKey() }, danger = true) },
        dismissButton = { QuietButton("Keep", { confirmRemove = false }) },
    )
}

/**
 * What Google's terms let it do with what is sent, as of December 2026 (aistudio.google.com/docs/terms): on the free tier the text
 * may be used to improve Google's products, on a paid key it is not. Said once, under the key field.
 */
internal const val GEMINI_TERMS = "Use a key from a Google Cloud project with billing on: with a free-tier key, Google may use what is sent to improve its products."

/**
 * For a bank that emails a link to its statement and attaches nothing (HDFC's SmartStatement): the owner downloads the PDF from
 * the bank's page and adds it here. It is then read and checked exactly like an attached one.
 */
private const val EPF_PASSBOOK = "EPF passbook"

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
            // A CAS is a holdings statement and an EPF passbook is read into a provident fund balance; anything else is a bank's or card's statement.
            val kind = when (forBank) { in app.passbook.statements.Cas.names -> app.passbook.statements.Statements.HOLDINGS; EPF_PASSBOOK -> app.passbook.statements.Statements.EPF; else -> null }
            val refusal = app.passbook.statements.Statements.addByHand(host, host.statements.dao(), uri, if (forBank == EPF_PASSBOOK) app.passbook.statements.Statements.EPFO else forBank, name, kind)
            failed = refusal != null
            said = refusal ?: "Added. It is being opened and read now; if it needs a password, the card above will ask."
            if (refusal == null) app.passbook.sync.SyncWork.now(host, fetch = false)
        }
    }
    // Folded to one line until wanted: most statements arrive by email on their own.
    var open by rememberSaveable { mutableStateOf(false) }
    Card(padded = false) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = if (open) "Hide" else "Add a statement") { open = !open }
            .padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            IconTile(Glyph.Plus, c.accent)
            Column(Modifier.weight(1f)) {
                T("Add a statement PDF", PbType.bodyStrong)
                T("When your bank sends a link instead of a file, or for a CAS or EPF passbook", PbType.caption, c.inkMuted)
            }
        }
        AnimatedVisibility(open) { Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s4)) {
        T("What is it?", PbType.body)
        Gap(PbSpace.s2)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
            (banks + listOf(app.passbook.statements.Cas.NSDL, app.passbook.statements.Cas.CDSL, EPF_PASSBOOK)).forEach { b -> Chip(b, selected = b == bank, onClick = { bank = b }) }
        }
        Gap(PbSpace.s3)
        PrimaryButton("Choose the PDF", { said = null; pick.launch(arrayOf("application/pdf")) }, enabled = bank != null)
        said?.let { Gap(PbSpace.s2); T(it, PbType.caption, if (failed) c.stale else c.inkMuted) }
        } }
    }
}

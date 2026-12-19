package app.passbook.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.shadow
import app.passbook.ui.motion.ambientLight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ask.AccountCoverage
import app.passbook.ask.AnswerText
import app.passbook.ask.AskEvent
import app.passbook.ask.AskFlow
import app.passbook.ask.AskPipeline
import app.passbook.ask.AskPrivacy
import app.passbook.ask.AskQuery
import app.passbook.ask.AskSettings
import app.passbook.ask.Block
import app.passbook.ask.CloudQueryModel
import app.passbook.ask.HoldingLine
import app.passbook.ask.Interpreter
import app.passbook.ask.Ledger
import app.passbook.ask.NanoQueryModel
import app.passbook.ask.Outcome
import app.passbook.ask.Pace
import app.passbook.ask.QueryJson
import app.passbook.ask.QueryWords
import app.passbook.ask.Rules
import app.passbook.ask.StatementSpan
import app.passbook.ask.Step
import app.passbook.ask.StepKind
import app.passbook.ask.Suggest
import app.passbook.ask.Turn
import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The conversation, kept in memory while the app runs and never written anywhere. New chat empties it. */
private object AskMemory {
    val turns = mutableStateListOf<Turn>()
    var next = 0
    /** Answers already revealed once: scrolled back into view, they are simply there, without counting up again. */
    val revealed = HashSet<Int>()
    /** The full-context conversation: its context pack and what earlier answers came to. Emptied with the turns. */
    var agent: app.passbook.ask.AgentMemory? = null
    /** "Turn on full context" is offered under a refusal once a session, not every time. */
    var offeredFull = false
    /** When each answer was worked out, by turn: an answer left standing says so once it is no longer fresh ([AskStamp]). */
    val answeredAt = androidx.compose.runtime.mutableStateMapOf<Int, Long>()
    fun clear() { turns.clear(); revealed.clear(); answeredAt.clear(); agent = null }
}

/**
 * Each holding as the Investments page values it: statement lines at their live or entered price, else funds bought by email. One
 * valued at a price older than today's comes with that price's day ([HoldingLine.olderPriceAsOf]), so an answer can say it.
 */
internal fun askHoldings(held: List<app.passbook.statements.Holding>, heldDoc: app.passbook.statements.StatementDoc?, buys: List<app.passbook.data.FundBuy>,
    prices: List<app.passbook.prices.FundPrice>, entered: Map<String, HeldValues.Entered>, today: LocalDate,
    names: Map<String, String> = app.passbook.statements.HoldingNames.names.value): List<HoldingLine> {
    if (held.isNotEmpty()) {
        val asOn = heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val since = BoughtSince.of(buys, asOn, prices, today, held)
        // Named as the Investments tab names them: the readable name where one is known, the statement's own words made tidy otherwise.
        // A line at the statement's own rate is a figure of the statement's day, handed over so the answer can say it. A live price is
        // today's and a value the owner entered is theirs: neither is an older price.
        return held.map { val v = HoldingValue(it, asOn, entered[it.isin]); HoldingLine(app.passbook.statements.HoldingNames.of(it, names), v.valueMinor, null, asOn.takeIf { !v.live && !v.yours }) } +
            (if (since.buys.isNotEmpty()) listOf(HoldingLine(app.passbook.ask.Present.SINCE, since.valueMinor, since.paidMinor)) else emptyList())
    }
    // A fund counted at a price older than today's comes with that price's day, as the Investments page says it.
    val p = app.passbook.prices.Valuation.portfolio(buys, prices, today)
    return p.holdings.map { h -> HoldingLine(h.scheme, h.valueMinor?.takeIf { h.counted }, h.investedMinor, h.navDate.takeIf { h in p.older }) }
}

/** Each read statement of each account, as the days it covers: what an answer's statement chips are made from. */
internal fun askStatements(accounts: List<Account>, docs: List<app.passbook.statements.StatementDoc>): List<StatementSpan> = accounts.flatMap { a ->
    Proof.docsFor(a, docs).filter { it.accountKind != app.passbook.statements.Statements.HOLDINGS }.mapNotNull { d ->
        val from = d.periodFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        val to = d.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
        StatementSpan(a.id, from, to)
    }
}

/**
 * Ask Passbook: questions about the owner's own money, answered on the phone from the ledger with the same rules as every other page.
 * A calm opening page of questions this ledger can answer; then a conversation where each question is a small bubble and each answer
 * is set out on the page block by block, with the real stages it went through, where its figures come from, and what to ask next.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AskScreen(dao: PassbookDao, onBack: () -> Unit, open: (String) -> Unit, initial: String = "") {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val today = remember { MoneyTime.today() }
    val reduced = reducedMotion()
    val haptic = LocalHapticFeedback.current

    // The same sources the other pages read.
    val rows by remember(dao) { dao.everyTxn() }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle<List<Account>?>(null)
    val billsDao = remember(host) { host.db.billsDao() }
    val bills by remember(billsDao) { billsDao.bills() }.collectAsStateWithLifecycle<List<app.passbook.bills.Bill>?>(null)
    val outgoing by remember(billsDao) { billsDao.outgoing() }.collectAsStateWithLifecycle<List<app.passbook.bills.BillTxn>?>(null)
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val sdao = remember(host) { host.statements.dao() }
    val docs by remember(sdao) { sdao.docs() }.collectAsStateWithLifecycle<List<app.passbook.statements.StatementDoc>?>(null)
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle<List<app.passbook.statements.Holding>?>(null)
    val heldDoc by remember(sdao) { sdao.latestHoldingsDoc() }.collectAsStateWithLifecycle(null)
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle<List<app.passbook.data.FundBuy>?>(null)
    val prices by remember(host) { host.db.priceDao().prices() }.collectAsStateWithLifecycle<List<app.passbook.prices.FundPrice>?>(null)
    val entered by HeldValues.all.collectAsStateWithLifecycle()
    val holdingNames by app.passbook.statements.HoldingNames.names.collectAsStateWithLifecycle()
    val counted = remember(rows) { rows?.filter { !it.excluded } }
    val netWorth = rememberNetWorth(dao, accounts.orEmpty(), counted.orEmpty())
    // The owner's routines, so a question can name one; matched here on the phone and never sent anywhere.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { app.passbook.data.RoutineBook.load(context); app.passbook.ask.PayeeAliases.load(context); app.passbook.statements.HoldingNames.load(context) } }
    val book by app.passbook.data.RoutineBook.state.collectAsStateWithLifecycle()
    val ledger = remember(rows, accounts, bills, outgoing, extras, docs, held, heldDoc, buys, prices, entered, netWorth, book, holdingNames) {
        val r = counted; val a = accounts
        // Every row kept goes in: the ledger counts only those that count, and an answer says how many "Not counted" ones it left out.
        if (r == null || a == null) null else Ledger(rows!!, a, today,
            tags = extras.mapValues { it.value.tags }.filterValues { it.isNotEmpty() },
            bills = if (bills != null && outgoing != null) app.passbook.bills.BillsUi.build(bills!!, outgoing!!, today, MoneyTime.zone) else null,
            netWorth = netWorth.takeIf { it.ready },
            holdings = if (held != null && buys != null && prices != null) askHoldings(held!!, heldDoc, buys!!, prices!!, entered, today, holdingNames) else null,
            coverage = Coverage.perAccount(a, r, docs)?.map { (acc, res) -> AccountCoverage(acc, res) }, routines = app.passbook.data.Routines.filedIds(book.routines, book.filed, r),
            statements = docs?.let { askStatements(a, it) }.orEmpty())
    }
    val known = remember(ledger) { ledger?.let { Rules.Known.of(it) } }

    // One rule: with a Gemini key saved, questions go to Gemini with the records needed to answer them; without one, the rules here
    // and then on-device Gemini read them.
    var hasKey by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasKey = withContext(Dispatchers.IO) { runCatching { app.passbook.ai.Secrets(context).geminiKey != null }.getOrDefault(false) } }
    val fullReady = hasKey
    val owner = ownerName()
    val interpreter = remember {
        Interpreter(listOf(NanoQueryModel(), CloudQueryModel({ runCatching { app.passbook.ai.Secrets(context).geminiKey }.getOrNull() }, { app.passbook.ai.Secrets(context).model },
            { runCatching { app.passbook.ai.Secrets(context).geminiKey != null }.getOrDefault(false) })))
    }

    val turns = AskMemory.turns
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var confirmNew by remember { mutableStateOf(false) }
    var routineDraft by remember { mutableStateOf<app.passbook.data.Routines.Routine?>(null) }
    var sheetRows by remember { mutableStateOf<List<TxnRow>?>(null) }
    val list = rememberLazyListState()
    // The conversation's tallest visible height so far: with the keyboard down, so a question keeps its place when the keyboard goes.
    var viewportPx by rememberTallest()

    fun update(id: Int, f: (Turn) -> Turn) { val i = turns.indexOfFirst { it.id == id }; if (i >= 0) turns[i] = f(turns[i]) }
    // Gemini with the owner's own key.
    val agentModel = remember { app.passbook.ask.CloudAgentModel({ runCatching { app.passbook.ai.Secrets(context).geminiKey }.getOrNull() }, { app.passbook.ai.Secrets(context).model }) }

    /** Plays a question's stages onto its turn as they come, with the page's one short, capped pause between them. */
    fun play(turn: Turn, events: Flow<AskEvent>) {
        job?.cancel()
        turns.indexOfFirst { it.thinking }.takeIf { it >= 0 }?.let { i -> turns[i] = turns[i].copy(outcome = Outcome.CantAnswer("Stopped.", emptyList(), "A newer question was asked.")) }
        turns += turn
        val pace = Pace(reduced)
        job = scope.launch {
            events.flowOn(Dispatchers.Default).collect { e ->
                val w = pace.wait(System.currentTimeMillis()); if (w > 0) delay(w)
                when (e) {
                    is AskEvent.Stage -> update(turn.id) { t -> t.copy(steps = t.steps.filter { it.key != e.step.key } + e.step) }
                    is AskEvent.Finished -> {
                        update(turn.id) { t -> t.copy(outcome = e.outcome, source = e.source, blocks = e.blocks) }
                        AskMemory.answeredAt[turn.id] = System.currentTimeMillis()
                        if ((e.outcome as? Outcome.CantAnswer)?.suggestions?.contains(AskFlow.FULL_CONTEXT) == true) AskMemory.offeredFull = true
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                }
            }
        }
    }
    fun ask(question: String) {
        val l = ledger ?: return; val k = known ?: return
        val q = question.trim(); if (q.isEmpty()) return
        // The refusal's offer of Gemini opens where its key is saved; it is not a question.
        if (q == AskFlow.FULL_CONTEXT) { open("reader"); return }
        val previous = AskFlow.lastQuery(turns.filter { !it.thinking })
        // A clarifying question still open owns the next reply.
        val pending = turns.lastOrNull { !it.thinking }?.outcome as? Outcome.Clarify
        fun onPhone() = AskPipeline.run(q, previous, today, l, interpreter, k, pending, { app.passbook.ask.PayeeAliases.add(context, it) },
            offerFullContext = false)
        if (fullReady && pending == null) {
            // Nothing the model picks is remembered; that several spellings are one person is kept only when the owner taps the chip.
            val memory = AskMemory.agent ?: app.passbook.ask.AgentMemory().also { AskMemory.agent = it }
            val agent = app.passbook.ask.AskAgent(agentModel, enabled = { true },
                // The key, every statement password and the backup password are removed wherever they appear in what is sent.
                secrets = { runCatching { app.passbook.ai.Secrets(context).all() }.getOrDefault(emptyList()) })
            play(Turn(AskMemory.next++, q, null), AskPipeline.agent(q, l, k, agent, memory, owner.ifEmpty { null }) { onPhone() })
        } else play(Turn(AskMemory.next++, q, null), onPhone())
    }
    /** A chip that is already a query: run at once, nothing to read. */
    fun run(label: String, q: AskQuery) {
        val l = ledger ?: return; val k = known ?: return
        play(Turn(AskMemory.next++, label, null), AskPipeline.chosen(q, l, k))
    }
    fun send() { val q = text; if (q.isBlank() || ledger == null) return; text = ""; ask(q) }
    fun stop() {
        job?.cancel()
        turns.indexOfFirst { it.thinking }.takeIf { it >= 0 }?.let { i -> turns[i] = turns[i].copy(outcome = Outcome.CantAnswer("Stopped.", emptyList(), "Nothing was worked out.")) }
    }
    val thinking = turns.any { it.thinking }
    val privacyNow by androidx.compose.runtime.rememberUpdatedState(if (hasKey) "Answered by Gemini from your records." else "Answered on this phone from your records.")
    val acts = remember(ledger) { AskActions(run = { l, q -> run(l, q) }, ask = { ask(it) }, open = open, rows = { sheetRows = it }, privacy = { privacyNow }) }

    // A question handed over from Search is asked once for this page, not again when the page is rebuilt (a theme change, a rotation) or after New chat.
    var handedOver by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ledger != null) { if (ledger != null && initial.isNotBlank() && !handedOver) { handedOver = true; ask(initial) } }
    // A new question scrolls up to the top of the page, so its answer unfolds below it.
    LaunchedEffect(turns.size) {
        val last = turns.lastOrNull() ?: return@LaunchedEffect
        val index = 2 * (turns.size - 1)   // each turn is two items: its question, then its answer
        if (!last.thinking) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > index + 1 }
        if (reduced) list.scrollToItem(index) else list.animateScrollToItem(index)
    }
    // The keyboard coming up keeps the newest part of the conversation in view, as it was before.
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(Unit) {
        var atEnd = true; var lastIme = -1
        snapshotFlow { ime.getBottom(density) to list.canScrollForward }.collect { (b, canMore) ->
            // Only the keyboard rising brings the end back into view; an answer growing, or the owner scrolling, never does.
            if (b != lastIme && lastIme >= 0) { if (b > lastIme && atEnd && canMore && turns.isNotEmpty()) list.scrollToItem((list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), 100_000) }
            else atEnd = !canMore
            lastIme = b
        }
    }

    // Gemini's light: at rest a slow drift and a haze behind the composer; while an answer is being worked out it floods the page and
    // turns through its hues, and settles when the answer lands.
    Box(Modifier.fillMaxSize().background(c.bg).backdrop(c).ambientLight(c, working = thinking)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            // Where every other page puts its back button and title, so moving to and from Ask nothing jumps.
            androidx.compose.runtime.CompositionLocalProvider(LocalHeaderChrome provides true) {
            Row(Modifier.fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally).padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s4).heightIn(min = PbSpace.s8),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
                IconAction(Glyph.Back, "Back", onBack, tint = c.accent, size = 22.dp)
                Column(Modifier.weight(1f).padding(start = PbSpace.s2)) {
                    T("Ask Passbook", PbType.heading, modifier = Modifier.semantics { heading() }, maxLines = 1)
                }
                if (turns.isNotEmpty()) IconAction(Glyph.Plus, "New chat", {
                    if (turns.count { it.outcome is Outcome.Answered || it.outcome is Outcome.Composed } >= 3) confirmNew = true else { job?.cancel(); AskMemory.clear() }
                }, tint = c.ink, size = 22.dp)
            }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally).onSizeChanged { viewportPx = maxOf(viewportPx, it.height) }, state = list,
                contentPadding = PaddingValues(top = PbSpace.s2, bottom = PbSpace.s5), verticalArrangement = Arrangement.spacedBy(PbSpace.s4)) {
                if (turns.isEmpty()) item(key = "opening") {
                    Opening(ledger, ownerName(), ::ask, Modifier.fillParentMaxHeight())
                }
                // The newest answer is at least a screen tall less its question, so the question can sit at the top while it unfolds.
                val viewport = with(density) { viewportPx.toDp() }
                turns.forEach { t ->
                    item(key = "q-${t.id}") { Bubble(t.question, Modifier.padding(horizontal = PbSpace.s4).then(if (reduced) Modifier else Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null))) }
                    item(key = "a-${t.id}") {
                        Box(Modifier.padding(horizontal = PbSpace.s4).then(if (t === turns.last() && viewport > 0.dp) Modifier.heightIn(min = (viewport - 160.dp).coerceAtLeast(0.dp)) else Modifier).then(if (reduced) Modifier else Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null))) {
                            AnswerArea(t, acts, reduced, saveRoutine = { routineDraft = it }, again = { ask(t.question) },
                                share = { body -> context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, body), "Share answer")) })
                        }
                    }
                }
            }
            AskInput(text, { text = it }, ::send, ::stop, ready = ledger != null, thinking = thinking)
        }
    }

    if (confirmNew) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmNew = false }, containerColor = c.surface,
        title = { Heading("Start a new chat?") },
        text = { androidx.compose.material3.Text("This conversation is only kept while the app is open; it is cleared now and not saved anywhere.", style = PbType.body, color = c.inkMuted) },
        confirmButton = { QuietButton("New chat", { confirmNew = false; job?.cancel(); AskMemory.clear() }) },
        dismissButton = { QuietButton("Keep it", { confirmNew = false }) })

    // The rows behind an answer, all of them, each opening its transaction.
    sheetRows?.let { all ->
        PbSheet(onDismissRequest = { sheetRows = null }, containerColor = c.surface, contentColor = c.ink) {
            Heading(if (all.size == 1) "1 transaction" else "${all.size} transactions", modifier = Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s2))
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = PbSpace.s6)) {
                items(all, key = { it.id }) { r -> TxnLine(r) { sheetRows = null; open("txn/${r.id}") } }
            }
        }
    }

    // "Save as a routine": the routine editor, filled in from the question; nothing is filed until Apply.
    routineDraft?.let { draft ->
        PbSheet(onDismissRequest = { routineDraft = null }, containerColor = c.surface, contentColor = c.ink,
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = PbSpace.s4).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Heading("A routine from this question", modifier = Modifier.padding(start = PbSpace.s1))
                T("It files every payment that fits, to anyone. Change what you like; nothing is filed until you apply.", PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1))
                RoutineForm(dao, draft, onDone = { routineDraft = null })
            }
        }
    }

}

@Composable
private fun ownerName(): String = Profile.name.collectAsStateWithLifecycle().value.trim().substringBefore(' ')

/**
 * The opening page, after Gemini's: the orb and one question set large and centred in the middle of the page, the greeting quiet
 * above it; the questions this ledger can answer as plain rows just above the composer, where the thumb is; and where it all
 * happens. It fills the page, so the rows sit at the bottom however tall the phone is.
 */
@Composable
private fun Opening(ledger: Ledger?, name: String, ask: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val hello = greeting(java.time.LocalTime.now().hour)
    Column(modifier.fillMaxWidth().padding(horizontal = PbSpace.s4), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f).heightIn(min = PbSpace.s6))
        app.passbook.ui.orb.AssistantOrb(app.passbook.ui.orb.OrbMood.Idle, size = 64.dp, palette = app.passbook.ui.orb.rememberOrbPalette(c.toneAsk))
        Column(Modifier.padding(top = PbSpace.s4).semantics(mergeDescendants = true) { heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
            T(if (name.isEmpty()) hello else "$hello, $name", PbType.body, c.inkMuted)
            T("What would you like to know?", PbType.titleRoot.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), c.ink, Modifier.padding(top = PbSpace.s1))
        }
        Spacer(Modifier.weight(1f).heightIn(min = PbSpace.s6))
        Column(Modifier.fillMaxWidth()) {
            if (ledger == null) repeat(4) {
                Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) { Bone(200.dp, 12.dp, Modifier.clip(CircleShape)) }
            } else {
                val cards = remember(ledger) { Suggest.cards(ledger) }
                cards.forEachIndexed { i, card -> SuggestionRow(card, cardHue(i, c)) { ask(card.question) } }
            }
        }
    }
}

/** One question of the opening list: its kind's mark in its own colour and the question, as Gemini lists its suggestions. */
@Composable
private fun SuggestionRow(card: Suggest.Card, hue: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    val c = LocalPb.current
    val glyph = when (card.kind) {
        Suggest.Kind.Category -> Glyph.Target; Suggest.Kind.Tag -> Glyph.Tag; Suggest.Kind.Payment -> Glyph.Receipt; Suggest.Kind.NetWorth -> Glyph.Wallet; Suggest.Kind.Bill -> Glyph.Calendar
        Suggest.Kind.Routine -> Glyph.Clock; Suggest.Kind.Compare -> Glyph.Chart; Suggest.Kind.Trend -> Glyph.History; Suggest.Kind.Month -> Glyph.List
    }
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(PbRadius.md)).clickable(source, androidx.compose.material3.ripple(), role = Role.Button, onClickLabel = "Ask", onClick = onClick)
        .padding(horizontal = PbSpace.s2, vertical = PbSpace.s2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        LineIcon(glyph, hue, 20.dp, Modifier.unspoken())
        T(card.question, PbType.body, c.ink, Modifier.weight(1f), maxLines = 2)
    }
}

/** The question, as the owner typed it: a compact bubble at the trailing edge. */
@Composable
private fun Bubble(text: String, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Row(modifier.fillMaxWidth().padding(top = PbSpace.s2), horizontalArrangement = Arrangement.End) {
        Box(Modifier.padding(start = 48.dp).clip(RoundedCornerShape(topStart = PbRadius.lg, topEnd = PbRadius.lg, bottomStart = PbRadius.lg, bottomEnd = PbRadius.sm))
            .background(c.surfaceRaised).padding(horizontal = PbSpace.s4, vertical = 10.dp)) {
            T(text, PbType.body, c.ink)
        }
    }
}

/**
 * What came of a question: its stages while it is worked out; then the answer, block by block, with "How I got this" folded under it,
 * and the quiet actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnswerArea(t: Turn, act: AskActions, reduced: Boolean, saveRoutine: (app.passbook.data.Routines.Routine) -> Unit, again: () -> Unit, share: (String) -> Unit) {
    val c = LocalPb.current
    val outcome = t.outcome
    val first = remember(t.id) { t.id !in AskMemory.revealed }
    var shown by remember(t.id) { mutableIntStateOf(if (first && !reduced) 0 else Int.MAX_VALUE) }
    val blocks = t.blocks.orEmpty()
    // Block by block, the first time only: a short step each, so the eye follows the answer down rather than taking it in at once.
    LaunchedEffect(t.id, outcome != null) {
        if (outcome == null) return@LaunchedEffect
        if (shown < Int.MAX_VALUE) { for (i in 0..blocks.size) { shown = i + 1; delay(45) }; shown = Int.MAX_VALUE }
        AskMemory.revealed += t.id
    }
    var how by rememberSaveable(t.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PbSpace.s4)) {
        if (outcome == null) Stepper(t.steps, live = true)
        else {
            // The stages fold into one line once the answer is in; it opens to them, the plain words and the query itself.
            HowIGotThis(t, how) { how = !how }
            val rows = (outcome as? Outcome.Answered)?.answer?.rows ?: (outcome as? Outcome.Advice)?.facts?.rows ?: (outcome as? Outcome.Composed)?.answer?.rows.orEmpty()
            when (outcome) {
                is Outcome.Clarify -> Reveal(shown > 0, reduced) {
                    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        T(outcome.question, PbType.lead)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                            val ctx = androidx.compose.ui.platform.LocalContext.current
                            outcome.choices.forEach { ch -> IconChip(ch.label, Glyph.Chevron, outlined = false, trailingGlyph = true) {
                                ch.samePerson?.let { app.passbook.ask.PayeeAliases.add(ctx, it) }
                                act.run(t.question.trimEnd('?') + " · " + ch.label, ch.query)
                            } }
                        }
                    }
                }
                is Outcome.CantAnswer -> Reveal(shown > 0, reduced) { Calm(outcome.message, if (outcome.message != AskFlow.CANT) null else "No figure is given rather than a guessed one.", outcome.note, outcome.suggestions, act) }
                is Outcome.Advice -> Reveal(shown > 0, reduced) { Calm(outcome.message, null, if (outcome.facts != null) "What your records show:" else null, emptyList(), act) }
                is Outcome.Help -> Reveal(shown > 0, reduced) { HelpBlock(outcome, act) }
                is Outcome.Said -> Reveal(shown > 0, reduced) {
                    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                        T(outcome.text, PbType.lead)
                        if (outcome.chips.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                            outcome.chips.forEach { s -> IconChip(s, Glyph.Chevron, outlined = false, trailingGlyph = true) { act.ask(s) } }
                        }
                    }
                }
                is Outcome.Answered -> {}
                is Outcome.Composed -> Reveal(shown > 0, reduced) { ComposedText(outcome, act) }
            }
            blocks.forEachIndexed { i, b ->
                Reveal(shown > i + (if (outcome is Outcome.Advice || outcome is Outcome.Composed) 1 else 0), reduced) { AnswerBlock(b, rows, act, first) }
            }
            if (outcome is Outcome.Answered) app.passbook.ask.SaveAsRoutine.from(outcome.answer.query)?.let { r ->
                Reveal(shown > blocks.size, reduced) { IconChip("Save as a routine", Glyph.Clock, outlined = true) { saveRoutine(r) } }
            }
            if (outcome !is Outcome.Clarify) Reveal(shown > blocks.size, reduced) {
                val callouts = blocks.filterIsInstance<Block.Callout>().map { it.text }
                ActionRow(t, copyText = AnswerText.of(t.question, outcome, t.source, callouts), again = again, share = share)
            }
        }
    }
}

/** A full-context answer's words: Gemini's, checked; a quiet note when they were replaced by the app's own; a question back's choices. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposedText(o: Outcome.Composed, act: AskActions) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        T(o.text, PbType.lead, c.ink)
        o.note?.let { T(it, PbType.caption, c.inkMuted) }
        o.clarify?.let { q ->
            val ctx = LocalContext.current
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                q.choices.forEach { ch -> IconChip(ch.label, Glyph.Chevron, outlined = false, trailingGlyph = true) {
                    ch.samePerson?.let { app.passbook.ask.PayeeAliases.add(ctx, it) }
                    act.run(ch.label, ch.query)
                } }
            }
        }
    }
}

@Composable
private fun Reveal(visible: Boolean, reduced: Boolean, content: @Composable () -> Unit) {
    if (reduced) { if (visible) content(); return }
    AnimatedVisibility(visible, enter = fadeIn(PbMotion.effects()) + expandVertically(PbMotion.spatial(), expandFrom = Alignment.Top), exit = fadeOut(PbMotion.effects()) + shrinkVertically(PbMotion.spatial())) { content() }
}

/** A refusal or advice: said calmly, with what can be asked instead. */
@OptIn(ExperimentalLayoutApi::class)
/** "What can you do?": one line, small groups each with a heading and example questions to tap, then the limits and where it runs. */
@Composable
private fun HelpBlock(h: Outcome.Help, act: AskActions) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s4)) {
        T(h.lead, PbType.lead)
        h.groups.forEach { g ->
            Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                T(g.title, PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), c.inkMuted, Modifier.semantics { heading() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    g.chips.forEach { s -> IconChip(s, Glyph.Chevron, outlined = false, trailingGlyph = true) { act.ask(s) } }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            T(h.limits, PbType.caption, c.inkMuted)
            act.privacy().takeIf { it.isNotEmpty() }?.let { T(it, PbType.caption, c.inkFaint) }
        }
    }
}

@Composable
private fun Calm(message: String, why: String?, note: String?, suggestions: List<String>, act: AskActions) {
    val c = LocalPb.current
    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) { LineIcon(Glyph.Info, c.inkMuted, 16.dp) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
                T(message, PbType.lead)
                why?.let { T(it, PbType.caption, c.inkMuted) }
            }
        }
        if (suggestions.isNotEmpty()) {
            T("You could ask", PbType.caption, c.inkMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                suggestions.forEach { s -> IconChip(s, Glyph.Chevron, outlined = false, trailingGlyph = true) { act.ask(s) } }
            }
        }
        note?.let { T(it, PbType.caption, c.inkFaint) }
    }
}

/** The stages, ticked as each ends. The one still going shows the app's turning coin, small; nothing else moves. */
@Composable
private fun Stepper(steps: List<Step>, live: Boolean) {
    val c = LocalPb.current
    val ordered = steps.sortedBy { it.kind.ordinal }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = if (live) "Working it out" else "Done" }) {
        ordered.forEachIndexed { i, s ->
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Column(Modifier.width(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // The glyph ticks as the stage ends: the turning coin gives way to a check, crossfaded (at once with animations off).
                    val still = reducedMotion()
                    androidx.compose.animation.Crossfade(s.live, Modifier.padding(top = 2.dp).size(20.dp), animationSpec = if (still) androidx.compose.animation.core.snap() else PbMotion.effects(), label = "step") { going ->
                        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (going) Loader(18.dp, c.accent)
                            else Box(Modifier.size(20.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { LineIcon(Glyph.Check, c.accent, 14.dp) }
                        }
                    }
                    if (i < ordered.lastIndex) Box(Modifier.padding(vertical = 2.dp).width(1.5.dp).height(18.dp).background(c.hairline.copy(alpha = 0.5f).let { if (it.alpha < 0.2f) c.inkFaint.copy(alpha = 0.35f) else it }))
                }
                Column(Modifier.weight(1f).padding(bottom = PbSpace.s1)) {
                    T(s.title, PbType.control, if (s.live) c.ink else c.inkMuted, maxLines = 2)
                    s.detail?.let { T(it, PbType.caption, c.inkFaint, maxLines = 3) }
                }
            }
        }
        if (ordered.isEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) { Loader(18.dp, c.accent); T(AskPipeline.READ, PbType.control, c.ink) }
    }
}

/** The folded stages: one line, "How I got this", that opens to the stages, the plain words of what was counted, and the query. */
@Composable
private fun HowIGotThis(t: Turn, open: Boolean, toggle: () -> Unit) {
    val c = LocalPb.current
    var json by rememberSaveable(t.id) { mutableStateOf(false) }
    val answer = (t.outcome as? Outcome.Answered)?.answer ?: (t.outcome as? Outcome.Advice)?.facts ?: (t.outcome as? Outcome.Composed)?.answer?.takeIf { it.restatement != "One transaction" }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PbRadius.md)).then(if (open) Modifier.background(c.surfaceRaised) else Modifier)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(role = Role.Button, onClickLabel = if (open) "Hide how" else "Show how", onClick = toggle).padding(horizontal = PbSpace.s2),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { LineIcon(Glyph.Check, c.accent, 14.dp) }
            T("How I got this", PbType.control, c.inkMuted, maxLines = 1)
            T(t.steps.size.let { "· $it step${if (it == 1) "" else "s"}" }, PbType.caption, c.inkFaint, Modifier.weight(1f), maxLines = 1)
            LineIcon(Glyph.Chevron, c.inkFaint, 16.dp, Modifier.then(if (open) Modifier.graphicsRotate(90f) else Modifier.graphicsRotate(0f)))
        }
        Reveal(open, reducedMotion()) {
            Column(Modifier.padding(start = PbSpace.s3, end = PbSpace.s3, bottom = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                Stepper(t.steps, live = false)
                answer?.let { a ->
                    Rule()
                    T("What was counted", PbType.label, c.inkFaint)
                    T(a.restatement, PbType.body, c.ink)
                    T("The question as Passbook ran it", PbType.label, c.inkFaint)
                    if (json) T(QueryJson.encode(a.query).toString(2), PbType.source, c.inkMuted)
                    else QueryWords.lines(a.query, MoneyTime.today()).forEach { (k, v) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) { T(k, PbType.caption, c.inkMuted, Modifier.width(104.dp)); T(v, PbType.caption, c.ink, Modifier.weight(1f)) }
                    }
                    QuietButton(if (json) "Show in words" else "Show query", { json = !json })
                }
                t.source?.let { T(it.footer, PbType.caption, c.inkFaint) }
            }
        }
    }
}

private fun Modifier.graphicsRotate(deg: Float): Modifier = this.graphicsLayer { rotationZ = deg }

/** Copy, Share, Ask again: quiet icon buttons under an answer, with how it was read at the end of the line. */
@Composable
private fun ActionRow(t: Turn, copyText: String, again: () -> Unit, share: (String) -> Unit) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var copied by remember(t.id) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconAction(if (copied) Glyph.Check else Glyph.Copy, if (copied) "Copied" else "Copy answer", { copySensitive(context, "Passbook answer", copyText); copied = true }, tint = if (copied) c.gain else c.inkMuted)
        IconAction(Glyph.Share, "Share answer", { share(copyText) })
        IconAction(Glyph.History, "Ask again", again)
        Spacer(Modifier.weight(1f))
        t.source?.let { T(it.short, PbType.caption, c.inkFaint, Modifier.padding(end = PbSpace.s1), maxLines = 1) }
    }
    // The conversation stays while the app runs, which can be days, and the records move on under it. An answer that is no longer
    // fresh says quietly when it was worked out; "Ask again" beside it works it out anew.
    val at = AskMemory.answeredAt[t.id]
    if (at != null) {
        val now by androidx.compose.runtime.produceState(System.currentTimeMillis()) { while (true) { delay(60_000); value = System.currentTimeMillis() } }
        AskStamp.label(at, now)?.let { T(it, PbType.caption, c.inkFaint, Modifier.padding(start = PbSpace.s3, bottom = PbSpace.s1), maxLines = 1) }
    }
}

/**
 * The pill the question is typed in, pinned above the keyboard: up to four lines, an inline clear, and send that turns into stop while
 * a question is being worked out. No microphone of its own: one here could send speech off the phone; the keyboard's own stays.
 * Enter on a hardware keyboard sends; Shift+Enter starts a new line.
 */
@Composable
private fun AskInput(value: String, onChange: (String) -> Unit, send: () -> Unit, stop: () -> Unit, ready: Boolean, thinking: Boolean) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(start = PbSpace.s3, end = PbSpace.s3, top = PbSpace.s1, bottom = PbSpace.s3)) {
        // Gemini's composer: a pill lifted off the light by its own tone and a soft shadow, no outline.
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).shadow(12.dp, RoundedCornerShape(30.dp), ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f), spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f))
            .clip(RoundedCornerShape(30.dp)).background(c.bar)
            .padding(start = PbSpace.s5, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.weight(1f).heightIn(min = 48.dp).padding(vertical = 13.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) T("Ask Passbook", PbType.body, c.inkFaint, maxLines = 1)
                BasicTextField(value, onChange, textStyle = PbType.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                        if (e.key == Key.Enter && !e.isShiftPressed) { if (e.type == KeyEventType.KeyDown) send(); true } else false
                    }.semantics { contentDescription = "Question" })
            }
            if (value.isNotEmpty()) IconAction(Glyph.Close, "Clear question", { onChange("") }, size = 18.dp)
            val canSend = ready && value.isNotBlank()
            val (fill, ink) = when { thinking -> c.ink to c.bg; canSend -> c.accentFill to c.onAccentFill; else -> c.surfaceRaised to c.inkFaint }
            Box(Modifier.size(PbSpace.s8).clip(CircleShape).background(fill)
                .clickable(enabled = thinking || canSend, role = Role.Button, onClickLabel = if (thinking) "Stop" else "Ask") { if (thinking) stop() else send() }
                .semantics { contentDescription = if (thinking) "Stop" else "Ask" }, contentAlignment = Alignment.Center) {
                if (thinking) Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(ink))
                else androidx.compose.foundation.Canvas(Modifier.size(20.dp).clearAndSetSemantics { }) {
                    val w = size.width; val s = 2.dp.toPx()
                    drawLine(ink, Offset(w / 2, w * 0.85f), Offset(w / 2, w * 0.15f), s, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(ink, Offset(w * 0.2f, w * 0.45f), Offset(w / 2, w * 0.15f), s, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(ink, Offset(w * 0.8f, w * 0.45f), Offset(w / 2, w * 0.15f), s, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
    }
}

/** The route that opens Ask Passbook, asking [question] at once when it is not blank. */
fun askRoute(question: String = ""): String = if (question.isBlank()) "ask" else "ask?q=" + android.net.Uri.encode(question.trim())

/** The first result when a search reads like a question. */
@Composable
internal fun AskThisRow(text: String, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false) {
        ValueRow("Ask Passbook: ${text.trim()}", "Answered from your records", onClick = onClick,
            leading = { IconTile(Glyph.Ask, c.accent) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
    }
}

/** The conversation's tallest visible height so far, in pixels: see where it is used. It starts again when the screen changes shape. */
@Composable
internal fun rememberTallest(): androidx.compose.runtime.MutableIntState {
    // Turning the phone no longer starts the activity again (the manifest handles the change in place), so nothing else resets this.
    // Left as it was, a portrait height kept in landscape padded the newest answer with about two screens of nothing to scroll through.
    // The keyboard does not change these numbers, so a question still keeps its place when the keyboard goes.
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    return remember(screen.screenWidthDp, screen.screenHeightDp) { mutableIntStateOf(0) }
}


/** The quiet line under an answer that says when it was worked out, once that is no longer plain from its being just asked. */
object AskStamp {
    /** For this long, on the day it was asked, an answer is plainly new and carries no line. */
    const val FRESH_MS = 60 * 60_000L

    /** "Worked out 8:05 am", "Worked out yesterday, 9:40 pm" or "Worked out 12 Nov, 9:40 pm"; null while the answer is fresh. */
    fun label(at: Long, now: Long, zone: java.time.ZoneId = app.passbook.data.MoneyTime.zone): String? {
        fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        if (day(at) == day(now) && now - at < FRESH_MS) return null
        return "Worked out " + SourcesHero.checked(at, now, zone)
    }
}

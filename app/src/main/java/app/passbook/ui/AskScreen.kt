package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.ask.AccountCoverage
import app.passbook.ask.AskFlow
import app.passbook.ask.AskQuery
import app.passbook.ask.AskSettings
import app.passbook.ask.Bar
import app.passbook.ask.CloudQueryModel
import app.passbook.ask.Executor
import app.passbook.ask.Figure
import app.passbook.ask.HoldingLine
import app.passbook.ask.Interpreter
import app.passbook.ask.Ledger
import app.passbook.ask.NanoQueryModel
import app.passbook.ask.Outcome
import app.passbook.ask.Rules
import app.passbook.ask.Source
import app.passbook.ask.Suggest
import app.passbook.ask.Turn
import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

/** The conversation, kept in memory while the app runs and never written anywhere. Clear empties it. */
private object AskMemory {
    val turns = mutableStateListOf<Turn>()
    var next = 0
}

/** Statement coverage per account, as the Sources page works it out (its own function is private there). */
internal fun askCoverage(accounts: List<Account>, txns: List<TxnRow>, docs: List<app.passbook.statements.StatementDoc>?): List<AccountCoverage>? {
    if (docs == null) return null
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(MoneyTime.zone).toLocalDate()
    val counted = accounts.filter { it.kind == "bank" || it.kind == "card" }
    val per = counted.associateWith { Coverage.stmts(Proof.docsFor(it, docs).filter { d -> d.accountKind != app.passbook.statements.Statements.HOLDINGS }) }
    val all = per.values.flatten()
    val from = listOfNotNull(txns.minOfOrNull { it.postedAt }?.let(::day), all.minOfOrNull { it.from }).minOrNull()
    val to = listOfNotNull(txns.maxOfOrNull { it.postedAt }?.let(::day), all.maxOfOrNull { it.to }).maxOrNull()
    return counted.map { AccountCoverage(it, Coverage.of(per.getValue(it), from, to)) }
}

/** Each holding as the Investments page values it: statement lines at their live or entered price, else funds bought by email. */
internal fun askHoldings(held: List<app.passbook.statements.Holding>, heldDoc: app.passbook.statements.StatementDoc?, buys: List<app.passbook.data.FundBuy>,
    prices: List<app.passbook.prices.FundPrice>, entered: Map<String, HeldValues.Entered>, today: LocalDate): List<HoldingLine> {
    if (held.isNotEmpty()) {
        val asOn = heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val since = BoughtSince.of(buys, asOn, prices, today, held)
        return held.map { HoldingLine(it.name, HoldingValue(it, asOn, entered[it.isin]).valueMinor, null) } +
            (if (since.buys.isNotEmpty()) listOf(HoldingLine("Bought since the statement", since.valueMinor, since.paidMinor)) else emptyList())
    }
    return app.passbook.prices.Valuation.portfolio(buys, prices, today).holdings.map { HoldingLine(it.scheme, it.valueMinor, it.investedMinor) }
}

/**
 * Ask Passbook: questions about the owner's own money, answered on the phone from the ledger with the same rules as every other page.
 * Each answer shows its figure, what was counted, and the rows behind it.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AskScreen(dao: PassbookDao, onBack: () -> Unit, open: (String) -> Unit, initial: String = "") {
    val c = LocalPb.current
    val context = LocalContext.current
    val host = context.applicationContext as PassbookApp
    val today = remember { MoneyTime.today() }
    val reduced = reducedMotion()

    // The same sources the other pages read.
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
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
    val netWorth = rememberNetWorth(dao, accounts.orEmpty(), rows.orEmpty())
    // The owner's routines, so a question can name one; matched here on the phone and never sent anywhere.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { app.passbook.data.RoutineBook.load(context) } }
    val book by app.passbook.data.RoutineBook.state.collectAsStateWithLifecycle()
    val ledger = remember(rows, accounts, bills, outgoing, extras, docs, held, heldDoc, buys, prices, entered, netWorth, book) {
        val r = rows; val a = accounts
        if (r == null || a == null) null else Ledger(r, a, today,
            tags = extras.mapValues { it.value.tags }.filterValues { it.isNotEmpty() },
            bills = if (bills != null && outgoing != null) app.passbook.bills.BillsUi.build(bills!!, outgoing!!, today, MoneyTime.zone) else null,
            netWorth = netWorth.takeIf { it.ready },
            holdings = if (held != null && buys != null && prices != null) askHoldings(held!!, heldDoc, buys!!, prices!!, entered, today) else null,
            coverage = askCoverage(a, r, docs), routines = app.passbook.data.Routines.filedIds(book.routines, book.filed, r))
    }

    // How questions are read: the rules here, then on-device Gemini, then (only when switched on) Gemini cloud.
    LaunchedEffect(Unit) { AskSettings.load(context) }
    val cloudOn by AskSettings.cloud.collectAsStateWithLifecycle()
    var hasKey by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasKey = withContext(Dispatchers.IO) { runCatching { app.passbook.ai.Secrets(context).geminiKey != null }.getOrDefault(false) } }
    val interpreter = remember {
        Interpreter(listOf(NanoQueryModel(), CloudQueryModel({ runCatching { app.passbook.ai.Secrets(context).geminiKey }.getOrNull() }, { app.passbook.ai.Secrets(context).model }, { AskSettings.cloud.value })))
    }

    val turns = AskMemory.turns
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var text by rememberSaveable { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    var routineDraft by remember { mutableStateOf<app.passbook.data.Routines.Routine?>(null) }
    val list = rememberLazyListState()

    fun replace(t: Turn) { val i = turns.indexOfFirst { it.id == t.id }; if (i >= 0) turns[i] = t }
    fun ask(question: String) {
        val l = ledger ?: return
        val q = question.trim(); if (q.isEmpty()) return
        job?.cancel(); turns.removeAll { it.thinking }
        val previous = AskFlow.lastQuery(turns)
        val turn = Turn(AskMemory.next++, q, null)
        turns += turn
        job = scope.launch {
            val r = withContext(Dispatchers.Default) { interpreter.interpret(q, previous, today, Rules.Known.of(l)) }
            val o = withContext(Dispatchers.Default) { AskFlow.outcome(r, l, previous) }
            replace(turn.copy(outcome = o, source = (r as? Interpreter.Read)?.source ?: (r as? Interpreter.Unsupported)?.source))
        }
    }
    /** A chip that is already a query: run at once, no reading needed. */
    fun run(label: String, q: AskQuery) {
        val l = ledger ?: return
        job?.cancel(); turns.removeAll { it.thinking }
        turns += Turn(AskMemory.next++, label, Executor.run(q, l), Source.Rules)
    }
    fun send() { val q = text; text = ""; ask(q) }

    // A question handed over from Search is asked once for this page, not again when the page is rebuilt (a theme change, a rotation) or after Clear.
    var handedOver by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ledger != null) { if (ledger != null && initial.isNotBlank() && !handedOver) { handedOver = true; ask(initial) } }
    LaunchedEffect(turns.size, turns.lastOrNull()?.outcome) {
        if (turns.isNotEmpty()) { val last = list.layoutInfo.totalItemsCount - 1; if (last >= 0) { if (reduced) list.scrollToItem(last) else list.animateScrollToItem(last) } }
    }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(c.bg).backdrop(c.toneHome, c)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).padding(horizontal = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Back" }) { LineIcon(Glyph.Back, c.accent) }
                T("Ask Passbook", PbType.title, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1)
                if (turns.isNotEmpty()) QuietButton("Clear", { job?.cancel(); turns.clear() })
                androidx.compose.material3.IconButton(onClick = { settings = true }, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "How questions are read" }) { LineIcon(Glyph.Gear, c.inkMuted, 22.dp) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).align(Alignment.CenterHorizontally), state = list,
                contentPadding = PaddingValues(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                if (turns.isEmpty()) {
                    item(key = "intro") {
                        Column(Modifier.padding(top = PbSpace.s3, bottom = PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                            T("Ask about your own money", PbType.section, modifier = Modifier.semantics { heading() })
                            T("Answers are worked out on this phone from your records, the same way every page counts them, and show what was counted.", PbType.body, c.inkMuted)
                        }
                    }
                    item(key = "starters") {
                        val l = ledger
                        if (l == null) Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) { repeat(3) { Bone(220.dp, 36.dp, Modifier.clip(CircleShape)) } }
                        else FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                            Suggest.starters(l).forEach { s -> Chip(s, onClick = { ask(s) }) }
                        }
                    }
                }
                items(turns, key = { it.id }) { t ->
                    Box(if (reduced) Modifier else Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = null)) {
                        TurnCard(t, ask = ::ask, run = ::run, open = open, cancel = { job?.cancel(); turns.removeAll { it.id == t.id } }, saveRoutine = { routineDraft = it })
                    }
                }
            }
            AskInput(text, { text = it }, ::send, enabled = ledger != null)
        }
    }

    // "Save as a routine": the routine editor, filled in from the question; nothing is filed until Apply.
    routineDraft?.let { draft ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { routineDraft = null }, containerColor = c.surface, contentColor = c.ink,
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s4).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                T("A routine from this question", PbType.section, modifier = Modifier.padding(start = PbSpace.s1))
                T("It files every payment that fits, to anyone. Change what you like; nothing is filed until you apply.", PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1))
                RoutineForm(dao, draft, onDone = { routineDraft = null })
            }
        }
    }

    if (settings) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { settings = false }, containerColor = c.surface) {
        Column(Modifier.padding(start = PbSpace.s5, end = PbSpace.s5, bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T("How questions are read", PbType.section)
            T("1. On this phone, by fixed rules. Works offline on every phone.", PbType.body, c.inkMuted)
            T("2. By on-device Gemini, when this phone has it. Nothing leaves the phone.", PbType.body, c.inkMuted)
            T("3. By Gemini cloud, only if you turn it on below.", PbType.body, c.inkMuted)
            T("Whichever reads it, the figures are always worked out on this phone from your records. No model sees them.", PbType.caption, c.inkMuted)
            AskCloudRow(cloudOn, hasKey) { AskSettings.set(context, it) }
        }
    }
}

/**
 * The switch for letting Gemini cloud read questions, with exactly what is sent. A Settings page may place this row as it is.
 * It cannot be turned on without a saved Gemini key.
 */
@Composable
fun AskCloudRow(on: Boolean, hasKey: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = hasKey || on, role = androidx.compose.ui.semantics.Role.Switch) { onChange(!on) }.padding(vertical = PbSpace.s2),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Column(Modifier.weight(1f)) {
            T(AskSettings.TITLE, PbType.bodyStrong)
            T(AskSettings.CONSENT, PbType.caption, c.inkMuted)
            if (!hasKey && !on) T("Save your Gemini key under Reader first.", PbType.caption, c.stale)
        }
        androidx.compose.material3.Switch(checked = on, onCheckedChange = if (hasKey || on) onChange else null, enabled = hasKey || on,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
    }
}

@Composable
private fun AskInput(value: String, onChange: (String) -> Unit, send: () -> Unit, enabled: Boolean) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(horizontal = PbSpace.s4, vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Box(Modifier.weight(1f).heightIn(min = PbSpace.s8).clip(RoundedCornerShape(24.dp)).background(c.surfaceRaised).padding(horizontal = PbSpace.s4, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) T("Ask about your money", PbType.body, c.inkFaint, maxLines = 1)
            BasicTextField(value, onChange, textStyle = PbType.body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, capitalization = KeyboardCapitalization.Sentences),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Question" })
        }
        val ready = enabled && value.isNotBlank()
        Box(Modifier.size(PbSpace.s8).clip(CircleShape).background(if (ready) c.ink else c.surfaceRaised)
            .clickable(enabled = ready, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Ask") { send() }
            .semantics { contentDescription = "Ask" }, contentAlignment = Alignment.Center) {
            val tint = if (ready) c.bg else c.inkFaint
            androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
                val w = size.width; val s = 2.dp.toPx()
                drawLine(tint, Offset(w / 2, w * 0.85f), Offset(w / 2, w * 0.15f), s, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, w * 0.45f), Offset(w / 2, w * 0.15f), s, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.8f, w * 0.45f), Offset(w / 2, w * 0.15f), s, StrokeCap.Round)
            }
        }
    }
}

/** One question and its answer, as a card of the app's own: the question small, the figure as the hero, then what was counted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnCard(t: Turn, ask: (String) -> Unit, run: (String, AskQuery) -> Unit, open: (String) -> Unit, cancel: () -> Unit,
    saveRoutine: (app.passbook.data.Routines.Routine) -> Unit = {}) {
    val c = LocalPb.current
    var all by remember(t.id) { mutableStateOf(false) }
    Card(padded = false) {
        Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s4, bottom = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            T(t.question, PbType.caption, c.inkMuted, maxLines = 3)
            when (val o = t.outcome) {
                null -> {
                    // The app's own loading look: a quiet skeleton where the answer will be, never a spinner.
                    Column(Modifier.clearAndSetSemantics { contentDescription = "Working it out" }, verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        Bone(160.dp, 34.dp); Bone(240.dp, 12.dp); Bone(200.dp, 12.dp)
                    }
                    QuietButton("Cancel", cancel)
                }
                is Outcome.Answered -> AnswerHead(o.answer, all, run)
                is Outcome.Clarify -> {
                    T(o.question, PbType.heading, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        o.choices.forEach { ch -> Chip(ch.label, onClick = { run(t.question.trimEnd('?') + " · " + ch.label, ch.query) }) }
                    }
                }
                is Outcome.CantAnswer -> {
                    T(o.message, PbType.heading, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (o.message != AskFlow.CANT) T("No figure is given rather than a guessed one.", PbType.caption, c.inkMuted)
                    if (o.suggestions.isNotEmpty()) {
                        T("You could ask", PbType.caption, c.inkMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) { o.suggestions.forEach { s -> PromptChip(s, onClick = { ask(s) }) } }
                    }
                    o.note?.let { T(it, PbType.caption, c.inkFaint) }
                }
                is Outcome.Advice -> {
                    T(o.message, PbType.body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    o.facts?.let { f -> T("What your records show", PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2)); AnswerHead(f, all, run) }
                }
            }
        }
        val answer = (t.outcome as? Outcome.Answered)?.answer ?: (t.outcome as? Outcome.Advice)?.facts
        if (answer != null) {
            // The rows behind the figure, each opening its transaction. "Not counted" rows never reach an answer.
            AskFlow.shown(answer.rows, all).forEach { r -> TxnLine(r) { open("txn/${r.id}") } }
            val more = maxOf(answer.rows.size, answer.items.size)
            if (more > AskFlow.SHOWN && !all) QuietButton("Show all $more", { all = true }, Modifier.padding(horizontal = PbSpace.s2))
            // A question that reads like a routine (times of day and an amount range) can become one.
            if (t.outcome is Outcome.Answered) app.passbook.ask.SaveAsRoutine.from(answer.query)?.let { r ->
                QuietButton("Save as a routine", { saveRoutine(r) }, Modifier.padding(horizontal = PbSpace.s2))
            }
        }
        if (t.outcome != null && t.source != null && t.outcome is Outcome.Answered) {
            Rule()
            T(t.source.footer, PbType.caption, c.inkFaint, Modifier.padding(horizontal = PbSpace.s4, vertical = PbSpace.s2))
        }
    }
}

@Composable
private fun AnswerHead(a: app.passbook.ask.Answer, all: Boolean, run: (String, AskQuery) -> Unit) {
    val c = LocalPb.current
    // The figure, what it is, and what was counted read as one sentence.
    Column(Modifier.clearAndSetSemantics { contentDescription = a.sentence; liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
        a.heroLabel?.let { T(it, PbType.cardTitle, c.ink, maxLines = 2) }
        when (val f = a.figure) {
            is Figure.Money -> Amount(f.minor, PbType.amountLg, showSign = f.signed && f.minor > 0, showPaise = f.minor % 100 != 0L)
            is Figure.Count -> Row(verticalAlignment = Alignment.Bottom) {
                T(Money.groupIndian(f.n.toLong()), PbType.amountLg.copy(fontFeatureSettings = "tnum"))
                T(" " + f.noun, PbType.body, c.inkMuted, Modifier.padding(bottom = 6.dp))
            }
            is Figure.Words -> T(f.text, PbType.title)
        }
        T(a.restatement, PbType.caption, c.inkMuted)
    }
    a.note?.let { T(it, PbType.caption, c.stale) }
    if (a.bars.size >= 2) AskBars(a.bars)
    (if (all) a.items else a.items.take(AskFlow.SHOWN)).forEach { item ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (item.ask != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { run(item.label, item.ask) } else Modifier).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Column(Modifier.weight(1f)) {
                T(item.label, PbType.bodyStrong, maxLines = 2)
                item.detail?.let { d -> T(d, PbType.caption, c.inkMuted, maxLines = 3) }
            }
            item.minor?.let { m -> Amount(m, PbType.rowAmount, showPaise = m % 100 != 0L) }
        }
    }
}

/** A small bar chart for a trend or a comparison: one ink bar per period, the newest in the accent, labelled below. Spending is never coloured as gain or loss. */
@Composable
private fun AskBars(bars: List<Bar>) {
    val c = LocalPb.current
    val peak = bars.maxOf { abs(it.minor) }.coerceAtLeast(1L).toFloat()
    Row(Modifier.fillMaxWidth().padding(vertical = PbSpace.s2).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        bars.forEachIndexed { i, b ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                T(Money.short(b.minor), PbType.label, c.inkMuted, maxLines = 1)
                Box(Modifier.padding(vertical = 4.dp).width(22.dp).height(4.dp + 88.dp * (abs(b.minor) / peak)).clip(RoundedCornerShape(6.dp))
                    .background(if (i == bars.lastIndex && bars.size > 2 || i == 0 && bars.size == 2) c.accent else c.ink.copy(alpha = if (b.minor < 0) 0.25f else 0.5f)))
                T(b.label, PbType.label, c.inkMuted, maxLines = 1)
            }
        }
    }
}

/** The route that opens Ask Passbook, asking [question] at once when it is not blank. */
fun askRoute(question: String = ""): String = if (question.isBlank()) "ask" else "ask?q=" + android.net.Uri.encode(question.trim())

/** Search's two modes. Ask opens Ask Passbook with whatever was typed. */
@Composable
internal fun SearchAskModes(onAsk: () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics { }, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        ChoiceChip("Search", true, {})
        ChoiceChip("Ask", false, onAsk)
    }
}

/** The first result when a search reads like a question. */
@Composable
internal fun AskThisRow(text: String, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false) {
        ValueRow("Ask Passbook: ${text.trim()}", "Worked out on this phone from your records", onClick = onClick,
            leading = { IconTile(Glyph.Search, c.accent) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
    }
}

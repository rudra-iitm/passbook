package app.passbook.ui

import androidx.compose.ui.focus.focusRequester

import app.passbook.data.MoneyTime
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.SegmentedButton
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.room.withTransaction
import kotlinx.coroutines.launch
import app.passbook.data.decide
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.data.counted
import kotlinx.coroutines.flow.map

// ---- Ledger ----

enum class LedgerFilter(val label: String) { All("All"), Attention("To categorise"), Transfers("Transfers"), NotCounted("Not counted") }

/**
 * The rows last shown, kept for the life of the process. Coming back from a transaction, the list
 * is drawn with these straight away, so it is as long as it was and the saved scroll position still fits.
 * The database then replaces them as usual.
 */
private var lastRows: List<TxnRow>? = null

/** A filter another screen wants the list opened with. Taken once by the list, so it does not come back on a later visit. */
object LedgerRequest {
    private var filter: LedgerFilter? = null
    fun open(with: LedgerFilter) { filter = with }
    fun take(): LedgerFilter? = filter.also { filter = null }
}

/**
 * What a day's header on the Transactions list comes to, from that day's [rows] and the owner's [accounts]: [DayHeader.net] with
 * the accounts kept out of spending left out ([Tags.outOfSpend]). The list calls this and so does its test, so the header cannot
 * be worked out with those accounts forgotten on the way.
 */
internal fun dayNet(rows: List<TxnRow>, accounts: List<app.passbook.data.Account>): Long = DayHeader.net(rows, Tags.outOfSpend(accounts))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LedgerScreen(dao: PassbookDao, openTxn: (Long) -> Unit, onAdd: () -> Unit = {}) {
    val c = LocalPb.current
    // Every transaction kept: one the ledger does not count stays in its place in the list, marked so.
    val flow = remember(dao) { dao.everyTxn().map<List<TxnRow>, List<TxnRow>?> { it } }
    val loaded by flow.collectAsStateWithLifecycle(lastRows)
    val rows = loaded
    if (rows != null) lastRows = rows
    // The accounts the owner keeps out of spending: a day's net leaves their rows out, as cash flow, Home and Ask do.
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    // What the list is narrowed by. Kept across leaving and returning, and across rotation.
    var text by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LedgerFilter.All) }
    var direction by rememberSaveable { mutableStateOf(Direction.Any) }
    var span by rememberSaveable { mutableStateOf(Span.All) }
    var accountSel by rememberSaveable { mutableStateOf("") }
    var categorySel by rememberSaveable { mutableStateOf("") }
    var band by rememberSaveable { mutableStateOf(Band.Any) }
    var tagSel by rememberSaveable { mutableStateOf("") }      // tag names in lower case, ";"-separated
    var sheet by remember { mutableStateOf(false) }
    // Rows chosen by a long press, to tag many at once. Choosing ends with Back, the close button, or once an action is done.
    var chosen by remember { mutableStateOf(emptySet<Long>()) }
    var tagSheet by remember { mutableStateOf<Boolean?>(null) }      // true: add a tag, false: take one off
    var titleSheet by remember { mutableStateOf(false) }
    var categorySheet by remember { mutableStateOf(false) }
    // By purpose or by payee: the owner's choice, kept; until there is one, by purpose once anything has a title or a tag.
    val viewContext = androidx.compose.ui.platform.LocalContext.current
    var purposeSaved by remember { mutableStateOf(LedgerView.read(viewContext)) }
    val selecting = chosen.isNotEmpty()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    androidx.activity.compose.BackHandler(enabled = selecting) { chosen = emptySet() }
    val now = remember { Dates.currentMonth() }
    // Home's "To categorise" row asks for the list already narrowed to those rows.
    androidx.compose.runtime.LaunchedEffect(Unit) { LedgerRequest.take()?.let { filter = it } }
    val months = span.monthKeys(now)
    val query = LedgerQuery(text, filter, direction, accountSel.split(';').filter { it.isNotEmpty() }.toSet(), categorySel.split(';').filter { it.isNotEmpty() }.toSet(), months, band,
        tagSel.split(';').filter { it.isNotEmpty() }.toSet())

    val pairs = remember(rows) { Transfers.counterparts(rows.orEmpty().counted()) }
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val purpose = purposeSaved ?: RowLabel.purposeByDefault(extras)
    val found = remember(rows, query, extras) { rows.orEmpty().filter { r -> val x = extras[r.id]; query.matches(r, x?.let { it.title + " " + it.note + " " + it.tags.joinToString(" ") }.orEmpty(), x?.tags.orEmpty()) } }
    val tagNames = remember(rows, extras) { Tags.suggestions(rows.orEmpty(), extras) }
    // What is found can be saved as a spreadsheet, for a claim or an accountant.
    val exportContext = androidx.compose.ui.platform.LocalContext.current
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { exportContext.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(TxnCsv.of(found, extras).toByteArray()) } }
            .onFailure { app.passbook.ui.PbToast.show("The file could not be written.") }
            .onSuccess { app.passbook.ui.PbToast.show("Saved ${found.size} transactions.") }
    }
    // Month, then day within it. Grouped once per result, not on every recomposition.
    val zone = remember { MoneyTime.zone }
    val groups = remember(found) {
        found.groupBy { it.cashflowMonth }.toSortedMap(compareByDescending<String> { it })
            .mapValues { (_, list) -> list to list.groupBy { java.time.Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() } }
    }

    if (sheet) FilterSheet(
        rows.orEmpty(), filter, direction, span, query.accounts, query.categories, text, band, tagNames, query.tags, extras,
        onApply = { sh, d, sp, acc, cat, b, tg -> filter = sh; direction = d; span = sp; accountSel = acc.joinToString(";"); categorySel = cat.joinToString(";"); band = b; tagSel = tg.joinToString(";") },
        onDismiss = { sheet = false },
    )
    tagSheet?.let { adding -> TagManySheet(adding, chosen, extras, tagNames, onDone = { done -> tagSheet = null; if (done) chosen = emptySet() }) }
    if (titleSheet) TitleManySheet(chosen, extras, rows.orEmpty(), onDone = { done -> titleSheet = false; if (done) chosen = emptySet() })
    if (categorySheet) CategoryManySheet(rows.orEmpty().filter { it.id in chosen }, onDone = { done -> categorySheet = false; if (done) chosen = emptySet() })

    // Each set of filters is its own list with its own scroll position; typing in the search box does not reset it.
    Box(Modifier.fillMaxSize()) {
    key(filter, direction, span, accountSel, categorySel, band, tagSel) {
        Screen(c.toneTxn, "Transactions", root = true, collapsing = false, trailing = {
            androidx.compose.material3.FilledTonalIconButton(onClick = onAdd, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Add a transaction" },
                colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.surfaceRaised)) { LineIcon(Glyph.Plus, c.ink, 22.dp) }
        }) {
            item(key = "search") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    SearchField(text, { text = it }, Modifier.weight(1f))
                    Box {
                        androidx.compose.material3.FilledTonalIconButton(onClick = { sheet = true }, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = if (query.active > 0) "Filters, ${query.active} on" else "Filters" },
                            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = if (query.active > 0) c.ink else c.surfaceRaised)) {
                            LineIcon(Glyph.Filter, if (query.active > 0) c.bg else c.ink, 22.dp)
                        }
                    }
                }
            }
            item(key = "view") {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                    ChoiceChip("By purpose", purpose, { purposeSaved = true; LedgerView.save(viewContext, true) })
                    ChoiceChip("By payee", !purpose, { purposeSaved = false; LedgerView.save(viewContext, false) })
                }
            }
            if (query.narrowed && rows != null) item(key = "summary") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // A row that is not counted is listed but not added in.
                    val net = found.counted().sumOf { it.amountMinor }
                    T("${found.size} transaction${if (found.size == 1) "" else "s"} · net ${Money.plain(net)}", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                    QuietButton("Export", { export.launch("passbook-transactions.csv") }, enabled = found.isNotEmpty())
                    QuietButton("Clear", modifier = Modifier.named("Clear search and filters"), onClick = { text = ""; filter = LedgerFilter.All; direction = Direction.Any; span = Span.All; accountSel = ""; categorySel = ""; band = Band.Any; tagSel = "" })
                }
            }
            if (rows == null) {
                item(key = "loading-head") { MonthHeaderSkeleton() }
                items(6, key = { "loading-$it" }) { TxnCardSkeleton() }
                return@Screen
            }
            if (groups.isEmpty()) {
                item(key = "none") {
                    Card {
                        T(if (query.narrowed) "Nothing matches" else "No transactions yet", PbType.heading)
                        Gap(PbSpace.s2)
                        T(if (query.narrowed) "Try fewer words or clear a filter." else "Transactions appear here once a bank email has been read.", PbType.body, c.inkMuted)
                    }
                }
            }
            groups.forEach { (month, group) ->
                val (list, days) = group
                stickyHeader(key = "m-$month") {
                    val all = list.all { it.id in chosen }
                    MonthHeader(month, list, c.toneTxn, if (!selecting) null else ({ chosen = if (all) chosen - list.map { it.id }.toSet() else chosen + list.map { it.id } }), all)
                }
                // One card per day, rows inside it: dense enough to scan, with the date said once.
                // The month is the bank's (Indian) month and the day is the phone's: away from India one local day can sit in two
                // months, so the key carries both. Without the month, two items shared a key and the list crashed.
                days.forEach { (day, rows) ->
                    item(key = "d-$month-$day") {
                        // The day's name and what it came to, as cash flow counts it: counted rows on accounts that count towards spending,
                        // no transfers between your own accounts.
                        val net = remember(rows, accounts) { dayNet(rows, accounts) }
                        // A filter or a search that changes the list moves the days that stay into their new places and fades the rest,
                        // rather than cutting to a different list: what stayed is seen to stay.
                        Row(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = PbMotion.effectsFast()).fillMaxWidth().readAsOne().padding(start = PbSpace.s1, end = PbSpace.s1, top = PbSpace.s1), verticalAlignment = Alignment.CenterVertically) {
                            T(DayHeader.label(day, java.time.LocalDate.now(zone)), PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                            if (rows.any { !it.excluded }) Amount(net, PbType.caption.copy(fontFeatureSettings = "tnum"), showSign = true, showPaise = false, tint = c.inkMuted)
                        }
                    }
                    item(key = "dc-$month-$day") {
                        Card(Modifier.animateItem(fadeInSpec = PbMotion.effects(), placementSpec = PbMotion.spatial(), fadeOutSpec = PbMotion.effectsFast()), padded = false) {
                            rows.forEachIndexed { i, r ->
                                if (i > 0) Rule()
                                TxnRowItem(r, onClick = { if (selecting) chosen = if (r.id in chosen) chosen - r.id else chosen + r.id else openTxn(r.id) }, counterpart = pairs[r.id],
                                    tags = extras[r.id]?.tags.orEmpty(), selected = if (selecting) r.id in chosen else null, purpose = purpose, ownTitle = extras[r.id]?.title,
                                    onLongClick = { haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); chosen = if (r.id in chosen) chosen - r.id else chosen + r.id })
                            }
                        }
                    }
                }
            }
        }
    }
    if (selecting) SelectionBar(chosen, rows.orEmpty(), extras, Modifier.align(Alignment.BottomCenter), onTag = { tagSheet = true }, onUntag = { tagSheet = false }, onTitle = { titleSheet = true }, onCategory = { categorySheet = true }, onClose = { chosen = emptySet() })
    }
}

/**
 * Stays at the top while its month scrolls beneath. Its background repeats the screen's tone wash at the
 * header's own position, so it hides the cards under it without showing as a band.
 */
@Composable
private fun MonthHeader(month: String, list: List<TxnRow>, tone: Color, selectAll: (() -> Unit)? = null, allChosen: Boolean = false) {
    val c = LocalPb.current
    var top by remember { mutableFloatStateOf(0f) }
    var left by remember { mutableFloatStateOf(0f) }
    val screen = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val still = reducedMotion()
    Column(
        // A block with the medium radius, its words set in from its edge as the cards' are, so it lines up with the cards below.
        Modifier.fillMaxWidth().onGloballyPositioned { val at = it.positionInRoot(); top = at.y; left = at.x }
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md))
            .drawBehind { drawLightSlice(c, left, top, androidx.compose.ui.geometry.Size(screen.width.toFloat(), screen.height.toFloat()), still) }
            // The month and its count are one heading and one stop; a heading set on a bare container is never landed on.
            .readAsHeading(),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = PbSpace.s4), verticalAlignment = Alignment.CenterVertically) {
            // The month is measured first and never cut short; at a large text size the count gives way instead.
            T(Dates.monthYear(month), PbType.bodyStrong, modifier = Modifier.padding(end = PbSpace.s2), maxLines = 1)
            if (selectAll != null) {
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                QuietButton(if (allChosen) "Clear month" else "Select all ${list.size}", selectAll)
            } else
            T("${list.size} transaction${if (list.size == 1) "" else "s"}${if (list.all { it.inStatement }) " · in statement" else ""}",
                PbType.caption.copy(textAlign = androidx.compose.ui.text.style.TextAlign.End), c.inkMuted, Modifier.weight(1f), maxLines = 1)
        }
    }
}

@Composable
private fun MonthHeaderSkeleton() {
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = PbSpace.s4), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Bone(120.dp, 14.dp) }
            Bone(96.dp, 10.dp)
        }
    }
}


/** The search box: a pill with a magnifier, the text, and a clear button once there is something to clear. */
@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "Search payee, category, amount",
    description: String = "Search transactions", onSearch: (() -> Unit)? = null, focus: androidx.compose.ui.focus.FocusRequester? = null) {
    val c = LocalPb.current
    // 48dp at the least: at a large text size the line of text is taller than that, and a fixed height cut it top and bottom.
    Row(modifier.heightIn(min = PbSpace.s8).clip(androidx.compose.foundation.shape.CircleShape).background(c.surfaceRaised).padding(start = PbSpace.s4, end = PbSpace.s1),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        LineIcon(Glyph.Search, c.inkMuted, 20.dp)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) T(placeholder, PbType.body, c.inkFaint, maxLines = 1)
            androidx.compose.foundation.text.BasicTextField(value, onChange, singleLine = true, textStyle = PbType.body.copy(color = c.ink),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = if (onSearch != null) androidx.compose.foundation.text.KeyboardActions(onSearch = { onSearch() }) else androidx.compose.foundation.text.KeyboardActions.Default,
                modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier).semantics { contentDescription = description })
        }
        if (value.isNotEmpty()) IconAction(Glyph.Close, "Clear search", { onChange("") }, size = 18.dp)
    }
}

/**
 * Filters in a Material bottom sheet. Choices are made on a draft: "Show N transactions" applies them,
 * and closing the sheet any other way leaves the list as it was.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    rows: List<TxnRow>, show: LedgerFilter, direction: Direction, span: Span, accounts: Set<String>, categories: Set<String>, text: String, band: Band,
    allTags: List<String>, tags: Set<String>, extras: Map<Long, TxnExtras.Extra>,
    onApply: (LedgerFilter, Direction, Span, Set<String>, Set<String>, Band, Set<String>) -> Unit, onDismiss: () -> Unit,
) {
    val c = LocalPb.current
    val allAccounts = remember(rows) { rows.map { it.accountLabel }.distinct().sorted() }
    val allCategories = remember(rows) { rows.map { it.categoryName ?: UNCATEGORISED }.distinct().sortedBy { if (it == UNCATEGORISED) "" else it } }
    var dShow by remember { mutableStateOf(show) }
    var dDir by remember { mutableStateOf(direction) }
    var dSpan by remember { mutableStateOf(span) }
    var dAcc by remember { mutableStateOf(accounts) }
    var dCat by remember { mutableStateOf(categories) }
    var dBand by remember { mutableStateOf(band) }
    var dTags by remember { mutableStateOf(tags) }
    val now = remember { Dates.currentMonth() }
    val months = dSpan.monthKeys(now)
    val draft = LedgerQuery(text, dShow, dDir, dAcc, dCat, months, dBand, dTags)
    val hits = remember(rows, draft, extras) { rows.filter { r -> val x = extras[r.id]; draft.matches(r, x?.let { it.note + " " + it.tags.joinToString(" ") }.orEmpty(), x?.tags.orEmpty()) } }

    PbSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s5).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading("Filters")

            Heading("Transaction type", PbType.bodyStrong, Modifier.padding(top = PbSpace.s2))
            androidx.compose.material3.SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                val order = listOf(Direction.In to "Incoming", Direction.Out to "Outgoing", Direction.Any to "Both")
                order.forEachIndexed { i, (d, label) ->
                    SegmentedButton(
                        selected = d == dDir, onClick = { dDir = d }, shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(i, order.size), icon = {},
                        colors = androidx.compose.material3.SegmentedButtonDefaults.colors(activeContainerColor = c.ink, activeContentColor = c.bg, inactiveContainerColor = androidx.compose.ui.graphics.Color.Transparent, inactiveContentColor = c.ink, activeBorderColor = c.ink, inactiveBorderColor = c.borderControl),
                    ) { androidx.compose.material3.Text(label, style = PbType.control) }
                }
            }
            Rule(Modifier.padding(top = PbSpace.s2))

            Heading("Range", PbType.bodyStrong)
            // The two ends of what will be shown, then the ready-made ranges.
            val covered = hits.takeIf { it.isNotEmpty() }?.let { h -> Dates.dayMonth(h.minOf { it.postedAt }) to Dates.dayMonth(h.maxOf { it.postedAt }) }
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).readAsOne().padding(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) { Label("From"); T(covered?.first ?: "—", PbType.bodyStrong) }
                androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.End) { Label("To"); T(covered?.second ?: "—", PbType.bodyStrong) }
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Span.entries.forEach { ChoiceChip(it.label, it == dSpan, { dSpan = it }) }
            }
            Rule(Modifier.padding(top = PbSpace.s2))

            Heading("Amount", PbType.bodyStrong)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Band.entries.forEach { ChoiceChip(it.label, it == dBand, { dBand = it }) }
            }
            Rule(Modifier.padding(top = PbSpace.s2))

            Heading("Only show transactions…", PbType.bodyStrong)
            // 48dp at the least: a label that wraps onto a third line at a large text size makes its row taller, and is not cut.
            @Composable fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = PbSpace.s8).toggleable(on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = set), verticalAlignment = Alignment.CenterVertically) {
                // Drawn as the end of the sentence the heading above begins; said whole, since a switch is landed on by itself.
                T(label, PbType.body, modifier = Modifier.weight(1f).says("Only show transactions $label"))
                androidx.compose.material3.Switch(checked = on, onCheckedChange = null, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
            }
            toggle("that still need a category", dShow == LedgerFilter.Attention) { dShow = if (it) LedgerFilter.Attention else LedgerFilter.All }
            toggle("that are transfers, card payments or investments", dShow == LedgerFilter.Transfers) { dShow = if (it) LedgerFilter.Transfers else LedgerFilter.All }
            if (rows.any { it.excluded }) toggle("that are not counted", dShow == LedgerFilter.NotCounted) { dShow = if (it) LedgerFilter.NotCounted else LedgerFilter.All }

            if (allAccounts.size > 1) {
                Rule(); Heading("Account", PbType.bodyStrong)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    allAccounts.forEach { a -> ChoiceChip(a, a in dAcc, { dAcc = if (a in dAcc) dAcc - a else dAcc + a }) }
                }
            }
            if (allCategories.isNotEmpty()) {
                Rule(); Heading("Category", PbType.bodyStrong)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    allCategories.forEach { k -> ChoiceChip(k, k in dCat, { dCat = if (k in dCat) dCat - k else dCat + k }) }
                }
            }
            if (allTags.isNotEmpty()) {
                Rule(); Heading("Tag", PbType.bodyStrong)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    allTags.forEach { t -> val k = t.lowercase(); ChoiceChip(t, k in dTags, { dTags = if (k in dTags) dTags - k else dTags + k }) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                QuietButton("Reset", modifier = Modifier.named("Reset filters"), onClick = { dShow = LedgerFilter.All; dDir = Direction.Any; dSpan = Span.All; dAcc = emptySet(); dCat = emptySet(); dBand = Band.Any; dTags = emptySet() })
                PrimaryButton("Show ${hits.size} transaction${if (hits.size == 1) "" else "s"}", { onApply(dShow, dDir, dSpan, dAcc, dCat, dBand, dTags); onDismiss() }, Modifier.weight(1f))
            }
        }
    }
}

/**
 * While rows are chosen: how many and what they come to, and what can be done to all of them. Floats above the tab bar, clear of it,
 * and is read out as one group. Rows the ledger does not count are in the count but not in the money.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SelectionBar(chosen: Set<Long>, rows: List<TxnRow>, extras: Map<Long, TxnExtras.Extra>, modifier: Modifier, onTag: () -> Unit, onUntag: () -> Unit, onTitle: () -> Unit, onCategory: () -> Unit, onClose: () -> Unit) {
    val c = LocalPb.current
    val picked = remember(chosen, rows) { rows.filter { it.id in chosen } }
    val out = picked.filter { !it.excluded && it.amountMinor < 0 }.sumOf { -it.amountMinor }
    val inn = picked.filter { !it.excluded && it.amountMinor > 0 }.sumOf { it.amountMinor }
    val anyTagged = picked.any { p -> extras[p.id]?.tags.orEmpty().any { it != TxnExtras.BOOKMARK } }
    // Two lines: what is chosen, then what can be done to it, so neither is cut short however many actions there are or however large the text.
    Column(
        modifier.padding(horizontal = PbSpace.s4).padding(bottom = 92.dp + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
            .widthIn(max = 560.dp).fillMaxWidth()
            .then(if (c.barShadow.alpha > 0f) Modifier.shadow(16.dp, androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg), ambientColor = c.barShadow, spotColor = c.barShadow) else Modifier)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg)).background(c.bar).padding(start = PbSpace.s1, end = PbSpace.s2, top = PbSpace.s1, bottom = PbSpace.s1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(Glyph.Close, "Stop choosing", onClose)
            // How many are chosen and what they come to changes with every row picked, so it is spoken as it changes.
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}.announced()) {
                T("${chosen.size} chosen", PbType.bodyStrong, maxLines = 1)
                T(listOfNotNull(if (out > 0) Money.plain(out) + " out" else null, if (inn > 0) Money.plain(inn) + " in" else null).joinToString(" · ").ifEmpty { "Nothing counted" }, PbType.caption.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
            }
        }
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s1, Alignment.End), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
            QuietButton("Category", onCategory)
            QuietButton("Title", onTitle)
            if (anyTagged) QuietButton("Untag", onUntag)
            androidx.compose.material3.Button(onClick = onTag, shape = androidx.compose.foundation.shape.CircleShape,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)) { androidx.compose.material3.Text("Tag", style = PbType.control) }
        }
    }
}

/** Puts a tag on every chosen row ([adding]), picked from those in use or typed new; or takes one of theirs off them all. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TagManySheet(adding: Boolean, chosen: Set<Long>, extras: Map<Long, TxnExtras.Extra>, tagNames: List<String>, onDone: (Boolean) -> Unit) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var draft by remember { mutableStateOf("") }
    fun apply(tag: String) {
        val n = TxnExtras.tagAll(context, chosen, tag, add = adding)
        app.passbook.ui.PbToast.show((if (adding) "Tagged " else "Took $tag off ") + "$n transaction${if (n == 1) "" else "s"}" + (if (adding) " $tag" else "") + ".")
        onDone(true)
    }
    // To take off: the tags the chosen rows carry, each with how many of them carry it.
    val carried = remember(chosen, extras) { chosen.flatMap { id -> extras[id]?.tags.orEmpty().filter { it != TxnExtras.BOOKMARK } }.groupBy { it.lowercase() }.map { (_, v) -> v.first() to v.size }.sortedByDescending { it.second } }
    PbSheet(onDismissRequest = { onDone(false) }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading(if (adding) "Tag ${chosen.size} transaction${if (chosen.size == 1) "" else "s"}" else "Take a tag off")
            if (adding) {
                if (tagNames.isNotEmpty()) {
                    T("Tap a tag to put it on all of them.", PbType.caption, c.inkMuted)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                        tagNames.take(16).forEach { t -> Chip(t, onClick = { apply(t) }) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    EntryField(draft, { draft = it.take(24) }, "New tag, such as Office travel", Modifier.weight(1f).keepInViewWhileTyping())
                    QuietButton("Add", { apply(draft) }, Modifier.named("Add this tag"), enabled = TxnExtras.tag(draft).isNotEmpty())
                }
            } else {
                T("Tap a tag to take it off every chosen transaction that has it. The transactions themselves are not changed.", PbType.caption, c.inkMuted)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                    carried.forEach { (t, n) -> Chip("$t · $n", onClick = { apply(t) }) }
                }
            }
        }
    }
}

/** Whether the Transactions list is by purpose or by payee, as the owner last chose; null until they choose. A view setting, on this phone only. */
object LedgerView {
    private const val PREFS = "passbook-ledger-view"
    fun read(context: android.content.Context): Boolean? = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).let { if (it.contains("purpose")) it.getBoolean("purpose", false) else null }
    fun save(context: android.content.Context, purpose: Boolean) { context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("purpose", purpose).apply() }
}

/** Gives every chosen row one title, typed or picked from those used before (the most used first). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TitleManySheet(chosen: Set<Long>, extras: Map<Long, TxnExtras.Extra>, rows: List<TxnRow>, onDone: (Boolean) -> Unit) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var draft by remember { mutableStateOf("") }
    val payees = remember(rows) { rows.associate { it.id to it.payee } }
    // The payee of the chosen rows, when they share one, is asked about first: its earlier titles lead.
    val shared = remember(chosen, payees) { chosen.map { payees[it] }.distinct().singleOrNull() }
    val offered = remember(extras, draft, shared) { TxnExtras.titleSuggestions(extras, shared, payees::get, draft).take(12) }
    fun apply(t: String) {
        val n = TxnExtras.setTitle(context, chosen, t)
        app.passbook.ui.PbToast.show("Titled $n transaction${if (n == 1) "" else "s"} ${TxnExtras.title(t)}.")
        onDone(true)
    }
    PbSheet(onDismissRequest = { onDone(false) }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading("Title ${chosen.size} transaction${if (chosen.size == 1) "" else "s"}")
            T("What they were for, in your words: Cab, Flat, Hair oil. The list shows it in place of the payee's name.", PbType.caption, c.inkMuted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                EntryField(draft, { draft = it.take(32) }, "Title", Modifier.weight(1f).keepInViewWhileTyping())
                QuietButton("Set", { apply(draft) }, Modifier.named("Set this title"), enabled = TxnExtras.title(draft).isNotEmpty())
            }
            if (offered.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                offered.forEach { t -> Chip(t, onClick = { apply(t) }) }
            }
            if (chosen.any { extras[it]?.title?.isNotEmpty() == true }) QuietButton("Clear their titles", { val n = TxnExtras.setTitle(context, chosen, ""); app.passbook.ui.PbToast.show("Cleared $n title${if (n == 1) "" else "s"}."); onDone(true) }, danger = true)
        }
    }
}

/** What a category set on many rows at once applies to, and how that is said. Pure. */
internal object ManyScope {
    /** The one payee every chosen row names (as the bank wrote it, one direction), when there is one: only then can the choice be for all its payments. */
    fun sharedPayee(rows: List<TxnRow>): TxnRow? = rows.firstOrNull()?.takeIf { f -> f.payeeRaw != null && !app.passbook.data.PayeeNames.isGeneric(f.payeeRaw) &&
        rows.all { it.payeeRaw != null && app.passbook.data.RuleKeys.payee(it.amountMinor < 0, it.payeeRaw) == app.passbook.data.RuleKeys.payee(f.amountMinor < 0, f.payeeRaw) } }
    /** All out, all in, or a mix (null), which no one category fits. */
    fun outgoing(rows: List<TxnRow>): Boolean? = rows.map { it.amountMinor < 0 }.distinct().singleOrNull()
}

/**
 * Files every chosen row under one category, with the same clarity as one payment's page: only these payments, or (when they all
 * name one payee) every payment to that payee, past and future. One tap on a category files them and closes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CategoryManySheet(picked: List<TxnRow>, onDone: (Boolean) -> Unit) {
    val c = LocalPb.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val db = remember(context) { (context.applicationContext as app.passbook.PassbookApp).db }
    val shared = remember(picked) { ManyScope.sharedPayee(picked) }
    val out = remember(picked) { ManyScope.outgoing(picked) }
    var forAll by remember { mutableStateOf(false) }
    val n = picked.size
    val current = remember(picked) { picked.map { it.categoryId }.distinct().singleOrNull() }
    PbSheet(onDismissRequest = { onDone(false) }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Heading("Category for $n transaction${if (n == 1) "" else "s"}")
            if (out == null) { T("Some of these are money out and some money in, so no one category fits them all. Choose only payments out, or only money in.", PbType.body, c.inkMuted); return@Column }
            if (shared != null) {
                T("Apply to", PbType.control, c.inkMuted)
                androidx.compose.foundation.layout.FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    ChoiceChip(TxnScope.allLabel(shared.payee ?: shared.payeeRaw, out), selected = forAll, onClick = { forAll = true })
                    ChoiceChip("Only these $n", selected = !forAll, onClick = { forAll = false })
                }
                T(if (forAll) "Past and future payments ${if (out) "to" else "from"} this payee follow your choice." else "Other payments ${if (out) "to" else "from"} this payee keep their category.", PbType.caption, c.inkMuted)
            } else T("Only these $n are changed; other payments to the same payees keep their category.", PbType.caption, c.inkMuted)
            Rule()
            CategoryPicker(current, { id ->
                val all = forAll && shared != null
                app.passbook.data.Decisions.scope.launch {
                    db.withTransaction { if (all) db.dao().decide(shared!!, id, applyToSimilar = true) else picked.forEach { db.dao().decide(it, id, applyToSimilar = false) } }
                }
                val label = app.passbook.data.Categories.current.label(id) ?: "it"
                app.passbook.ui.PbToast.show((if (all) "Every payment ${if (out) "to" else "from"} ${TxnScope.short(shared!!.payee ?: shared.payeeRaw ?: "")}" else "$n transaction${if (n == 1) "" else "s"}") + " filed under $label.")
                onDone(true)
            }, allow = { if (out) it.kind != "income" else it.kind != "expense" })
        }
    }
}

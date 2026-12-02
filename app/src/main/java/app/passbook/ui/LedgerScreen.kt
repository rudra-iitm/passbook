package app.passbook.ui

import androidx.compose.ui.focus.focusRequester

import app.passbook.data.MoneyTime
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LedgerScreen(dao: PassbookDao, openTxn: (Long) -> Unit, onAdd: () -> Unit = {}) {
    val c = LocalPb.current
    // Every transaction kept: one the ledger does not count stays in its place in the list, marked so.
    val flow = remember(dao) { dao.everyTxn().map<List<TxnRow>, List<TxnRow>?> { it } }
    val loaded by flow.collectAsStateWithLifecycle(lastRows)
    val rows = loaded
    if (rows != null) lastRows = rows
    // What the list is narrowed by. Kept across leaving and returning, and across rotation.
    var text by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LedgerFilter.All) }
    var direction by rememberSaveable { mutableStateOf(Direction.Any) }
    var span by rememberSaveable { mutableStateOf(Span.All) }
    var accountSel by rememberSaveable { mutableStateOf("") }
    var categorySel by rememberSaveable { mutableStateOf("") }
    var band by rememberSaveable { mutableStateOf(Band.Any) }
    var sheet by remember { mutableStateOf(false) }
    val now = remember { Dates.currentMonth() }
    // Home's "To categorise" row asks for the list already narrowed to those rows.
    androidx.compose.runtime.LaunchedEffect(Unit) { LedgerRequest.take()?.let { filter = it } }
    val months = span.monthKeys(now)
    val query = LedgerQuery(text, filter, direction, accountSel.split(';').filter { it.isNotEmpty() }.toSet(), categorySel.split(';').filter { it.isNotEmpty() }.toSet(), months, band)

    val pairs = remember(rows) { Transfers.counterparts(rows.orEmpty().counted()) }
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val found = remember(rows, query, extras) { rows.orEmpty().filter { r -> query.matches(r, extras[r.id]?.let { it.note + " " + it.tags.joinToString(" ") }.orEmpty()) } }
    // What is found can be saved as a spreadsheet, for a claim or an accountant.
    val exportContext = androidx.compose.ui.platform.LocalContext.current
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { exportContext.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(TxnCsv.of(found, extras).toByteArray()) } }
            .onFailure { android.widget.Toast.makeText(exportContext, "The file could not be written.", android.widget.Toast.LENGTH_LONG).show() }
            .onSuccess { android.widget.Toast.makeText(exportContext, "Saved ${found.size} transactions.", android.widget.Toast.LENGTH_SHORT).show() }
    }
    // Month, then day within it. Grouped once per result, not on every recomposition.
    val zone = remember { MoneyTime.zone }
    val groups = remember(found) {
        found.groupBy { it.cashflowMonth }.toSortedMap(compareByDescending<String> { it })
            .mapValues { (_, list) -> list to list.groupBy { java.time.Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() } }
    }

    if (sheet) FilterSheet(
        rows.orEmpty(), filter, direction, span, query.accounts, query.categories, text, band,
        onApply = { sh, d, sp, acc, cat, b -> filter = sh; direction = d; span = sp; accountSel = acc.joinToString(";"); categorySel = cat.joinToString(";"); band = b },
        onDismiss = { sheet = false },
    )

    // Each set of filters is its own list with its own scroll position; typing in the search box does not reset it.
    key(filter, direction, span, accountSel, categorySel, band) {
        Screen(c.toneTxn, "Transactions", root = true, trailing = {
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
            if (query.narrowed && rows != null) item(key = "summary") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // A row that is not counted is listed but not added in.
                    val net = found.counted().sumOf { it.amountMinor }
                    T("${found.size} transaction${if (found.size == 1) "" else "s"} · net ${Money.plain(net)}", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
                    QuietButton("Export", { export.launch("passbook-transactions.csv") }, enabled = found.isNotEmpty())
                    QuietButton("Clear", { text = ""; filter = LedgerFilter.All; direction = Direction.Any; span = Span.All; accountSel = ""; categorySel = ""; band = Band.Any })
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
                stickyHeader(key = "m-$month") { MonthHeader(month, list, c.toneTxn) }
                // One card per day, rows inside it: dense enough to scan, with the date said once.
                // The month is the bank's (Indian) month and the day is the phone's: away from India one local day can sit in two
                // months, so the key carries both. Without the month, two items shared a key and the list crashed.
                days.forEach { (day, rows) ->
                    item(key = "d-$month-$day") {
                        val age = java.time.temporal.ChronoUnit.DAYS.between(day, java.time.LocalDate.now(zone))
                        T(when (age) { 0L -> "Today"; 1L -> "Yesterday"; else -> Dates.longDate(rows.first().postedAt).substringBeforeLast(" ") }, PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1, top = PbSpace.s1))
                    }
                    item(key = "dc-$month-$day") {
                        Card(padded = false) { rows.forEachIndexed { i, r -> if (i > 0) Rule(); TxnRowItem(r, onClick = { openTxn(r.id) }, counterpart = pairs[r.id]) } }
                    }
                }
            }
        }
    }
}

/**
 * Stays at the top while its month scrolls beneath. Its background repeats the screen's tone wash at the
 * header's own position, so it hides the cards under it without showing as a band.
 */
@Composable
private fun MonthHeader(month: String, list: List<TxnRow>, tone: Color) {
    val c = LocalPb.current
    var top by remember { mutableFloatStateOf(0f) }
    Column(
        // A block with the medium radius, its words set in from its edge as the cards' are, so it lines up with the cards below.
        Modifier.fillMaxWidth().onGloballyPositioned { top = it.positionInRoot().y }
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md))
            .drawBehind {
                val end = 600.dp.toPx()
                drawRect(Brush.verticalGradient(0f to tone, (200f / 600f) to lerp(c.bg, tone, 0.55f), 1f to c.bg, startY = -top, endY = end - top))
            }
            .semantics { heading() },
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = PbSpace.s4), verticalAlignment = Alignment.CenterVertically) {
            // The month is measured first and never cut short; at a large text size the count gives way instead.
            T(Dates.monthYear(month), PbType.bodyStrong, modifier = Modifier.padding(end = PbSpace.s2), maxLines = 1)
            T("${list.size} transaction${if (list.size == 1) "" else "s"}${if (list.all { it.inStatement }) " · in statement" else ""}",
                PbType.caption.copy(textAlign = androidx.compose.ui.text.style.TextAlign.End), c.inkMuted, Modifier.weight(1f), maxLines = 1)
        }
    }
}

@Composable
private fun MonthHeaderSkeleton() {
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = PbSpace.s4), verticalAlignment = Alignment.CenterVertically) {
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
    Row(modifier.height(PbSpace.s8).clip(androidx.compose.foundation.shape.CircleShape).background(c.surfaceRaised).padding(start = PbSpace.s4, end = PbSpace.s1),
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
        if (value.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { onChange("") }, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Clear search" }) { LineIcon(Glyph.Close, c.inkMuted, 18.dp) }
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
    onApply: (LedgerFilter, Direction, Span, Set<String>, Set<String>, Band) -> Unit, onDismiss: () -> Unit,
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
    val now = remember { Dates.currentMonth() }
    val months = dSpan.monthKeys(now)
    val draft = LedgerQuery(text, dShow, dDir, dAcc, dCat, months, dBand)
    val hits = remember(rows, draft) { rows.filter(draft::matches) }

    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface, contentColor = c.ink) {
        androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s5).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T("Filters", PbType.section)

            T("Transaction type", PbType.bodyStrong, modifier = Modifier.padding(top = PbSpace.s2))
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

            T("Range", PbType.bodyStrong)
            // The two ends of what will be shown, then the ready-made ranges.
            val covered = hits.takeIf { it.isNotEmpty() }?.let { h -> Dates.dayMonth(h.minOf { it.postedAt }) to Dates.dayMonth(h.maxOf { it.postedAt }) }
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).background(c.surfaceRaised).padding(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) { Label("From"); T(covered?.first ?: "—", PbType.bodyStrong) }
                androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.End) { Label("To"); T(covered?.second ?: "—", PbType.bodyStrong) }
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Span.entries.forEach { ChoiceChip(it.label, it == dSpan, { dSpan = it }) }
            }
            Rule(Modifier.padding(top = PbSpace.s2))

            T("Amount", PbType.bodyStrong)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Band.entries.forEach { ChoiceChip(it.label, it == dBand, { dBand = it }) }
            }
            Rule(Modifier.padding(top = PbSpace.s2))

            T("Only show transactions…", PbType.bodyStrong)
            @Composable fun toggle(label: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().height(PbSpace.s8).toggleable(on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = set), verticalAlignment = Alignment.CenterVertically) {
                T(label, PbType.body, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = on, onCheckedChange = null, colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent))
            }
            toggle("that still need a category", dShow == LedgerFilter.Attention) { dShow = if (it) LedgerFilter.Attention else LedgerFilter.All }
            toggle("that are transfers, card payments or investments", dShow == LedgerFilter.Transfers) { dShow = if (it) LedgerFilter.Transfers else LedgerFilter.All }
            if (rows.any { it.excluded }) toggle("that are not counted", dShow == LedgerFilter.NotCounted) { dShow = if (it) LedgerFilter.NotCounted else LedgerFilter.All }

            if (allAccounts.size > 1) {
                Rule(); T("Account", PbType.bodyStrong)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    allAccounts.forEach { a -> ChoiceChip(a, a in dAcc, { dAcc = if (a in dAcc) dAcc - a else dAcc + a }) }
                }
            }
            if (allCategories.isNotEmpty()) {
                Rule(); T("Category", PbType.bodyStrong)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    allCategories.forEach { k -> ChoiceChip(k, k in dCat, { dCat = if (k in dCat) dCat - k else dCat + k }) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                QuietButton("Reset", { dShow = LedgerFilter.All; dDir = Direction.Any; dSpan = Span.All; dAcc = emptySet(); dCat = emptySet(); dBand = Band.Any })
                PrimaryButton("Show ${hits.size} transaction${if (hits.size == 1) "" else "s"}", { onApply(dShow, dDir, dSpan, dAcc, dCat, dBand); onDismiss() }, Modifier.weight(1f))
            }
        }
    }
}

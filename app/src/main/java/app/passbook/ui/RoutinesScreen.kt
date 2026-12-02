package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.Decisions
import app.passbook.data.PassbookDao
import app.passbook.data.RoutineBook
import app.passbook.data.Routines
import app.passbook.data.Routines.Routine
import app.passbook.data.Routines.Window
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import kotlinx.coroutines.launch
import java.time.DayOfWeek

/**
 * Routines: the owner's rules for payments that share a pattern but not a payee (a different driver each ride). The list shows each
 * with what it filed this month and last; a routine opens in the editor, which previews what it would file before anything changes.
 */
@Composable
fun RoutinesScreen(dao: PassbookDao, onBack: () -> Unit, openTxn: (Long) -> Unit = {}) {
    val c = LocalPb.current
    val context = LocalContext.current
    LaunchedEffect(Unit) { RoutineBook.load(context) }
    val book by RoutineBook.state.collectAsStateWithLifecycle()
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    var editing by remember { mutableStateOf<Routine?>(null) }
    val open = editing
    if (open != null) {
        androidx.activity.compose.BackHandler { editing = null }
        Screen(c.toneTxn, if (open.id == 0L) "New routine" else "Edit routine", root = false, onBack = { editing = null }) {
            item(key = "form-${open.id}") { RoutineForm(dao, open, onDone = { editing = null }) }
        }
        return
    }
    val thisMonth = remember { app.passbook.data.MoneyTime.thisMonth() }
    // What each routine has not filed for want of a time, worked out from the ledger as the categoriser left it.
    val unknown by androidx.compose.runtime.produceState(emptyMap<Long, Int>(), book, rows) {
        value = if (book.routines.isEmpty()) emptyMap() else RoutineBook.ledger(dao, book.filed).let { l -> book.routines.associate { r -> r.id to Routines.preview(r, l.facts, book.routines).timeUnknown } }
    }
    Screen(c.toneTxn, "Routines", root = false, onBack = onBack) {
        if (book.routines.isEmpty()) {
            item(key = "none") {
                EmptyState(Glyph.Clock, "No routines yet", "A routine files payments that share a pattern but not a payee: a ride to work paid to a different driver every morning, a tea at four. You say the amount, the time and the days; it files every payment that fits.") {
                    PrimaryButton("Make a routine", { editing = blank() })
                }
            }
            return@Screen
        }
        item(key = "lead") { T("Payments that fit a routine are filed under its category. Your own choice on a payment always wins.", PbType.body, c.inkMuted) }
        book.routines.forEach { r ->
            item(key = "r-${r.id}") {
                val now = Routines.totalFor(r.name, listOf(r), book.filed, rows, thisMonth)
                val last = Routines.totalFor(r.name, listOf(r), book.filed, rows, thisMonth.minusMonths(1))
                RoutineCard(r, now, last, unknown[r.id] ?: 0) { editing = r }
            }
        }
        item(key = "add") { PrimaryButton("New routine", { editing = blank() }, second = true, loading = false) }
    }
}

private fun blank() = Routine(0, "", 13L, 10_000, 15_000, emptyList())

private fun categoryName(id: Long) = Seed.categories.firstOrNull { it.id == id }?.name ?: "?"

/** One routine on the list: its mark, name and rule; then this month, last month and how many payments, in Home's card rhythm. */
@Composable
private fun RoutineCard(r: Routine, now: Routines.Total, last: Routines.Total, unknown: Int, onClick: () -> Unit) {
    val c = LocalPb.current
    val hue = PbData.hueFor(categoryName(r.categoryId), c)
    Card(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            IconTile(Glyph.Clock, hue)
            Column(Modifier.weight(1f)) {
                T(r.name, PbType.cardTitle, maxLines = 1)
                T(Routines.describe(r), PbType.caption, c.inkMuted, maxLines = 2)
            }
            Chip(categoryName(r.categoryId))
        }
        Gap(PbSpace.s4)
        Row(Modifier.fillMaxWidth()) {
            Figure("This month", now.minor, Modifier.weight(1f))
            Figure("Last month", last.minor, Modifier.weight(1f))
            Column(Modifier.weight(0.7f)) {
                T("Payments", PbType.caption, c.inkMuted, maxLines = 1)
                T(now.count.toString(), PbType.figure, maxLines = 1)
            }
        }
        if (unknown > 0) {
            Gap(PbSpace.s3)
            T("$unknown payment${if (unknown == 1) " has" else "s have"} no time on record and ${if (unknown == 1) "was" else "were"} left alone.", PbType.caption, c.inkMuted)
        }
    }
}

@Composable
private fun Figure(label: String, minor: Long, modifier: Modifier) {
    val c = LocalPb.current
    Column(modifier) {
        T(label, PbType.caption, c.inkMuted, maxLines = 1)
        Amount(minor, PbType.figure, showPaise = false)
    }
}

/**
 * The editor: name, category, amount from and to, times as chips, days as toggles, and the rarer choices folded under "More". Beneath,
 * live, what it would file. Nothing changes in the ledger until Apply.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutineForm(dao: PassbookDao, initial: Routine, onDone: () -> Unit) {
    val c = LocalPb.current
    val context = LocalContext.current
    val db = (context.applicationContext as app.passbook.PassbookApp).db
    val book by RoutineBook.state.collectAsStateWithLifecycle()
    val rows by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    var name by remember { mutableStateOf(initial.name) }
    var categoryId by remember { mutableStateOf(initial.categoryId) }
    var minText by remember { mutableStateOf(rupeesText(initial.minMinor)) }
    var maxText by remember { mutableStateOf(rupeesText(initial.maxMinor)) }
    var windows by remember { mutableStateOf(initial.windows) }
    var days by remember { mutableStateOf(initial.days) }
    var mode by remember { mutableStateOf(initial.mode) }
    var account by remember { mutableStateOf(initial.account) }
    var peopleOnly by remember { mutableStateOf(initial.peopleOnly) }
    var choosingCategory by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(initial.windows.isEmpty()) }
    var more by remember { mutableStateOf(initial.mode != "UPI" || initial.account != null || !initial.peopleOnly) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    val min = app.passbook.ui.Money.parse(minText); val max = app.passbook.ui.Money.parse(maxText)
    val problem = when {
        min == null || max == null -> "Give the amount as two figures in rupees."
        min > max -> "The first amount is more than the second."
        days.isEmpty() -> "Choose at least one day."
        else -> null
    }
    val draft = if (problem == null) initial.copy(name = name.trim().ifEmpty { categoryName(categoryId) }, categoryId = categoryId, minMinor = min!!, maxMinor = max!!, windows = windows, days = days,
        mode = mode, account = account, peopleOnly = peopleOnly) else null
    val preview by androidx.compose.runtime.produceState<Routines.Preview?>(null, draft, book.filed, rows) {
        if (draft == null) { value = null; return@produceState }
        kotlinx.coroutines.delay(200)   // typing settles before the ledger is read
        val l = RoutineBook.ledger(dao, book.filed)
        value = Routines.preview(draft, l.facts, book.routines)
    }

    Column(verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        Card {
            EntryField(name, { name = it.take(40) }, "Name, like Office travel")
            Gap(PbSpace.s3)
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md)).clickable(role = Role.Button) { choosingCategory = !choosingCategory }.heightIn(min = PbSpace.s8),
                verticalAlignment = Alignment.CenterVertically) {
                T("Files them under", PbType.body, c.inkMuted, Modifier.weight(1f))
                Chip(categoryName(categoryId))
                LineIcon(Glyph.Chevron, c.inkFaint, 20.dp, Modifier.padding(start = PbSpace.s1))
            }
            if (choosingCategory) FlowRow(Modifier.selectableGroup().padding(top = PbSpace.s2), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                Seed.categories.filter { if (initial.outgoing) it.kind == "expense" else it.kind == "income" }.forEach { cat ->
                    ChoiceChip(cat.name, selected = cat.id == categoryId, onClick = { categoryId = cat.id; choosingCategory = false })
                }
            }
        }
        Card {
            Label("Amount, each payment")
            Gap(PbSpace.s2)
            Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                EntryField(minText, { minText = it.take(10) }, "From ₹", Modifier.weight(1f), number = true)
                EntryField(maxText, { maxText = it.take(10) }, "To ₹", Modifier.weight(1f), number = true)
            }
            Gap(PbSpace.s4)
            Label("Time of day")
            Gap(PbSpace.s2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                windows.forEach { w ->
                    ChoiceChip(w.label, selected = true, onClick = { windows = windows - w }, modifier = Modifier.semantics { contentDescription = "${w.label}, remove" },
                        leading = { LineIcon(Glyph.Close, c.bg, 18.dp, Modifier.padding(start = PbSpace.s1)) })
                }
                if (!adding) ChoiceChip("Add a time", selected = false, onClick = { adding = true }, leading = { LineIcon(Glyph.Plus, c.ink, 18.dp, Modifier.padding(start = PbSpace.s1)) })
            }
            if (adding) AddWindow(onAdd = { windows = (windows + it).distinct().sortedBy { w -> w.from }; adding = false }, onCancel = { adding = false })
            if (windows.isEmpty() && !adding) T("Any time of day.", PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2))
            Gap(PbSpace.s4)
            Label("Days")
            Gap(PbSpace.s2)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                DayOfWeek.entries.forEach { d -> DayToggle(d, d in days) { on -> days = if (on) days + d else days - d } }
            }
        }
        Card(padded = false) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { more = !more }.padding(horizontal = PbSpace.s4).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    T("How it was paid, and to whom", PbType.body)
                    T(listOf(mode ?: "Any way", account?.let { it.substringBefore('|') + " ··" + it.substringAfter('|').takeLast(4) } ?: "any account", if (peopleOnly) "people only" else "shops too").joinToString(" · "), PbType.caption, c.inkMuted, maxLines = 1)
                }
                LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
            }
            if (more) Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    (listOf("UPI", "CARD", "IMPS").let { if (initial.mode != null && initial.mode !in it) it + initial.mode else it }).forEach { m -> ChoiceChip(if (m == "CARD") "Card" else m, mode == m, { mode = m }) }
                    ChoiceChip("Any way", mode == null, { mode = null })
                }
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    ChoiceChip("Any account", account == null, { account = null })
                    accounts.forEach { a -> val key = "${a.name}|${a.masked}"; ChoiceChip("${a.name} ··${a.masked.takeLast(4)}", account == key, { account = key }) }
                }
                Row(Modifier.fillMaxWidth().toggleable(peopleOnly, role = Role.Switch, onValueChange = { peopleOnly = it }).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
                        T("Only payments to people", PbType.body)
                        T("Never a shop the app knows, nor a payee you have filed yourself.", PbType.caption, c.inkMuted)
                    }
                    androidx.compose.material3.Switch(checked = peopleOnly, onCheckedChange = null,
                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent, uncheckedTrackColor = c.surfaceRaised, uncheckedThumbColor = c.inkMuted, uncheckedBorderColor = c.borderControl))
                }
            }
        }
        if (problem != null) T(problem, PbType.caption, c.stale)
        else PreviewCard(preview, draft!!)
        PrimaryButton(if (initial.id == 0L) "Apply" else "Apply changes", {
            val r = draft ?: return@PrimaryButton
            saving = true
            // On a scope that outlives the page: leaving it does not cut the filing short.
            Decisions.scope.launch { RoutineBook.save(context, db, r); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { saving = false; onDone() } }
        }, enabled = draft != null && !saving, loading = saving)
        if (initial.id != 0L) QuietButton(if (deleting) "Tap again to delete; its payments go back" else "Delete routine", {
            if (!deleting) deleting = true
            else { saving = true; Decisions.scope.launch { RoutineBook.delete(context, db, initial.id); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone() } } }
        }, Modifier.align(Alignment.CenterHorizontally), enabled = !saving, danger = true)
    }
}

private fun rupeesText(minor: Long): String = if (minor % 100 == 0L) (minor / 100).toString() else "%d.%02d".format(minor / 100, minor % 100)

/** Two times typed in ("10:30", "7:30 pm"), added as one window. */
@Composable
private fun AddWindow(onAdd: (Window) -> Unit, onCancel: () -> Unit) {
    val c = LocalPb.current
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    val a = Routines.parseTime(from); val b = Routines.parseTime(to)
    Column(Modifier.padding(top = PbSpace.s3), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            EntryField(from, { from = it.take(8) }, "From, like 10:30", Modifier.weight(1f))
            EntryField(to, { to = it.take(8) }, "To, like 11:30", Modifier.weight(1f))
        }
        T(if (a != null && b != null) Window(a, b).label + if (a > b) ", across midnight" else "" else "24-hour times, or am and pm.", PbType.caption, c.inkMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
            QuietButton("Add this time", { onAdd(Window(a!!, b!!)) }, enabled = a != null && b != null)
            QuietButton("Cancel", onCancel)
        }
    }
}

/** A day of the week as a round toggle: filled when the routine runs that day. */
@Composable
private fun DayToggle(d: DayOfWeek, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalPb.current
    val name = d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)
    Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) c.ink else c.surfaceRaised).toggleable(on, role = Role.Checkbox, onValueChange = onChange)
        .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        T(name.take(1), PbType.control, if (on) c.bg else c.ink)
    }
}

/** What the routine would file: how many, how much, between which days, each payment, and what it narrowly left out and why. */
@Composable
private fun PreviewCard(p: Routines.Preview?, r: Routine) {
    val c = LocalPb.current
    Card(padded = false) {
        Column(Modifier.padding(PbSpace.s4), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            Label("Before anything changes")
            when {
                p == null -> T("Looking through your payments…", PbType.body, c.inkMuted)
                p.rows.isEmpty() -> T("This would file no payments yet. It will file new ones as they come in.", PbType.body)
                else -> {
                    val n = p.rows.size
                    T("This will file $n payment${if (n == 1) "" else "s"} (${Money.plain(p.totalMinor)} in all) from ${Dates.dayMonth(p.first!!)} to ${Dates.dayMonth(p.last!!)}.", PbType.bodyStrong)
                }
            }
            if (p != null) {
                val left = buildList {
                    if (p.nearShop > 0) add("${p.nearShop} fit but are to a shop the app knows or a payee you filed yourself")
                    if (p.nearTime > 0) add("${p.nearTime} fell outside the times by ${Routines.NEAR_MINUTES} minutes or less")
                    if (p.timeUnknown > 0) add("${p.timeUnknown} have no time on record (a statement row, or an alert without a time)")
                    if (p.takenByOther > 0) add("${p.takenByOther} already fit a narrower routine of yours")
                }
                if (left.isNotEmpty()) { Gap(PbSpace.s1); T("Left alone: " + left.joinToString("; ") + ".", PbType.caption, c.inkMuted) }
            }
        }
        if (p != null && p.rows.isNotEmpty()) {
            Rule()
            val to = categoryName(r.categoryId)
            p.rows.take(30).forEach { f ->
                Row(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s4, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    Column(Modifier.weight(1f)) {
                        T(f.payee ?: "Payee not named", PbType.body, if (f.payee == null) c.inkFaint else c.ink, maxLines = 1)
                        T(Dates.shortDateTime(f.postedAt) + " · " + (f.categoryId?.let(::categoryName) ?: "No category") + " → " + to, PbType.caption, c.inkMuted, maxLines = 1)
                    }
                    Amount(-kotlin.math.abs(f.amountMinor), PbType.rowAmount, showPaise = f.amountMinor % 100 != 0L)
                }
            }
            if (p.rows.size > 30) T("and ${p.rows.size - 30} more", PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s4, bottom = PbSpace.s3))
        }
    }
}

// ---- on a transaction's page ----

/** "By your routine: Office travel", the category line's source for a payment a routine filed. */
@Composable
fun routineSource(txnId: Long): String {
    val context = LocalContext.current
    LaunchedEffect(Unit) { RoutineBook.load(context) }
    val book by RoutineBook.state.collectAsStateWithLifecycle()
    return "By your routine: " + (book.nameFor(txnId) ?: "")
}

/** The Profile row's value: how many routines and what they filed this month. */
@Composable
fun routinesSummary(rows: List<TxnRow>): String {
    val context = LocalContext.current
    LaunchedEffect(Unit) { RoutineBook.load(context) }
    val book by RoutineBook.state.collectAsStateWithLifecycle()
    val month = app.passbook.data.MoneyTime.thisMonth()
    return Routines.summary(book.routines.size, book.routines.sumOf { Routines.totalFor(it.name, listOf(it), book.filed, rows, month).minor })
}

/**
 * "Make a routine from this payment": a row on a payment's page that opens the editor in a sheet, filled in from the payment. Only on
 * money out that a routine could file: not an own transfer, a matched payment or refund, a row not counted, or one typed in.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RoutineFromPayment(dao: PassbookDao, t: TxnRow) {
    if (t.amountMinor >= 0 || t.excluded || app.passbook.data.Manual.isManual(t.id) || t.categorySource in setOf("transfer", "match", "rule", "refund")) return
    val c = LocalPb.current
    var open by remember { mutableStateOf(false) }
    Rule()
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = true }.padding(horizontal = PbSpace.s4).heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
        LineIcon(Glyph.Clock, c.ink, 22.dp)
        T("Make a routine from this payment", PbType.body, c.accent, Modifier.weight(1f), maxLines = 1)
        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
    }
    if (open) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { open = false }, containerColor = c.surface, contentColor = c.ink,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val start = remember(t.id) {
            val cat = t.categoryId?.takeIf { id -> Seed.categories.any { it.id == id && it.kind == "expense" && id != Seed.PEOPLE } } ?: 4L
            Routines.fromPayment(t.amountMinor, t.postedAt, t.mode, cat, now = 0)
        }
        Column(Modifier.imePadding().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s4).padding(bottom = PbSpace.s6), verticalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            T("A routine from this payment", PbType.section, modifier = Modifier.padding(start = PbSpace.s1))
            T("It files every payment like this one, to anyone. Change what you like; nothing is filed until you apply.", PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1))
            RoutineForm(dao, start, onDone = { open = false })
        }
    }
}

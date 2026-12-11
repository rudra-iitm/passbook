package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import app.passbook.PassbookApp
import app.passbook.bills.Bill
import app.passbook.bills.BillTxn
import app.passbook.bills.BillsDao
import app.passbook.bills.Cadence
import app.passbook.data.Manual
import app.passbook.data.ManualTxn
import app.passbook.data.PassbookDao
import app.passbook.data.Seed
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The rules of the two entry forms, kept apart from the screens so they can be tested. */
object ManualForm {
    /** An account an entry can sit under: cash, or one the app already knows. */
    data class Where(val name: String, val kind: String, val masked: String) {
        /** The account's name as every page says it: the app's one labelling rule ([app.passbook.ask.Resolver.label]), not a copy of it. */
        val label: String get() = app.passbook.ask.Resolver.label(app.passbook.data.Account(id = 0, name = name, kind = kind, masked = masked, balanceMinor = null, balanceAsOf = null, balanceSource = null, reconciledTo = null))
        companion object { val Cash = Where(Manual.CASH, Manual.KIND_CASH, "") }
    }

    /** Everything the transaction form holds, as typed: compared with what it opened on to tell whether leaving would lose anything. */
    data class Draft(val outgoing: Boolean = true, val amount: String = "", val payee: String = "", val day: Long = 0, val where: String = Where.Cash.label, val categoryId: Long? = null, val note: String = "") {
        /** Nothing typed and no category picked. The direction, the day and the account are one tap each to choose again. */
        val untouched: Boolean get() = amount.isBlank() && payee.isBlank() && note.isBlank() && categoryId == null
        internal fun tidy() = copy(amount = amount.trim(), payee = payee.trim(), note = note.trim())
    }

    /**
     * Whether leaving the form would lose work: [now] against what the form [opened] on (an empty form for a new entry, the saved
     * entry when editing; null while that is still being read). On a new entry only something typed or a category picked counts;
     * on a saved one, any difference does. Spaces alone are not something typed.
     */
    fun unsaved(opened: Draft?, now: Draft): Boolean = when {
        opened == null -> false
        opened.untouched -> !now.untouched
        else -> opened.tidy() != now.tidy()
    }

    /** The saved entry as the form shows it, so an untouched edit is equal to what it opened on. */
    fun draft(m: ManualTxn, zone: ZoneId): Draft = Draft(
        outgoing = m.amountMinor < 0, amount = java.math.BigDecimal(kotlin.math.abs(m.amountMinor)).movePointLeft(2).stripTrailingZeros().toPlainString(),
        payee = m.payee, day = Instant.ofEpochMilli(m.postedAt).atZone(zone).toLocalDate().toEpochDay(), where = Where(m.accountName, m.accountKind, m.masked).label,
        categoryId = m.categoryId, note = m.note.orEmpty(),
    )

    /** What is wrong with a transaction as typed, in words for the form; null when it can be saved. */
    fun problem(amount: String, payee: String, date: LocalDate, today: LocalDate): String? = when {
        amount.isBlank() -> "Enter the amount."
        Money.parse(amount) == null -> "The amount should be a number above zero, like 480 or 1,250.50."
        payee.isBlank() -> "Say who it was paid to or received from."
        date.isAfter(today) -> "The date is in the future."
        else -> null
    }

    /** Today's entries are stamped with the time they are typed; earlier days sit at noon, like statement rows. */
    fun postedAt(date: LocalDate, now: Instant, zone: ZoneId): Long =
        if (date == now.atZone(zone).toLocalDate()) now.toEpochMilli() else date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    fun transaction(
        id: Long, amount: String, outgoing: Boolean, payee: String, date: LocalDate, where: Where, categoryId: Long?, note: String,
        now: Instant, zone: ZoneId, keepTime: Long? = null,
    ): ManualTxn {
        val minor = Money.parse(amount)!!
        // Editing something else about an entry must not move it to noon: the time is kept while the day is unchanged.
        val at = keepTime?.takeIf { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() == date } ?: postedAt(date, now, zone)
        return ManualTxn(id, where.name, where.kind, where.masked, at, if (outgoing) -minor else minor, payee.trim().take(60), categoryId, note.trim().take(200).ifEmpty { null }, now.toEpochMilli())
    }

    fun billProblem(name: String, amount: String): String? = when {
        name.isBlank() -> "Give the bill a name."
        amount.isBlank() -> "Enter the usual amount."
        Money.parse(amount) == null -> "The amount should be a number above zero, like 999 or 1,250.50."
        else -> null
    }

    /** A bill the owner set up. Payments are matched to it by payee, so the name doubles as the payee to look for. */
    fun bill(name: String, amount: String, cadence: Cadence, due: LocalDate, now: Long): Bill {
        val shown = name.trim().take(60)
        return Bill(name = shown, payeeKey = BillTxn.keyOf(shown) ?: shown.lowercase(), expectedAmountMinor = Money.parse(amount)!!, cadence = cadence.key,
            anchorEpochDay = due.toEpochDay(), status = Bill.ACTIVE, createdFrom = Bill.MANUAL, createdAt = now)
    }
}

private val dateShown = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

/** A row that shows the chosen date and opens Material's date picker. [upTo] is the last day that can be chosen, when there is one. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DateRow(label: String, date: LocalDate, onPick: (LocalDate) -> Unit, upTo: LocalDate? = null) {
    val c = LocalPb.current
    var open by remember { mutableStateOf(false) }
    Card(padded = false) {
        ValueRow(label, date.format(dateShown), onClick = { open = true }, leading = { LineIcon(Glyph.Clock, c.ink) }, trailing = { LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
    }
    if (open) {
        val limit = upTo?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        val state = androidx.compose.material3.rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = limit == null || utcTimeMillis <= limit
            },
        )
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = { QuietButton("Choose", { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; open = false }) },
            dismissButton = { QuietButton("Cancel", { open = false }) },
        ) { androidx.compose.material3.DatePicker(state) }
    }
}

/**
 * Asks before a form with work in it is left, by the system's Back or by the page's own arrow. Returns what the arrow should do.
 * [unsaved] is worked out by the form's own rule; with nothing to lose, Back leaves at once as on any page.
 */
@Composable
private fun askBeforeLeaving(unsaved: Boolean, lost: String, leave: () -> Unit): () -> Unit {
    val c = LocalPb.current
    var asking by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = unsaved && !asking) { asking = true }
    if (asking) androidx.compose.material3.AlertDialog(
        onDismissRequest = { asking = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
        title = { androidx.compose.material3.Text("Leave without saving?", style = PbType.heading) },
        text = { androidx.compose.material3.Text(lost, style = PbType.body) },
        confirmButton = { QuietButton("Leave", danger = true, onClick = { asking = false; leave() }) },
        dismissButton = { QuietButton("Keep editing", { asking = false }) },
    )
    return { if (unsaved) asking = true else leave() }
}

/**
 * Adds a transaction nothing else reports (cash, mostly), or changes one typed in earlier ([editId]).
 * Nothing is saved until Save. Back leaves without saving, and asks first when there is something typed to lose.
 * [onSaved] is given the ledger id of the entry, so the owner can be shown the payment that was saved.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManualTransactionScreen(dao: PassbookDao, editId: Long?, onBack: () -> Unit, onSaved: (Long) -> Unit = { onBack() }, onDeleted: () -> Unit = onBack) {
    val c = LocalPb.current
    val app = LocalContext.current.applicationContext as PassbookApp
    val scope = rememberCoroutineScope()
    val zone = remember { MoneyTime.zone }
    val today = remember { LocalDate.now(zone) }
    val accounts by remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val places = remember(accounts) { listOf(ManualForm.Where.Cash) + accounts.filter { it.kind != Manual.KIND_CASH }.map { ManualForm.Where(it.name, it.kind, it.masked) } }

    var outgoing by rememberSaveable { mutableStateOf(true) }
    var amount by rememberSaveable { mutableStateOf("") }
    var payee by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var whereLabel by rememberSaveable { mutableStateOf(ManualForm.Where.Cash.label) }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var keepTime by rememberSaveable { mutableStateOf<Long?>(null) }
    var kept by remember { mutableStateOf<ManualForm.Where?>(null) }   // the entry's own account, in case the ledger no longer lists it
    var loaded by rememberSaveable { mutableStateOf(editId == null) }
    var missing by remember { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    // What the form opened on. A new entry opens empty; a saved one is read below. Not saved with the fields: after the screen is
    // rebuilt it is read again, so what counts as a change is still measured against the entry as it is stored.
    var opened by remember { mutableStateOf(if (editId == null) ManualForm.Draft(day = today.toEpochDay()) else null) }

    // Editing: the form starts from the saved entry, once.
    LaunchedEffect(editId) {
        if (editId == null) return@LaunchedEffect
        val m = app.db.manualDao().get(editId)
        if (m == null) { if (!loaded) missing = true; return@LaunchedEffect }
        val saved = ManualForm.draft(m, zone)
        kept = ManualForm.Where(m.accountName, m.accountKind, m.masked)
        if (!loaded) {
            outgoing = saved.outgoing; amount = saved.amount; payee = saved.payee; note = saved.note; categoryId = saved.categoryId
            day = saved.day; whereLabel = saved.where; keepTime = m.postedAt
            loaded = true
        }
        opened = saved
    }
    val choices = remember(places, kept) { (places + listOfNotNull(kept)).distinctBy { it.label } }
    val where = choices.firstOrNull { it.label == whereLabel } ?: ManualForm.Where.Cash
    val date = LocalDate.ofEpochDay(day)
    val problem = ManualForm.problem(amount, payee, date, today)
    // Each problem is said under the field it is about, once Save has been tried.
    val amountProblem = problem.takeIf { tried && (amount.isBlank() || Money.parse(amount) == null) }
    val payeeProblem = problem.takeIf { tried && amountProblem == null && payee.isBlank() }
    val dateProblem = problem.takeIf { tried && amountProblem == null && payeeProblem == null && it != null }

    fun save() {
        tried = true
        if (problem != null || saving) return
        saving = true
        scope.launch {
            val entry = ManualForm.transaction(editId ?: 0, amount, outgoing, payee, date, where, categoryId, note, Instant.now(), zone, keepTime)
            val id = app.db.withTransaction {
                val id = if (editId == null) app.db.manualDao().insert(entry) else { app.db.manualDao().update(entry); editId }
                Manual.apply(dao, app.db.manualDao())
                id
            }
            onSaved(Manual.BASE + id)
        }
    }
    val leave = askBeforeLeaving(
        !saving && ManualForm.unsaved(opened, ManualForm.Draft(outgoing, amount, payee, day, where.label, categoryId, note)),
        if (editId == null) "What you typed here will be lost." else "Your changes to this transaction will be lost.", onBack)

    if (confirmDelete && editId != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmDelete = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.inkMuted,
        title = { androidx.compose.material3.Text("Delete this transaction?", style = PbType.heading) },
        text = { androidx.compose.material3.Text("It was typed in by you, so it is not in any email or statement and cannot be brought back.", style = PbType.body) },
        confirmButton = { QuietButton("Delete", danger = true, onClick = {
            confirmDelete = false; saving = true
            scope.launch { app.db.withTransaction { app.db.manualDao().delete(editId); Manual.apply(dao, app.db.manualDao()) }; onDeleted() }
        }) },
        dismissButton = { QuietButton("Keep it", { confirmDelete = false }) },
    )

    Screen(c.toneTxn, if (editId == null) "Add transaction" else "Edit transaction", root = false, onBack = leave) {
        if (missing) { item(key = "gone") { GoneCard("transaction") }; return@Screen }
        if (!loaded) return@Screen
        item(key = "direction") {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                ChoiceChip("Money out", outgoing, { if (!outgoing) { outgoing = true; categoryId = null } })
                ChoiceChip("Money in", !outgoing, { if (outgoing) { outgoing = false; categoryId = null } })
            }
        }
        // The amount is what the entry is about, so it is the hero: large, centred, set like every other figure.
        item(key = "amount") { AmountEntry(amount, { amount = it.take(14) }, amountProblem) }
        item(key = "what") {
            Card {
                EntryField(payee, { payee = it.take(60) }, if (outgoing) "Paid to" else "Received from")
                if (payeeProblem != null) FieldProblem(payeeProblem)
            }
        }
        item(key = "date") {
            Column {
                DateRow("Date", date, { day = it.toEpochDay() }, upTo = today)
                if (dateProblem != null) FieldProblem(dateProblem, Modifier.padding(horizontal = PbSpace.s4))
            }
        }
        item(key = "where") {
            Card {
                Label(if (outgoing) "Paid from" else "Received in")
                Gap(PbSpace.s2)
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    // Each account wears its bank's mark, so the right one is picked by sight; cash has none.
                    choices.forEach { p -> ChoiceChip(p.label, p.label == where.label, { whereLabel = p.label },
                        // Cash has no bank; it gets a plain round mark so every chip in the set is the same height and shape.
                        leading = { if (p.kind == Manual.KIND_CASH) androidx.compose.foundation.layout.Box(Modifier.size(28.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.gain.copy(alpha = 0.22f)), contentAlignment = androidx.compose.ui.Alignment.Center) { T("₹", PbType.control, c.gain) }
                            else Logo(Brands.bank(p.name), p.name, size = 28.dp) }) }
                }
                if (where.kind != Manual.KIND_CASH) {
                    Gap(PbSpace.s3)
                    T("Balances come from the bank's own figures and are not changed by this entry. If the bank later reports the same payment, both will show; delete this one then.", PbType.caption, c.inkMuted)
                }
            }
        }
        item(key = "category") {
            Card {
                Label("Category (optional)")
                Gap(PbSpace.s2)
                CategoryPicker(categoryId, { id -> categoryId = if (categoryId == id) null else id }, allow = { if (outgoing) it.kind != "income" else it.kind != "expense" })
                if (categoryId == null) { Gap(PbSpace.s3); T("Left empty, it waits in Review until you file it.", PbType.caption, c.inkMuted) }
            }
        }
        item(key = "note") { Card { EntryField(note, { note = it.take(200) }, "Note (optional)") } }
        // Each reason is said under its own field; beside the button, only that nothing was saved, in case the field has scrolled away.
        if (tried && problem != null) item(key = "problem") { T("Not saved yet. " + problem, PbType.caption, c.loss, Modifier.padding(horizontal = PbSpace.s1)) }
        item(key = "save") { PrimaryButton(if (saving) "Saving" else if (editId == null) "Save transaction" else "Save changes", ::save, enabled = !saving, loading = saving) }
        if (editId != null) item(key = "delete") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { QuietButton("Delete this transaction", { confirmDelete = true }, enabled = !saving, danger = true) } }
    }
}

/** Sets up a bill the detector has not found: something new, yearly-ish, or paid in cash. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManualBillScreen(billsDao: BillsDao, onDone: () -> Unit) {
    val c = LocalPb.current
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now(MoneyTime.zone) }
    var name by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var cadence by rememberSaveable { mutableStateOf(Cadence.Monthly) }
    var day by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val problem = ManualForm.billProblem(name, amount)
    val leave = askBeforeLeaving(!saving && (name.isNotBlank() || amount.isNotBlank()), "What you typed here will be lost.", onDone)

    Screen(c.toneNeutral, "Add a bill", root = false, onBack = leave) {
        item(key = "what") {
            Card {
                EntryField(name, { name = it.take(60) }, "Who it is paid to")
                Gap(PbSpace.s1)
                T("Use the name as it shows on the payment (for example \"FibreNet Broadband\"), so payments are matched to the bill.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s3)
                EntryField(amount, { amount = it.take(14) }, "Usual amount in rupees", number = true)
            }
        }
        item(key = "cadence") {
            Card {
                Label("How often")
                Gap(PbSpace.s2)
                // Four choices now that a bill can be yearly: they wrap to a second line where the page is narrow or the text large.
                FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2), verticalArrangement = Arrangement.spacedBy(ChipRowGap)) {
                    Cadence.entries.forEach { k -> ChoiceChip(k.label, k == cadence, { cadence = k }) }
                }
            }
        }
        item(key = "due") { DateRow("Next due", LocalDate.ofEpochDay(day), { day = it.toEpochDay() }) }
        if (tried && problem != null) item(key = "problem") { Banner("Not saved yet.", problem, PillTone.Error) }
        item(key = "save") {
            PrimaryButton(if (saving) "Saving" else "Save bill", {
                tried = true
                if (problem == null && !saving) {
                    saving = true
                    scope.launch { billsDao.insert(ManualForm.bill(name, amount, cadence, LocalDate.ofEpochDay(day), System.currentTimeMillis())); onDone() }
                }
            }, enabled = !saving, loading = saving)
        }
    }
}


/** The amount of a typed-in entry, as the page's hero: a large centred figure with the rupee sign set small before it, like [Amount]. */
@Composable
private fun AmountEntry(value: String, onChange: (String) -> Unit, problem: String?) {
    val c = LocalPb.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val style = PbType.amountHero.copy(color = c.ink, fontFeatureSettings = "tnum")
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Type the amount") { focus.requestFocus() }
            .padding(vertical = PbSpace.s3),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        T("Amount", PbType.control, c.inkMuted)
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, singleLine = true, textStyle = style, cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).keepInViewWhileTyping().semantics { contentDescription = "Amount in rupees" },
            decorationBox = { field ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    T("₹", style.copy(fontSize = style.fontSize * 0.55f), if (problem != null) c.loss else c.inkMuted, Modifier.padding(top = 6.dp, end = 2.dp))
                    androidx.compose.foundation.layout.Box(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                        if (value.isEmpty()) T("0", style, c.inkFaint)
                        field()
                    }
                }
            },
        )
        // Underlines the figure the way a field is underlined, so it reads as something to type into; the error colour when wrong.
        androidx.compose.foundation.layout.Box(Modifier.padding(top = PbSpace.s1).width(160.dp).height(2.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (problem != null) c.loss else c.borderControl.copy(alpha = 0.5f)))
        if (problem != null) FieldProblem(problem, Modifier.padding(top = PbSpace.s2), centred = true)
    }
}

/** What is wrong with one field, said directly beneath it. */
@Composable
private fun FieldProblem(text: String, modifier: Modifier = Modifier, centred: Boolean = false) {
    val c = LocalPb.current
    androidx.compose.foundation.text.BasicText(text, modifier.padding(top = PbSpace.s2).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
        PbType.caption.copy(color = c.loss, textAlign = if (centred) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start))
}

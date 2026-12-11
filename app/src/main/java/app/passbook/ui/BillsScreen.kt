package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.passbook.bills.Bill
import app.passbook.bills.BillState
import app.passbook.bills.BillStates
import app.passbook.bills.BillStatus
import app.passbook.bills.BillsDao
import app.passbook.bills.BillsUi
import app.passbook.bills.BillsViewModel
import app.passbook.bills.Detector
import app.passbook.bills.Suggestion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---- Bills: overdue, upcoming, paid this cycle, then suggestions ----

/**
 * The list's data lives in a view model tied to this screen's navigation entry. That is what keeps the
 * scroll position on returning from a bill: the rows are already there on the first frame, so the
 * saved position of the list inside `Screen` can be restored instead of being clamped to an empty list.
 */
@Composable
fun BillsScreen(dao: BillsDao, onBack: (() -> Unit)?, openBill: (Long) -> Unit, onAdd: () -> Unit = {}) {
    val c = LocalPb.current
    val vm: BillsViewModel = viewModel(factory = BillsViewModel.factory(dao))
    val loaded: BillsUi? by vm.ui.collectAsStateWithLifecycle()
    var showIgnored by rememberSaveable { mutableStateOf(false) }
    val ui = loaded

    Screen(c.toneNeutral, "Bills", root = onBack == null, onBack = onBack, trailing = {
        androidx.compose.material3.FilledTonalIconButton(onClick = onAdd, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Add a bill" },
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.surfaceRaised)) { LineIcon(Glyph.Plus, c.ink, 22.dp) }
    }) {
        item(key = "summary") { BillsSummary(ui) }
        if (ui == null) {
            // Same shape as a bill card, so the list does not jump when the first read lands.
            item(key = "loading") { Card { Box(Modifier.fillMaxWidth().height(112.dp)) { T("Reading bills", PbType.caption, c.inkFaint) } } }
            return@Screen
        }

        if (ui.active.isEmpty()) item(key = "empty") { EmptyBills(ui, Modifier.animateItem()) }

        // A bill paid this cycle that comes round again inside the period is upcoming again: it is listed there, at what is
        // expected, so the list agrees with the total above it.
        val horizon = ui.today.plusDays(BillsUi.HORIZON_DAYS)
        val dueAgain = ui.paid.filter { !it.nextDue.isAfter(horizon) }
        billSection("Overdue", ui.overdue, openBill)
        billSection("Upcoming", (ui.upcoming + dueAgain).sortedBy { if (it in dueAgain) it.nextDue else it.dueDate }, openBill, today = ui.today, again = dueAgain.toSet())
        billSection("Paid this cycle", ui.paid - dueAgain.toSet(), openBill)

        if (ui.suggestions.isNotEmpty()) {
            header("Suggestions")
            items(ui.suggestions, key = { "sug-${it.key}" }) { s ->
                SuggestionCard(s, onAdd = { vm.add(s) }, onIgnore = { vm.ignore(s) }, Modifier.animateItem())
            }
        }

        if (ui.ignored.isNotEmpty()) {
            item(key = "ignored") {
                Card(Modifier.animateItem().animateContentSize(), padded = false) {
                    ListRow(
                        "Ignored · ${ui.ignored.size}",
                        Modifier.semantics { stateDescription = if (showIgnored) "Expanded" else "Collapsed" },
                        caption = if (showIgnored) "Tap one to restore it as a bill" else "Not treated as recurring. Tap to show.",
                        onClick = { showIgnored = !showIgnored },
                    )
                    if (showIgnored) ui.ignored.forEach { s ->
                        Rule()
                        ListRow(s.bill.name, caption = "${s.cadence.label} · ${Detector.rupees(s.bill.expectedAmountMinor)}", onClick = { openBill(s.bill.id) })
                    }
                }
            }
        }


    }
}

private fun LazyListScope.header(title: String) = item(key = "bills-sec-$title") {
    Heading(title, modifier = Modifier.animateItem().padding(top = PbSpace.s3))
}

private fun LazyListScope.billSection(title: String, states: List<BillState>, openBill: (Long) -> Unit, today: LocalDate? = null, again: Set<BillState> = emptySet()) {
    if (states.isEmpty()) return
    header(title)
    items(states, key = { "bill-${it.bill.id}" }) { s -> BillCard(s, onClick = { openBill(s.bill.id) }, Modifier.animateItem(), dueAgainFrom = today.takeIf { s in again }) }
}

/** Three totals, each with its period. The card keeps its height while loading and when a total is zero. */
@Composable
private fun BillsSummary(ui: BillsUi?) {
    val c = LocalPb.current
    Card(padded = false) {
        Column(Modifier.readAsOne().padding(PbSpace.s4)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Due in the next ${BillsUi.HORIZON_DAYS} days", Modifier.weight(1f))
                if (ui != null) InfoButton("Bills", listOf(howFound(ui), coverage(ui), "Suggestions are payments that look recurring. Ignored ones are not suggested again."))
            }
            val until = ui?.today?.plusDays(BillsUi.HORIZON_DAYS)
            // Suggestions are not bills yet, but saying "nothing due" while they fall due sooner would be wrong.
            val suggestedSoon = ui?.suggestions?.count { !it.nextDue.isAfter(until) } ?: 0
            when {
                ui == null -> T("—", PbType.amountHero, c.inkFaint, Modifier.padding(vertical = PbSpace.s2).says("Loading"))
                ui.dueSoon.isEmpty() -> T("No tracked bill due", PbType.section, c.ink, Modifier.padding(vertical = PbSpace.s3))
                else -> Amount(ui.dueSoonMinor, PbType.amountHero, Modifier.padding(vertical = PbSpace.s2), showPaise = false)
            }
            T(when {
                ui == null -> " "
                ui.dueSoon.isEmpty() && suggestedSoon > 0 -> "$suggestedSoon suggested ${if (suggestedSoon == 1) "payment looks" else "payments look"} due before ${until!!.shortDate()}. Add the ones that are bills."
                ui.dueSoon.isEmpty() -> "Nothing due until ${until!!.shortDate()}"
                else -> "${bills(ui.dueSoon.size)} · to ${until!!.shortDate()}"
            }, PbType.caption, c.inkMuted, maxLines = 2)
        }
        Rule()
        Row(Modifier.fillMaxWidth()) {
            Field(
                "Overdue now",
                when { ui == null -> "—"; ui.overdue.isEmpty() -> "None"; else -> Detector.rupees(ui.overdueMinor) },
                Modifier.weight(1f).padding(PbSpace.s4),

            )
            Field(
                "Paid this cycle",
                when { ui == null -> "—"; ui.paid.isEmpty() -> "None"; else -> Detector.rupees(ui.paidMinor) },
                Modifier.weight(1f).padding(PbSpace.s4),

            )
        }
    }
}

@Composable
private fun EmptyBills(ui: BillsUi, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier) {
        Heading("No bills set up yet", PbType.heading)
        Gap(PbSpace.s2)
        T(
            if (ui.suggestions.isNotEmpty()) "Add the suggestions below that are bills, and they are tracked here."
            else "Nothing recurring found yet.",
            PbType.body, c.inkMuted,
        )
        if (ui.suggestions.isEmpty()) {
            Gap(PbSpace.s3)
            T(coverage(ui), PbType.caption, c.inkMuted)
        }
    }
}

/** Says how much history there was to look at, so "nothing found" can be told apart from "nothing to look at". */
private fun coverage(ui: BillsUi): String {
    val from = ui.historyFrom; val to = ui.historyTo
    if (from == null || to == null) return "No outgoing payments have been read yet. Connect a source and bills will be suggested from what is read."
    val days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1
    val span = "Outgoing payments read so far cover ${from.shortDate()} to ${to.shortDate()} ($days day${if (days == 1L) "" else "s"}, ${ui.paymentCount} payments)."
    return if (days < 56) "$span A monthly payment needs to be seen twice, so about two months of history." else span
}

private fun howFound(ui: BillsUi): String {
    val from = ui.historyFrom; val to = ui.historyTo
    val checked = if (from == null || to == null) "No outgoing payments read yet." else "Checked ${ui.paymentCount} outgoing payments, ${from.shortDate()} to ${to.shortDate()}."
    return "A bill is matched to a payment by payee, amount and date. Own transfers are left out; payments to people count only when the amount is identical three times. $checked"
}

@Composable
fun BillStatePill(state: BillState, modifier: Modifier = Modifier) {
    if (state.bill.status == Bill.IGNORED) { Pill("Ignored", PillTone.Neutral, modifier); return }
    when (state.status) {
        BillStatus.Overdue -> Pill("Overdue", PillTone.Stale, modifier)
        BillStatus.Paid -> Pill("Paid", PillTone.Ok, modifier)
        BillStatus.Upcoming -> Pill(if (state.daysUntilDue == 0L) "Due today" else if (state.daysUntilDue < 0) "Due" else "Upcoming", PillTone.Neutral, modifier)
    }
}

/** One sentence that says where the bill stands, with the dates and amounts it is based on. */
fun billSentence(s: BillState): String = when (s.status) {
    BillStatus.Overdue -> "Was due ${s.dueDate.shortDate()}. No matching payment found since ${s.dueDate.minusDays(s.cadence.early.toLong()).shortDate()}."
    BillStatus.Upcoming -> "Due ${s.dueDate.shortDate()}. Expected amount, ${s.cadence.every}."
    BillStatus.Paid -> {
        val paid = s.paid
        val on = s.paidOn
        if (paid == null || on == null) "" else {
            val diff = BillStates.differenceWords(s.differenceMinor)
            "Paid ${Detector.rupees(paid.paidMinor)} on ${on.shortDate()}" + (if (diff != null) ", $diff" else ", as expected") + ". Next due ${s.nextDue.shortDate()}."
        }
    }
}

/** One bill on one row: who, how often and how much, and where it stands at the trailing edge. Only a late bill is coloured. */
@Composable
private fun BillCard(s: BillState, onClick: () -> Unit, modifier: Modifier = Modifier, dueAgainFrom: LocalDate? = null) {
    val c = LocalPb.current
    Card(modifier, padded = false) {
        // Listed as upcoming again ([dueAgainFrom] is today): when it is next due, at the amount expected, not what was last paid.
        val again = dueAgainFrom != null
        ValueRow(s.bill.name, "${s.cadence.label} · " + when {
            again -> BillStates.dueWords(java.time.temporal.ChronoUnit.DAYS.between(dueAgainFrom, s.nextDue))
            s.status == BillStatus.Paid -> "paid ${s.paidOn?.shortDate().orEmpty()}"
            else -> BillStates.dueWords(s.daysUntilDue)
        }, onClick = onClick, subtitleColor = if (s.status == BillStatus.Overdue) c.stale else null,
            leading = { Logo(Brands.merchant(s.bill.name), s.bill.name) },
            trailing = { Amount(if (again) s.bill.expectedAmountMinor else s.paid?.paidMinor ?: s.bill.expectedAmountMinor, PbType.rowAmount, showPaise = false) })
    }
}

/** A suggestion is a row with its two answers. Why it was suggested is one line; the full evidence is on the bill's own screen once added. */
@Composable
private fun SuggestionCard(s: Suggestion, onAdd: () -> Unit, onIgnore: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier, padded = false) {
        ValueRow(s.name, "${Detector.rupees(s.expectedAmountMinor)} ${s.cadence.every} · seen ${s.occurrences.size} times",
            leading = { Logo(Brands.merchant(s.name), s.name) })
        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s2, bottom = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
            T("Next around ${s.nextDue.shortDate()}", PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 1)
            QuietButton("Ignore", onIgnore, Modifier.named("Ignore ${s.name}"))
            androidx.compose.material3.FilledTonalButton(onClick = onAdd, modifier = Modifier.named("Add ${s.name} as a bill"), colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = c.accentSoft, contentColor = c.accent)) {
                androidx.compose.material3.Text("Add", style = PbType.control)
            }
        }
    }
}

private fun bills(n: Int) = if (n == 1) "1 bill" else "$n bills"

private val shortFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val shortFormatYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "5 Nov", with the year only when it is not this year. */
fun LocalDate.shortDate(): String = format(if (year == MoneyTime.today().year) shortFormat else shortFormatYear)

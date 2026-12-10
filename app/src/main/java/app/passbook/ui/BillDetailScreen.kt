package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import app.passbook.bills.Cadence
import app.passbook.bills.Detector
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// ---- One bill: where it stands, what it is based on, and the few things that can be changed ----

@Composable
fun BillDetailScreen(dao: BillsDao, billId: Long, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val vm: BillsViewModel = viewModel(factory = BillsViewModel.factory(dao))
    val loaded: BillsUi? by vm.ui.collectAsStateWithLifecycle()
    val ui = loaded
    val s = ui?.find(billId)

    Screen(c.toneNeutral, "Bill", root = false, onBack = onBack) {
        if (ui == null) {
            item(key = "loading") { Card { Box(Modifier.fillMaxWidth().height(260.dp)) { T("Reading bill", PbType.caption, c.inkFaint) } } }
            return@Screen
        }
        if (s == null) {
            item(key = "gone") { Card { T("This bill is no longer here", PbType.heading); Gap(PbSpace.s2); T("It may have been removed. Go back to the list of bills.", PbType.body, c.inkMuted) } }
            return@Screen
        }
        val ignored = s.bill.status == Bill.IGNORED

        item(key = "facts") { BillFacts(s, ignored) }

        if (!ignored) {
            section("Adjust")
            item(key = "adjust") { BillAdjust(s, vm) }
        }

        section("Payments matched · ${s.history.size}")
        if (s.history.isEmpty()) item(key = "no-history") {
            Card {
                T("No matching payment in the transactions read so far.", PbType.body)
                Gap(PbSpace.s1)
                T(
                    (if (ui.historyFrom != null && ui.historyTo != null) "They cover ${ui.historyFrom.shortDate()} to ${ui.historyTo.shortDate()}. " else "") +
                        "A payment matches when it goes to the same payee and is within 30% (or ₹50) of the expected amount.",
                    PbType.caption, c.inkMuted,
                )
            }
        }
        items(s.history, key = { "pay-${it.id}" }) { t ->
            Card(Modifier.animateItem(), padded = false) {
                ListRow(
                    Dates.longDate(t.postedAt),
                    caption = "${t.accountName} " + Masked.digits(t.masked) + (BillStates.differenceWords(t.paidMinor - s.bill.expectedAmountMinor)?.let { " · $it" } ?: ""),
                    onClick = { openTxn(t.id) },
                ) { Amount(t.paidMinor, PbType.figure, showPaise = false) }
            }
        }

        item(key = "action") {
            Column(Modifier.fillMaxWidth().animateContentSize().padding(top = PbSpace.s3), horizontalAlignment = Alignment.CenterHorizontally) {
                Crossfade(ignored, label = "bill-action") { isIgnored ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                        if (isIgnored) {
                            T("Ignored. It is not tracked, and Passbook will not suggest it again.", PbType.caption, c.inkMuted)
                            PrimaryButton("Track as a bill again", { vm.setStatus(s.bill.id, Bill.ACTIVE) })
                        } else {
                            QuietButton("Mark as not recurring", { vm.setStatus(s.bill.id, Bill.IGNORED) })
                            T("It stops being tracked and is not suggested again. You can undo this from Ignored in Bills.", PbType.caption, c.inkMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BillFacts(s: BillState, ignored: Boolean) {
    val c = LocalPb.current
    val last = s.history.firstOrNull()
    Card(Modifier.animateContentSize(), padded = false) {
        // The bill's name, where it came from and where it stands, in one stop; the logo is a picture of the name.
        Row(Modifier.fillMaxWidth().readAsOne().padding(PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Logo(Brands.merchant(s.bill.name), s.bill.name, size = 48.dp, modifier = Modifier.unspoken())
            Column(Modifier.weight(1f)) {
                T(s.bill.name, PbType.heading, maxLines = 2)
                T(if (s.bill.createdFrom == Bill.SUGGESTED) "From a suggestion, ${Dates.dayMonth(s.bill.createdAt)}" else "Added by you, ${Dates.dayMonth(s.bill.createdAt)}", PbType.caption, c.inkMuted)
            }
            BillStatePill(s)
        }
        Rule()
        Column(Modifier.readAsOne().padding(PbSpace.s4)) {
            Label("Expected amount")
            Amount(s.bill.expectedAmountMinor, PbType.amountHero, Modifier.padding(vertical = PbSpace.s2), showPaise = false)
            if (ignored) T("Not treated as recurring.", PbType.body, c.inkMuted)
            else {
                T(
                    when (s.status) { BillStatus.Paid -> "Paid for this cycle"; else -> BillStates.dueWords(s.daysUntilDue).replaceFirstChar { it.uppercase() } },
                    PbType.bodyStrong, if (s.status == BillStatus.Overdue) c.stale else c.ink,
                )
                T(billSentence(s), PbType.caption, c.inkMuted)
            }
        }
        Rule()
        Row(Modifier.fillMaxWidth()) {
            Field("Repeats", s.cadence.label, Modifier.weight(1f).padding(PbSpace.s4), caption = dueDayWords(s))
            Box(Modifier.size(1.dp, 88.dp).background(c.hairline))
            Field(
                "Next due", if (ignored) "Not tracked" else s.nextDue.format(longFormat), Modifier.weight(1f).padding(PbSpace.s4),
                caption = if (ignored) " " else java.time.temporal.ChronoUnit.DAYS.between(MoneyTime.today(), s.nextDue).let(BillStates::dueWords),
            )
        }
        Rule()
        val remembered = s.bill.lastPaidAt
        Field(
            "Last paid",
            when {
                last != null -> "${Dates.longDate(last.postedAt)} · ${Detector.rupees(last.paidMinor)}"
                remembered != null -> Dates.longDate(remembered)
                else -> "No matching payment found"
            },
            Modifier.padding(PbSpace.s4),
            caption = when {
                last != null -> "${last.accountName} " + Masked.digits(last.masked)
                remembered != null -> "Remembered from an earlier read; that payment is not in the current transactions"
                else -> "Nothing to this payee near this amount has been read"
            },
        )
    }
}

@Composable
private fun BillAdjust(s: BillState, vm: BillsViewModel) {
    val c = LocalPb.current
    val expected = s.bill.expectedAmountMinor
    val step = when { expected < 500_00L -> 10_00L; expected < 5_000_00L -> 50_00L; else -> 100_00L }
    val lastPaid = s.history.firstOrNull()?.paidMinor
    Card(Modifier.animateContentSize(), padded = false) {
        Stepper("Expected amount", Detector.rupees(expected), "in steps of ${Detector.rupees(step)}",
            onLess = { vm.setExpectedAmount(s.bill.id, (expected - step).coerceAtLeast(1_00L)) }, onMore = { vm.setExpectedAmount(s.bill.id, expected + step) })
        if (lastPaid != null && lastPaid != expected) {
            Row(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, bottom = PbSpace.s3)) {
                Box(Modifier.height(PbSpace.s8), contentAlignment = Alignment.Center) {
                    Chip("Use last paid, ${Detector.rupees(lastPaid)}", onClick = { vm.setExpectedAmount(s.bill.id, lastPaid) })
                }
            }
        }
        Rule()
        Stepper("Due day", dueDayWords(s), "moves every due date by a day",
            onLess = { vm.shiftDueDay(s.bill, -1) }, onMore = { vm.shiftDueDay(s.bill, 1) })
        Rule()
        T("Changing these re-checks which payments match. Nothing in your transactions is changed.", PbType.caption, c.inkMuted, Modifier.padding(PbSpace.s4))
    }
}

@Composable
private fun Stepper(label: String, value: String, caption: String, onLess: () -> Unit, onMore: () -> Unit) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        // One stop, and spoken again when a press on − or + changes it, so the new value is heard without going back to look.
        Column(Modifier.weight(1f).readAsOne().announced(), verticalArrangement = Arrangement.spacedBy(PbSpace.s1)) {
            Label(label)
            T(value, PbType.bodyStrong)
            T(caption, PbType.caption, c.inkMuted)
        }
        StepButton("−", "Decrease ${label.lowercase()}", onLess)
        StepButton("+", "Increase ${label.lowercase()}", onMore)
    }
}

@Composable
private fun StepButton(sign: String, description: String, onClick: () -> Unit) {
    val c = LocalPb.current
    Box(
        Modifier.size(PbSpace.s8).clip(CircleShape).background(c.surfaceRaised).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { T(sign, PbType.section, c.accent, Modifier.unspoken()) }
}

private val longFormat = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

/** "Day 5 of each month", "Every Tuesday", "Day 5, every 3 months". */
private fun dueDayWords(s: BillState): String {
    val anchor = LocalDate.ofEpochDay(s.bill.anchorEpochDay)
    return when (s.cadence) {
        Cadence.Weekly -> "Every ${anchor.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
        Cadence.Monthly -> "Day ${anchor.dayOfMonth} of each month"
        Cadence.Quarterly -> "Day ${anchor.dayOfMonth}, every 3 months"
    }
}

package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.passbook.bills.BillState
import app.passbook.bills.Detector
import app.passbook.bills.DueCalendar
import app.passbook.data.MoneyTime
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val dayOfMonth = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)

/** What a day's mark and its lines say about one entry, in a word or two. */
internal object DueCalendarWords {
    fun status(e: DueCalendar.Entry): String = when { e.paid -> "paid"; e.late -> "not paid yet"; else -> "to come" }
    /** A marked day as a screen reader says it: "15 December: 2 payments, 5,799 rupees". The rupee sign is never left for it to read. */
    fun day(day: LocalDate, entries: List<DueCalendar.Entry>): String =
        "${day.format(dayOfMonth)}: ${if (entries.size == 1) "1 payment" else "${entries.size} payments"}, ${Spoken.amount(entries.sumOf { it.amountMinor })}"
}

/**
 * The month as a calendar on the Bills page: a mark on each day something falls due or was paid, the month's total above it, and
 * the day's own lines beneath when a marked day is tapped. The arrows move a month back or forward. It draws what the lists on
 * the page already say ([DueCalendar]); nothing here is a different figure.
 */
@Composable
internal fun DueCalendarCard(bills: List<BillState>, others: List<DueCalendar.Other>, today: LocalDate, openBill: (Long) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    var offset by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable(offset) { mutableStateOf<Int?>(null) }
    val ym = YearMonth.from(today).plusMonths(offset.toLong())
    val m = remember(bills, others, ym) { DueCalendar.month(ym, bills, others, MoneyTime.zone) }
    Card(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Calendar · ${ym.format(monthYear)}", Modifier.weight(1f))
            Step("Earlier month", flipped = true) { offset-- }
            Step("Later month", flipped = false) { offset++ }
        }
        T(DueCalendar.words(m, Detector::rupees), PbType.caption, c.inkMuted)
        Gap(PbSpace.s3)
        // The initials are decoration for the eye; each marked day says its own date in full.
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { T(it, PbType.caption.copy(textAlign = TextAlign.Center), c.inkFaint, Modifier.weight(1f)) }
        }
        val weeks = (m.leading + m.length + 6) / 7
        for (w in 0 until weeks) Row(Modifier.fillMaxWidth()) {
            for (col in 0..6) {
                val d = w * 7 + col - m.leading + 1
                Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.Center) { if (d in 1..m.length) DayCell(ym.atDay(d), m.on(d), isToday = ym.atDay(d) == today, selected = picked == d) { picked = if (picked == d) null else d } }
            }
        }
        val day = picked
        if (day == null) { if (m.entries.isNotEmpty()) T("Tap a marked day to see what falls on it.", PbType.caption, c.inkFaint, Modifier.padding(top = PbSpace.s2)) }
        else {
            Gap(PbSpace.s2); Rule(); Gap(PbSpace.s2)
            T(ym.atDay(day).format(dayOfMonth), PbType.cardTitle, c.inkMuted)
            m.on(day).forEach { e ->
                val open = e.billId?.let { id -> { openBill(id) } }
                Row(Modifier.fillMaxWidth().then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open this bill", onClick = open) else Modifier).readAsOne().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PbSpace.s2)) {
                        T(e.name, PbType.body, maxLines = 1)
                        T("${e.kind.word} · ${DueCalendarWords.status(e)}", PbType.caption, if (e.late) c.loss else c.inkMuted, maxLines = 1)
                    }
                    Amount(e.amountMinor, PbType.rowAmount, showPaise = false)
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, entries: List<DueCalendar.Entry>, isToday: Boolean, selected: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    val marked = entries.isNotEmpty()
    // Late is the one colour that asks for attention; a day wholly paid is in the gain colour; anything still to come is the accent.
    val dot = when { entries.any { it.late } -> c.loss; marked && entries.all { it.paid } -> c.gain; else -> c.accent }
    Column(
        Modifier.size(44.dp).clip(RoundedCornerShape(PbRadius.sm)).then(if (selected) Modifier.background(c.surfaceRaised) else Modifier)
            .then(if (isToday) Modifier.border(1.dp, c.inkFaint, RoundedCornerShape(PbRadius.sm)) else Modifier)
            .then(if (marked) Modifier.clickable(role = Role.Button, onClickLabel = "Show what falls on this day", onClick = onClick).semantics { contentDescription = DueCalendarWords.day(day, entries) } else Modifier.clearAndSetSemantics { }),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        T(day.dayOfMonth.toString(), PbType.caption.copy(fontWeight = if (marked || isToday) FontWeight.SemiBold else FontWeight.Normal, fontFeatureSettings = "tnum"), if (marked || isToday) c.ink else c.inkMuted, maxLines = 1)
        Box(Modifier.padding(top = 3.dp).size(6.dp).clip(CircleShape).then(if (marked) Modifier.background(dot) else Modifier))
    }
}

/** A small arrow button that moves the calendar a month. */
@Composable
private fun Step(says: String, flipped: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    Box(Modifier.size(PbSpace.s8).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says }, contentAlignment = Alignment.Center) {
        LineIcon(if (flipped) Glyph.Back else Glyph.Chevron, c.ink, 20.dp)
    }
}

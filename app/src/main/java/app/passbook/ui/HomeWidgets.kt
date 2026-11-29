package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.passbook.bills.BillStatus
import app.passbook.bills.BillsUi
import app.passbook.data.Account
import app.passbook.data.TxnRow
import kotlin.math.abs

/** Every Home widget opens with the same line: what it is, and a chevron saying it leads somewhere. */
@Composable
private fun WidgetHeader(title: String, trailing: String? = null) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
        Label(title, Modifier.weight(1f))
        if (trailing != null) T(trailing, PbType.caption, c.inkMuted, maxLines = 1)
        LineIcon(Glyph.Chevron, c.accent, 20.dp, Modifier.padding(start = PbSpace.s1))
    }
}

/**
 * A bank account at a glance: whose, which, how much, how fresh, and the shape of the last weeks running
 * edge to edge along the bottom. The whole card opens the account.
 */
@Composable
fun AccountWidget(a: Account, rows: List<TxnRow>, onClick: () -> Unit) {
    val c = LocalPb.current
    val series = remember(a, rows) { balanceSeries(a, rows).let { s -> s.lastOrNull()?.let { last -> s.filter { it.at >= last.at - 45L * 86_400_000L } } ?: s } }
    val stale = a.balanceAsOf?.let { Dates.daysOld(it) >= 3 } == true
    Card(padded = false, onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
            Logo(Brands.bank(a.name), a.name)
            Column(Modifier.weight(1f)) {
                T(bankOf(a).uppercase(), PbType.bodyStrong.copy(letterSpacing = PbType.label.letterSpacing), maxLines = 1)
                T(if (a.masked.isNotEmpty()) "•••• ${a.masked}" else "Account", PbType.caption, c.inkMuted, maxLines = 1)
            }
            LineIcon(Glyph.Chevron, c.accent, 20.dp)
        }
        Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s3)) {
            // The date is part of the label, so the figure is never read as "now" when it is not.
            T(a.balanceAsOf?.let { "Balance on ${Dates.dayMonth(it)}" } ?: "Balance needs a statement", PbType.caption, if (stale) c.stale else c.inkMuted, maxLines = 1)
            Gap(PbSpace.s2); Rule(); Gap(PbSpace.s2)
            if (a.balanceMinor != null) Amount(a.balanceMinor, PbType.amountLg, showPaise = true) else T("—", PbType.amountLg, c.inkFaint)
        }
        if (series.size > 1) {
            Sparkline(series, Modifier.fillMaxWidth().height(104.dp).padding(top = PbSpace.s2), color = c.gain, solid = true)
            Row(Modifier.fillMaxWidth().padding(horizontal = PbSpace.s4, vertical = PbSpace.s2)) {
                T(Dates.dayMonth(series.first().at).uppercase(), PbType.label, c.inkMuted, Modifier.weight(1f))
                T(Dates.dayMonth(series.last().at).uppercase(), PbType.label, c.inkMuted)
            }
        } else Gap(PbSpace.s4)
    }
}

/** Credit cards together: one row each with what is owed. Opens the Cards page. */
@Composable
fun CardsWidget(cards: List<Account>, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false, onClick = onClick) {
        WidgetHeader("Cards", cards.mapNotNull { it.balanceMinor }.takeIf { it.isNotEmpty() }?.let { Money.plain(abs(it.sum())) + " owed" })
        cards.forEachIndexed { i, a ->
            if (i > 0) Rule()
            ValueRow(bankOf(a), "Card ··${a.masked}", leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                Column(horizontalAlignment = Alignment.End) {
                    if (a.balanceMinor != null) Amount(abs(a.balanceMinor), PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint)
                    T(a.balanceAsOf?.let { Dates.dayMonth(it) } ?: "needs a statement", PbType.caption, c.inkMuted, maxLines = 1)
                }
            })
        }
    }
}

/** What is due next. With nothing set up it says so in one line and points at any suggestions waiting. */
@Composable
fun BillsWidget(ui: BillsUi?, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false, onClick = onClick) {
        val next = ui?.let { it.overdue + it.upcoming }.orEmpty()
        WidgetHeader("Bills", ui?.takeIf { it.dueSoon.isNotEmpty() }?.let { Money.plain(it.dueSoonMinor) + " in ${app.passbook.bills.BillsUi.HORIZON_DAYS} days" })
        if (next.isEmpty()) {
            Row(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
              val today = java.time.LocalDate.now()
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  T(today.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH), PbType.bodyStrong)
                  T(today.year.toString(), PbType.label, c.inkMuted)
              }
              androidx.compose.foundation.layout.Box(Modifier.width(1.dp).height(36.dp).background(c.hairline))
              T(when {
                ui == null -> " "
                ui.suggestions.isNotEmpty() -> "${ui.suggestions.size} recurring payment${if (ui.suggestions.size == 1) "" else "s"} found. Review them to start tracking bills."
                ui.paid.isNotEmpty() -> "Everything for this cycle is paid."
                else -> "Nothing due. Bills appear here once a payment repeats."
              }, PbType.body, c.inkMuted, Modifier.weight(1f))
            }
        } else next.take(3).forEachIndexed { i, s ->
            if (i > 0) Rule()
            ValueRow(s.bill.name, app.passbook.bills.BillStates.dueWords(s.daysUntilDue), subtitleColor = if (s.status == BillStatus.Overdue) c.stale else null,
                leading = { Logo(Brands.merchant(s.bill.name), s.bill.name) }, trailing = { Amount(s.bill.expectedAmountMinor, PbType.rowAmount, showPaise = false) })
        }
    }
}

/** One line of the investments widget: a name, its value, and its return when that is known. */
class InvestLine(val name: String, val valueMinor: Long, val gainPct: String?, val up: Boolean)

/** What is invested and the three largest holdings, as a small table. Opens Investments. */
@Composable
fun InvestWidget(title: String, totalMinor: Long?, caption: String, lines: List<InvestLine>, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false, onClick = onClick) {
        WidgetHeader("Investments")
        Column(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s4)) {
            T(title, PbType.caption, c.inkMuted, maxLines = 1)
            if (totalMinor != null) Amount(totalMinor, PbType.amountLg, showPaise = false) else T("—", PbType.amountLg, c.inkFaint)
            T(caption, PbType.caption, c.inkMuted, maxLines = 1)
            if (lines.isNotEmpty()) {
                Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3)
                Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                    T("Top holdings", PbType.caption, c.inkMuted, Modifier.weight(1f)); T("Value", PbType.caption, c.inkMuted)
                    if (lines.any { it.gainPct != null }) T("Rtn.", PbType.caption, c.inkMuted, Modifier.width(64.dp).padding(start = PbSpace.s3))
                }
                lines.take(5).forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        T(l.name, PbType.body, modifier = Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 1)
                        T(Money.plain(l.valueMinor), PbType.body.copy(fontFeatureSettings = "tnum"), c.ink, maxLines = 1)
                        if (l.gainPct != null) androidx.compose.foundation.layout.Box(Modifier.width(64.dp).padding(start = PbSpace.s3), contentAlignment = Alignment.CenterEnd) {
                            T(l.gainPct, PbType.caption.copy(fontFeatureSettings = "tnum"), if (l.up) c.gain else c.loss,
                                Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).background(if (l.up) c.gainSoft else c.lossSoft).padding(horizontal = 6.dp, vertical = 1.dp), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

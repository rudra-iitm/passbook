package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.passbook.bills.BillStatus
import app.passbook.bills.BillsUi
import app.passbook.data.Account

/** Every Home widget opens with the same line: what it is, and a chevron saying it leads somewhere. */
@Composable
private fun WidgetHeader(title: String, trailingMinor: Long? = null, trailingWords: String = "") {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s3, top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
        Label(title, Modifier.weight(1f))
        if (trailingMinor != null) Amount(trailingMinor, PbType.caption, showPaise = false, tint = c.inkMuted, suffix = trailingWords)
        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp, Modifier.padding(start = PbSpace.s1))
    }
}

/**
 * Bank accounts together: one row each with its balance and the day that balance is from. A balance more than a few days old says
 * so in the caution colour. Each row opens its account, where the balance over time is drawn.
 */
@Composable
fun AccountsWidget(accounts: List<Account>, onOpen: (Long) -> Unit) {
    val c = LocalPb.current
    Card(padded = false) {
        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
            Label("Accounts", Modifier.weight(1f))
            accounts.mapNotNull { it.balanceMinor }.takeIf { it.size == accounts.size && it.size > 1 }?.let { Amount(Rounded.total(it), PbType.caption, showPaise = false, tint = c.inkMuted, suffix = " in all") }
        }
        accounts.forEachIndexed { i, a ->
            if (i > 0) Rule(Modifier.padding(start = 68.dp))
            val stale = a.balanceAsOf?.let { Dates.daysOld(it) >= 3 } == true
            ValueRow(bankOf(a), ("Account " + Masked.digits(a.masked)).trim(), onClick = { onOpen(a.id) }, leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                Column(horizontalAlignment = Alignment.End) {
                    if (a.balanceMinor != null) Amount(a.balanceMinor, PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint)
                    // The date is beside the figure, so it is never read as "now" when it is not.
                    T(a.balanceAsOf?.let { "as of " + Dates.dayMonth(it) + if (stale) ", ${Dates.daysOld(it)} days ago" else "" } ?: "needs a statement", PbType.caption, if (stale) c.stale else c.inkMuted, maxLines = 1)
                }
            })
        }
    }
}

/**
 * The figure at the head of Home's cards widget: what is owed on [cards], or null when no card's balance is known. Each card owes by
 * the one rule ([CardBalance.owedMinor]), so a card in credit never cancels another's debt, and the figure is net worth's "On cards".
 */
internal fun cardsOwedMinor(cards: List<Account>): Long? = NetWorth.owedParts(cards).takeIf { it.isNotEmpty() }?.let(Rounded::total)

/**
 * The line under a card's figure in Home's widget: that it is in credit when it is, and the day the figure is true on, or that a
 * statement is needed when there is no figure to date. The day is the account's own, which the ledger sets to the newest payment
 * the balance counts: the day the card's own page gives ([CardView.owedAsOf]).
 */
internal fun cardWidgetCaption(a: Account): String =
    (if ((a.balanceMinor?.let(CardBalance::heldMinor) ?: 0L) > 0) "in credit · " else "") + (a.balanceAsOf?.takeIf { a.balanceMinor != null }?.let { Dates.dayMonth(it) } ?: "needs a statement")

/** Credit cards together: one row each with what is owed and the day that figure is true on. Opens the Cards page. */
@Composable
fun CardsWidget(cards: List<Account>, onClick: () -> Unit) {
    val c = LocalPb.current
    Card(padded = false, onClick = onClick) {
        WidgetHeader("Cards", cardsOwedMinor(cards), " owed")
        cards.forEachIndexed { i, a ->
            if (i > 0) Rule()
            ValueRow(bankOf(a), ("Card " + Masked.digits(a.masked)).trim(), leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                Column(horizontalAlignment = Alignment.End) {
                    // A card in credit owes nothing: what it holds for the owner is shown, and said to be that.
                    val held = a.balanceMinor?.let(CardBalance::heldMinor)?.takeIf { it > 0 }
                    if (held != null) Amount(held, PbType.rowAmount, showPaise = false, tint = c.gain)
                    else if (a.balanceMinor != null) Amount(CardBalance.owedMinor(a.balanceMinor), PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint)
                    T(cardWidgetCaption(a), PbType.caption, c.inkMuted, maxLines = 1)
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
        WidgetHeader("Bills", ui?.takeIf { it.dueSoon.isNotEmpty() }?.dueSoonMinor, " in ${app.passbook.bills.BillsUi.HORIZON_DAYS} days")
        if (next.isEmpty()) {
            Row(Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s2, bottom = PbSpace.s4), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
              val today = MoneyTime.today()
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
                    if (lines.any { it.gainPct != null }) T("Return", PbType.caption, c.inkMuted, Modifier.width(76.dp).padding(start = PbSpace.s3))
                }
                lines.take(5).forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Logo(Brands.fund(l.name) ?: Brands.merchant(l.name), l.name, size = 28.dp)
                        T(l.name, PbType.body, modifier = Modifier.weight(1f).padding(start = PbSpace.s2, end = PbSpace.s3), maxLines = 1)
                        Amount(l.valueMinor, PbType.body, showPaise = false)
                        // The sign and the colour both say which way; no pill, so a long percentage is never cut.
                        if (l.gainPct != null) androidx.compose.foundation.layout.Box(Modifier.width(76.dp).padding(start = PbSpace.s3), contentAlignment = Alignment.CenterEnd) {
                            T(l.gainPct, PbType.body.copy(fontFeatureSettings = "tnum"), if (l.up) c.gain else c.loss, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

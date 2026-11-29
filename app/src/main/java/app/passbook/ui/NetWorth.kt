package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import java.time.LocalDate
import kotlin.math.abs

/**
 * What you have, less what you owe, from the figures the app actually holds.
 *  - Bank: the sum of account balances that are known. Accounts with no balance are left out and counted in [unknown].
 *  - Invested: holdings from the latest Groww statement at current NAVs, or failing that the purchases read from email.
 *  - Owed: what cards say is owed.
 * [history] is the bank total over time; investments have no history here, so the line is the bank side only.
 */
class NetWorth(val bankMinor: Long, val investedMinor: Long, val owedMinor: Long, val unknown: Int, val investedFrom: String, val history: List<TrendPoint>) {
    val totalMinor: Long get() = bankMinor + investedMinor - owedMinor
}

@Composable
fun rememberNetWorth(dao: PassbookDao, accounts: List<Account>, rows: List<TxnRow>): NetWorth {
    val host = LocalContext.current.applicationContext as PassbookApp
    val sdao = remember(host) { host.statements.dao() }
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val heldDoc by remember(sdao) { sdao.latestHoldingsDoc() }.collectAsStateWithLifecycle(null)
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(emptyList())
    val prices by remember(host) { host.db.priceDao().prices() }.collectAsStateWithLifecycle(emptyList())
    return remember(accounts, rows, held, heldDoc, buys, prices) {
        val banks = accounts.filter { it.kind == "bank" }
        val asOn = heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val (invested, from) = if (held.isNotEmpty()) held.sumOf { HoldingValue(it, asOn).valueMinor } to "Groww statement"
        else (app.passbook.prices.Valuation.portfolio(buys, prices, LocalDate.now()).valueMinor ?: 0L) to "purchases read from email"
        NetWorth(
            bankMinor = banks.mapNotNull { it.balanceMinor }.sum(), investedMinor = invested,
            owedMinor = accounts.filter { it.kind == "card" }.mapNotNull { it.balanceMinor }.sumOf { abs(it) },
            unknown = banks.count { it.balanceMinor == null }, investedFrom = from,
            history = combinedSeries(banks.filter { it.balanceMinor != null }.map { a -> balanceSeries(a, rows.filter { it.accountName == a.name && it.masked == a.masked }) }),
        )
    }
}

/** A figure with its label above, for a strip of supporting numbers. */
@Composable
internal fun Stat(value: Long?, label: String, modifier: Modifier = Modifier, tint: androidx.compose.ui.graphics.Color? = null) {
    Column(modifier) {
        T(label, PbType.caption, tint ?: LocalPb.current.inkMuted, maxLines = 1)
        PendingAmount(value, PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), Modifier.padding(top = 2.dp), showPaise = false)
    }
}

/**
 * The first thing on Home, set straight on the page rather than in a card: net worth, how the bank side closed each day lately,
 * and what the figure is made of. The whole block opens the net worth page.
 */
@Composable
fun NetWorthCard(n: NetWorth, onClick: () -> Unit) {
    val c = LocalPb.current
    val recent = androidx.compose.runtime.remember(n.history) { dailyClose(n.history).let { h -> h.lastOrNull()?.let { last -> h.filter { it.at >= last.at - 90L * 86_400_000L } }.orEmpty() } }
    val change = if (recent.size > 1) recent.last().value - recent.first().value else null
    Column(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open net worth", onClick = onClick).padding(horizontal = PbSpace.s1, vertical = PbSpace.s2),
    ) {
        T("Net worth", PbType.control, c.inkMuted)
        Amount(n.totalMinor, PbType.amountHero, Modifier.padding(top = 2.dp), showPaise = false)
        if (change != null) Row(Modifier.padding(top = PbSpace.s1), verticalAlignment = Alignment.CenterVertically) {
            val up = change >= 0
            T((if (up) "▲ " else "▼ ") + Money.plain(abs(change)), PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, fontFeatureSettings = "tnum"), if (up) c.gain else c.loss, maxLines = 1)
            T("  in bank since ${Dates.dayMonth(recent.first().at)}", PbType.caption, c.inkMuted, maxLines = 1)
        }
        if (recent.size > 1) Sparkline(recent, Modifier.fillMaxWidth().height(96.dp).padding(top = PbSpace.s3), color = c.gain, endDot = true)
        else Gap(PbSpace.s4)
        Row(Modifier.fillMaxWidth().padding(top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
            Stat(n.bankMinor, "In bank", Modifier.weight(1f))
            Stat(n.investedMinor, "Invested", Modifier.weight(1f))
            Stat(n.owedMinor, "Owed on cards", Modifier.weight(1f))
        }
    }
}

private enum class Range(val label: String, val days: Long?) { M1("1M", 30), M3("3M", 90), M6("6M", 180), All("All", null) }

/**
 * Net worth in full: the figure, how the bank side has moved, and every component that produces it, each leading to its own page.
 * The total is followed immediately by its parts so it can be checked.
 */
@Composable
fun NetWorthScreen(dao: PassbookDao, onBack: () -> Unit, openAccount: (Long) -> Unit, openCards: () -> Unit, openInvest: () -> Unit) {
    val c = LocalPb.current
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val rows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val n = rememberNetWorth(dao, accounts, rows)
    var range by rememberSaveable { mutableStateOf(Range.M3) }
    var held by remember { mutableStateOf<TrendPoint?>(null) }
    val shown = n.history.lastOrNull()?.let { last -> range.days?.let { d -> n.history.filter { it.at >= last.at - d * 86_400_000L } } ?: n.history }.orEmpty()

    Screen(c.toneHome, "Net worth", root = false, onBack = onBack) {
        item(key = "hero") {
            Column {
                T(held?.let { "Bank balance · ${Dates.dayMonth(it.at)}" } ?: "Net worth, from the latest balances known", PbType.caption, c.inkMuted)
                Amount(held?.value ?: n.totalMinor, PbType.amountHero, Modifier.padding(top = PbSpace.s1), showPaise = held == null)
            }
        }
        item(key = "chart") {
            TrendChart(shown, "Bank balance over time, ${shown.size} points", height = 240.dp, color = c.ink, onSelect = { held = it })
        }
        item(key = "range") {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
                Range.entries.forEach { r -> ChoiceChip(r.label, r == range, { range = r; held = null }) }
            }
        }
        // The change belongs to the line above it, which is the bank side only, so it is said here, plainly and without alarm colours.
        item(key = "change") {
            val first = shown.firstOrNull()?.value; val last = shown.lastOrNull()?.value
            if (first != null && last != null && first != 0L && shown.size > 1) {
                val pct = (last - first) * 1000 / abs(first) / 10.0
                T("Bank balance is ${if (pct >= 0) "up" else "down"} ${"%.1f".format(abs(pct))}% over this period (${Money.plain(first)} to ${Money.plain(last)}).", PbType.caption, c.inkMuted)
            }
        }
        item(key = "rule") {
            T("Net worth is the bank balances the app knows, plus investments from the ${n.investedFrom}, less what cards say is owed." +
                (if (n.unknown > 0) " ${n.unknown} account${if (n.unknown == 1) " has" else "s have"} no known balance and ${if (n.unknown == 1) "is" else "are"} left out." else "") +
                " The line shows the bank side only; investments have no history here.", PbType.body, c.inkMuted, Modifier.padding(vertical = PbSpace.s2))
        }
        items(accounts.filter { it.kind == "bank" }.size, key = { "b-$it" }) { i ->
            val a = accounts.filter { it.kind == "bank" }[i]
            Card(padded = false, onClick = { openAccount(a.id) }) {
                ValueRow(bankOf(a), accountLine(a), leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                    if (a.balanceMinor != null) Amount(a.balanceMinor, PbType.rowAmount, showPaise = false) else T("Not known", PbType.caption, c.inkMuted)
                    LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                })
            }
        }
        item(key = "inv") {
            Card(padded = false, onClick = openInvest) {
                ValueRow("Investments", "From the ${n.investedFrom}", trailing = { Amount(n.investedMinor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
            }
        }
        item(key = "cards") {
            Card(padded = false, onClick = openCards) {
                ValueRow("Card debt", if (n.owedMinor == 0L) "Nothing owed, or no card read yet" else "Counted against net worth", trailing = {
                    Amount(-n.owedMinor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                })
            }
        }
    }
}

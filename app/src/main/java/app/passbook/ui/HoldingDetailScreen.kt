package app.passbook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.FundBuy
import app.passbook.data.MoneyTime
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.prices.FundPrice
import app.passbook.prices.PriceDao
import app.passbook.statements.Holding
import app.passbook.statements.HoldingNames
import app.passbook.statements.StatementDoc
import kotlinx.coroutines.flow.map

/** A long list of purchases is cut here, newest first; the note under it says how many there are in all. */
private const val PURCHASES_SHOWN = 60

/**
 * One holding in full, opened from its row on the Investments tab: what it is worth with the price and date it was valued at,
 * the units, what went in and the gain where that is known, each purchase read from email with the bank payment that paid for it,
 * and where every figure comes from. [key] names the holding ([HoldingKey]).
 *
 * The page works nothing out itself. It reads what the Investments tab reads and lays out one [HoldingDetail], so its headline is
 * the row's own figure.
 */
@Composable
fun HoldingDetailScreen(dao: PassbookDao, prices: PriceDao, key: String, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    // null = not read yet, so the page holds its shape until every source has answered and never says "no purchases" too soon.
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(initialValue = null as List<FundBuy>?)
    val priceRows by remember(prices) { prices.prices() }.collectAsStateWithLifecycle(initialValue = null as List<FundPrice>?)
    val ledger by remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(initialValue = null as List<TxnRow>?)
    val sdao = (LocalContext.current.applicationContext as PassbookApp).let { app -> remember(app) { app.statements.dao() } }
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle(initialValue = null as List<Holding>?)
    // The newest holdings statement may truly be none; wrapped, so "none" and "not read yet" are told apart.
    val doc by remember(sdao) { sdao.latestHoldingsDoc().map { listOf(it) } }.collectAsStateWithLifecycle(initialValue = null as List<StatementDoc?>?)
    val entered by HeldValues.all.collectAsStateWithLifecycle()
    val names by HoldingNames.names.collectAsStateWithLifecycle()
    val today = remember { MoneyTime.today() }

    val b = buys; val p = priceRows; val l = ledger; val h = held; val s = doc
    val loaded = b != null && p != null && l != null && h != null && s != null
    val d = remember(key, b, p, l, h, s, entered, names, today) {
        if (b == null || p == null || l == null || h == null || s == null) null else HoldingDetail.of(key, b, p, h, s.firstOrNull(), l, today, entered, names)
    }
    val missing = rememberMissing(d != null)

    Screen(c.toneInvest, d?.title ?: if (missing) "Fund" else " ", root = false, onBack = onBack) {
        if (d == null) { if (loaded && missing) item(key = "gone") { GoneCard("fund") } else pageSkeleton(); return@Screen }
        item(key = "hero") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Logo(Brands.fund(d.name) ?: Brands.merchant(d.name), d.name, size = 44.dp)
                Gap(PbSpace.s3)
                T(d.name, PbType.heading.copy(textAlign = TextAlign.Center), c.ink, Modifier.padding(horizontal = PbSpace.s4), maxLines = 3)
                PageHero(d.valueLabel, below = {
                    // The price it was valued at and that price's date, in the caution colour when the price is not a current one, as on its row.
                    T(d.priceLine, PbType.caption.copy(textAlign = TextAlign.Center), if (d.priceCaution) c.stale else c.inkMuted, Modifier.padding(top = PbSpace.s2, start = PbSpace.s4, end = PbSpace.s4), maxLines = 3)
                    val g = d.gain
                    if (g != null) DeltaPill(g.text, g.rest, up = g.up, modifier = Modifier.padding(top = PbSpace.s3).semantics { contentDescription = g.spoken })
                    else d.gainNote?.let { T(it, PbType.caption.copy(textAlign = TextAlign.Center), c.inkFaint, Modifier.padding(top = PbSpace.s2, start = PbSpace.s4, end = PbSpace.s4)) }
                }) {
                    // Never a ₹0 or a guess where there is no dated price: the list draws a dash for such a fund, and so does its page.
                    if (d.valueMinor != null) Amount(d.valueMinor, PbType.amountDisplay, showPaise = false)
                    else T("—", PbType.amountDisplay, c.inkFaint, Modifier.semantics { contentDescription = "Not valued" })
                }
            }
        }
        d.notice?.let { n -> item(key = "notice") { Banner(n.strong, n.rest) } }
        item(key = "holding") {
            Card {
                Label("What you hold")
                DetailLine("Units", d.units)
                if (d.costMinor != null) DetailAmount("Put in", d.costMinor) else DetailLine("Put in", "Not known")
                T(d.costNote, PbType.caption, c.inkFaint)
                Gap(PbSpace.s3); Rule(); Gap(PbSpace.s1)
                // A rate sits at the trailing edge like the figures above; the words that stand in for one go beneath their label, in
                // full, since beside it they would squeeze the label to nothing at large text sizes.
                if (d.yearlyIsRate) DetailLine("Return a year (XIRR)", d.yearly)
                else { Gap(PbSpace.s2); T("Return a year (XIRR)", PbType.body, c.inkMuted); T(d.yearly, PbType.bodyStrong); Gap(PbSpace.s1) }
                T(d.yearlyNote, PbType.caption, c.inkFaint)
            }
        }
        if (d.pricePoints.isNotEmpty()) item(key = "prices") {
            var touched by remember(d.pricePoints) { mutableStateOf<TrendPoint?>(null) }
            Card {
                Label("Prices seen for this fund")
                Gap(PbSpace.s2)
                TrendChart(d.pricePoints, "Price of this fund over ${d.pricePoints.size} days it is known for", height = 130.dp, color = c.accent, solid = true, onSelect = { touched = it })
                Gap(PbSpace.s1)
                T(touched?.let { "NAV ₹${HoldingDetail.navText(it.value)} on ${Dates.dayMonth(it.at)}" } ?: d.priceCaption.orEmpty(), PbType.caption, c.inkFaint)
            }
        }
        section("Purchases")
        if (d.purchases.isEmpty()) item(key = "no-purchases") { Card { T(d.purchasesNote, PbType.body, c.inkMuted) } }
        else {
            item(key = "purchases") {
                Card(padded = false) {
                    d.purchases.take(PURCHASES_SHOWN).forEachIndexed { i, buy ->
                        if (i > 0) Rule()
                        val pay = buy.payment
                        // A purchase the ledger has paired with a bank payment opens that payment; one it has not says so and opens nothing.
                        ValueRow(buy.day, buy.units, onClick = pay?.let { { openTxn(it.txnId) } }, below = {
                            buy.standingLine?.let { T(it, PbType.caption, c.inkMuted, maxLines = 2) }
                            T(pay?.line ?: "No bank payment matched to it", PbType.caption, if (pay != null) c.accent else c.inkFaint, maxLines = 3)
                        }, trailing = {
                            Amount(buy.amountMinor, PbType.rowAmount, showPaise = false)
                            if (pay != null) LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                        })
                    }
                }
            }
            item(key = "purchases-note") {
                T((if (d.purchases.size > PURCHASES_SHOWN) "Showing the latest $PURCHASES_SHOWN. " else "") + d.purchasesNote, PbType.caption, c.inkMuted, Modifier.padding(horizontal = PbSpace.s1))
            }
        }
        section("Where these figures come from")
        item(key = "sources") {
            Card {
                d.facts.forEach { f -> DetailLine(f.label, f.value, valueColor = if (f.caution) c.stale else null) }
                d.notes.forEach { note -> Gap(PbSpace.s2); T(note, PbType.caption, c.inkMuted) }
            }
        }
    }
}

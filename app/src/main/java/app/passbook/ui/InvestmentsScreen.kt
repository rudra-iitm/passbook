package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.FundBuy
import app.passbook.data.PassbookDao
import app.passbook.prices.FundPrice
import app.passbook.prices.PriceDao
import app.passbook.prices.Prices
import app.passbook.prices.RefreshState
import app.passbook.prices.Valuation
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---- Investments ----
// Scope, stated on the screen too: only fund units bought in emails that were read. Prices are AMFI NAVs in rupees.

/**
 * The figures the Investments page and Home's investments tile draw from fund purchases read by email: each fund row's value as the
 * row shows it (null where it shows none), and the headline above the rows. One rule decides both ([Valuation.Holding.counted]), the
 * rule net worth's Investments figure is made by ([InvestedValue.of]): a fund at an older price is in the rows, the headline and net worth, at
 * that price, with its date said ([olderNote]).
 */
internal object PortfolioFigures {
    fun rows(p: Valuation.Portfolio): List<Long?> = p.holdings.map { h -> h.valueMinor?.takeIf { h.counted } }
    /** The sum of the fund rows as they are shown, so the figure and its rows add up to the rupee; null when no fund can be valued. */
    fun headlineMinor(p: Valuation.Portfolio): Long? = p.valueMinor?.let { Rounded.total(rows(p).filterNotNull()) }
    /** Said with the figure whenever it includes a price older than today's: how many funds, and the oldest price's date. */
    fun olderNote(p: Valuation.Portfolio, today: LocalDate): String? {
        val n = p.older.size; val asOf = p.olderAsOf ?: return null
        return if (n == 1) "1 fund at its price as of ${day(asOf, today)}" else "$n funds at older prices, the oldest as of ${day(asOf, today)}"
    }
}

/**
 * @param onRefreshPrices start a forced price check (the caller launches `Prices.refresh(priceDao, force = true)`).
 *   Progress and the result are read here from [Prices.state] and from the stored prices.
 */
@Composable
fun InvestmentsScreen(dao: PassbookDao, prices: PriceDao, onRefreshPrices: () -> Unit, openHolding: (String) -> Unit = {}) {
    val c = LocalPb.current
    // null = not loaded yet, so the first frame holds the final layout instead of flashing "nothing here".
    val buys by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle(initialValue = null as List<FundBuy>?)
    val priceRows by remember(prices) { prices.prices() }.collectAsStateWithLifecycle(initialValue = null as List<FundPrice>?)
    val refresh by Prices.state.collectAsStateWithLifecycle()
    val sdao = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.passbook.PassbookApp).let { app -> remember(app) { app.statements.dao() } }
    val held by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle(emptyList())
    val heldDoc by remember(sdao) { sdao.latestHoldingsDoc() }.collectAsStateWithLifecycle(null)
    val allDocs by remember(sdao) { sdao.docs() }.collectAsStateWithLifecycle(emptyList())
    val heldAsOn = remember(heldDoc) { heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } }
    val cameBack by remember(dao) { dao.investmentCredits() }.collectAsStateWithLifecycle(emptyList())
    // One point per holdings statement that was read: the day it is for and the total it printed.
    val heldHistory = remember(allDocs) {
        allDocs.filter { it.accountKind == app.passbook.statements.Statements.HOLDINGS && it.status == app.passbook.statements.StatementDoc.READ && it.rows > 0 }.mapNotNull { d ->
            val day = d.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            TrendPoint(day.atTime(18, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli(), d.closingMinor ?: return@mapNotNull null)
        }
    }

    // The tap shows at once; it is cleared when the refresh reports back (or after a minute, whatever happens).
    var requested by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) { if (refresh is RefreshState.Finished) requested = false }
    LaunchedEffect(requested) { if (requested) { delay(60_000); requested = false } }
    val busy = requested || refresh is RefreshState.Working

    val today = remember { MoneyTime.today() }
    val loaded = buys != null && priceRows != null
    val enteredValues by HeldValues.all.collectAsStateWithLifecycle()
    val portfolio = remember(buys, priceRows, today) { Valuation.portfolio(buys.orEmpty(), priceRows.orEmpty(), today) }

    Screen(
        c.toneInvest, "Investments", root = true,
        trailing = { if (!loaded || portfolio.holdings.isNotEmpty()) RefreshControl(busy, enabled = loaded) { requested = true; onRefreshPrices() } },
    ) {
        holdingsSection(held, heldDoc, heldHistory, BoughtSince.of(buys.orEmpty(), heldAsOn, priceRows.orEmpty(), today, held), entered = enteredValues, openHolding = openHolding,
            back = app.passbook.statements.HoldingsTopUp.backSince(cameBack, heldAsOn, MoneyTime.zone))
        if (loaded && portfolio.holdings.isEmpty() && held.isNotEmpty()) return@Screen
        if (loaded && portfolio.holdings.isEmpty()) {
            item(key = "empty") {
                EmptyState(Glyph.Chart, "No fund purchases read yet", "Purchase confirmations from Groww appear here after a sync. Holdings bought before the emails that were read need a statement.", PbData.hues(c)[2])
            }
            return@Screen
        }
        item(key = "figure") { Headline(portfolio, buys.orEmpty(), loaded, busy, today) }
        if (!loaded) return@Screen
        section("Funds")
        item(key = "funds") { Card(padded = false) { portfolio.holdings.forEachIndexed { i, h -> if (i > 0) Rule(); FundRow(h, today) { openHolding(HoldingKey.fund(h.scheme)) } } } }
        item(key = "depth") {
            val all = buys.orEmpty()
            val zone = MoneyTime.zone
            // The whole portfolio's yearly return, worked out and worded by the function one fund's page uses for its own
            // ([HoldingDetail.yearlyReturn]). It waits for every fund to have a price, and for the first purchase to be a year old.
            val (yearly, yearlyNote) = remember(all, portfolio, today) { HoldingDetail.yearlyReturn(all, portfolio.valueMinor?.takeIf { portfolio.excluded == 0 }, today, zone, wholePortfolio = true) }
            val kinds = portfolio.holdings.filter { it.valueMinor != null }.groupBy { app.passbook.data.FundKinds.of(it.scheme) }.mapValues { it.value.sumOf { h -> h.valueMinor!! } }.entries.sortedByDescending { it.value }
            val total = kinds.sumOf { it.value }
            val sips = app.passbook.data.FundKinds.sips(all)
            Card {
                Label("A closer look")
                Gap(PbSpace.s2)
                Row(Modifier.readAsOne()) { T("Return a year (XIRR)", PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3)); T(yearly, PbType.bodyStrong) }
                T(yearlyNote, PbType.caption, c.inkFaint)
                if (total > 0) {
                    Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3)
                    kinds.forEach { (kind, value) -> Row(Modifier.readAsOne()) { T(kind, PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3)); T("${percentHalfUp(value, total)}%  ·  ", PbType.figure, c.inkMuted); Amount(value, PbType.figure, showPaise = false) } }
                    T("Sorted by each scheme's name; a fund that mixes kinds is counted under one.", PbType.caption, c.inkFaint)
                }
                if (sips.isNotEmpty()) {
                    Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3)
                    T("Monthly instalments", PbType.body, c.inkMuted)
                    // The name gives way to the amount, and never runs into it.
                    sips.forEach { (scheme, amount) -> Row(Modifier.readAsOne()) { T(scheme, PbType.caption, modifier = Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 1); Amount(amount, PbType.caption, showPaise = false, tint = c.inkMuted, suffix = " a month") } }
                    T("${Money.plain(sips.values.sum())} a month in all, going by purchases made about a month apart for the same amount.", PbType.caption, c.inkFaint)
                }
            }
        }
    }
}

@Composable
private fun RefreshControl(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalPb.current
    // A circle like every other header action (it was a lone text button). While a check runs the circle holds a small spinner
    // and cannot be pressed again; it is said as "Checking prices" so the state is heard as well as seen.
    if (busy) Box(Modifier.size(PbSpace.s8).semantics { contentDescription = "Checking prices" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) { Loader(20.dp, c.ink) }
    } else androidx.compose.runtime.CompositionLocalProvider(LocalHeaderChrome provides true) {
        IconAction(Glyph.Refresh, "Refresh prices", onClick, enabled = enabled)
    }
}

@Composable
private fun Headline(p: Valuation.Portfolio, buys: List<FundBuy>, loaded: Boolean, busy: Boolean, today: LocalDate) {
    val c = LocalPb.current
    val funds = p.holdings.size
    PageHero("Portfolio value", trailing = {
        InfoButton("Portfolio value", listOfNotNull(
            "What the units bought in the Groww emails read so far are worth at the latest prices.",
            "Only units bought in the Groww emails read so far. Units bought earlier or elsewhere are not here, and units sold are not subtracted.",
            "Prices are AMFI daily NAVs in rupees" + (p.navTo?.let { ", dated ${dayRange(p.navFrom ?: it, it, today)}" } ?: "") + (p.lastAttemptAt?.let { ". Last checked ${Dates.shortDateTime(it)}" } ?: "") + ".",
            if (p.older.isNotEmpty()) "${p.older.size} of $funds fund${plural(funds)} ${if (p.older.size == 1) "is" else "are"} valued at the last price AMFI gave, older than ${Valuation.STALE_AFTER_DAYS} days: counted all the same, here and in net worth, and dated on ${if (p.older.size == 1) "its row" else "their rows"}." else null,
            if (p.excluded > 0) "${p.excluded} of $funds fund${plural(funds)} ${if (p.excluded == 1) "has" else "have"} no price and ${if (p.excluded == 1) "is" else "are"} left out of the value; ${Money.plain(p.investedExcludedMinor, paise = true)} was invested there." else null,
        ))
    }, below = {
        val g = p.gainMinor
        if (g != null) {
            // Written and said as one fund's page writes and says its own gain ([HoldingDetail.gainOf]).
            val gain = remember(g, p.gainPct) { HoldingDetail.gainOf(g, p.gainPct) }
            DeltaPill(gain.text, gain.rest, up = gain.up, modifier = Modifier.padding(top = PbSpace.s3).semantics { contentDescription = gain.sentence })
        } else T(if (!loaded) " " else "No current price yet", PbType.bodyStrong, c.inkMuted, Modifier.padding(top = PbSpace.s3), maxLines = 1)
        // A figure that includes an older price says so, with the date, so a value that has not moved is never read as today's.
        PortfolioFigures.olderNote(p, today)?.let { T("Includes $it", PbType.caption, c.stale, Modifier.padding(top = PbSpace.s2), maxLines = 2) }
    }) {
        val shown = PortfolioFigures.headlineMinor(p)
        if (shown != null) Amount(shown, PbType.amountHero, showPaise = false)
        else T("—", PbType.amountHero, c.inkFaint, Modifier.semantics { contentDescription = "No value yet" })
    }
    Card {
        Row(Modifier.readAsOne(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                // What was put in, named so it is never taken for what the funds are worth now (the figure above, and Home's "Investments").
                Label("Amount invested")
                if (loaded) Amount(p.investedCountedMinor + p.investedExcludedMinor, PbType.amountLg, Modifier.padding(top = 2.dp), showPaise = false)
            }
            if (loaded) T("${buys.size} purchase${plural(buys.size)}" + if (p.excluded > 0) " · ${p.excluded} not priced" else "", PbType.caption, if (p.excluded > 0) c.stale else c.inkMuted, maxLines = 1)
        }
        // What has gone in, purchase by purchase, added up: every point is a confirmed purchase.
        // Drawn as a staircase: the amount invested stays where it is until the next purchase, so nothing between purchases is implied.
        val steps = remember(buys) { var run = 0L; buys.sortedBy { it.at }.flatMap { val before = run; run += it.amountMinor; listOf(TrendPoint(it.at - 1, before), TrendPoint(it.at, run)) } }
        if (steps.size > 1) {
            Gap(PbSpace.s3)
            TrendChart(steps, remember(steps) { Spoken.trend("Amount invested over ${buys.size} purchase${plural(buys.size)}", steps) }, height = 130.dp, color = c.accent, solid = true)
        }
        // Shown only when there is something to say: a check in progress, or one that failed.
        if (busy || p.lastError != null) { Gap(PbSpace.s2); StatusLine(p, loaded, busy) }
    }
}

/** One line, always present, so the card does not move when a check starts or ends. */
@Composable
private fun StatusLine(p: Valuation.Portfolio, loaded: Boolean, busy: Boolean) {
    val c = LocalPb.current
    val failed = p.lastError != null
    val (text, color) = when {
        busy -> "Checking AMFI for the latest NAVs…" to c.ink
        !loaded -> " " to c.inkMuted
        failed -> "Last check failed${p.lastAttemptAt?.let { " (${Dates.shortDateTime(it)})" } ?: ""}: ${p.lastError}. ${if (p.valueMinor != null) "Showing the last prices read." else "Tap Refresh to try again."}" to c.stale
        p.lastAttemptAt != null -> "Prices last checked ${Dates.shortDateTime(p.lastAttemptAt)} · ${p.counted} of ${p.holdings.size} priced" to c.inkMuted
        else -> "Prices not checked yet. Tap Refresh." to c.inkMuted
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
        val dot = when { busy -> c.accent; failed -> c.stale; else -> c.inkFaint }
        // The dot pulses while prices are being fetched; with animations removed it holds full, and the words say "Checking".
        if (busy && !reducedMotion()) {
            val pulse by rememberInfiniteTransition(label = "checking").animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
            Box(Modifier.size(8.dp).alpha(pulse).clip(CircleShape).background(dot))
        } else Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        // Changes on its own (checking, then failed or done), so it is spoken when it does.
        T(text, PbType.caption, color, Modifier.weight(1f).announced())
    }
}


/** One fund on one row: what it is, how much of it at what price, and what it is worth with the gain beneath. */
@Composable
private fun FundRow(h: Valuation.Holding, today: LocalDate, onClick: (() -> Unit)? = null) {
    val c = LocalPb.current
    // The units and the price in the words the fund's own page uses ([HoldingDetail]), from the same two functions, so the row and
    // the page cannot come to say different things. An older price is counted like any other ([PortfolioFigures]); its date is
    // said, in the caution colour, so it is not read as today's.
    val sub = HoldingDetail.unitsLine(h) + " · " + HoldingDetail.priceLine(h, today)
    ValueRow(h.scheme, sub, onClick = onClick, subtitleColor = if (h.state == Valuation.State.PRICED) null else c.stale, leading = { Logo(Brands.fund(h.scheme), h.scheme) }, trailing = {
        Column(horizontalAlignment = Alignment.End) {
            if (h.counted && h.valueMinor != null) {
                Amount(h.valueMinor, PbType.rowAmount, showPaise = false)
                val pct = h.gainPct
                if (pct != null && h.gainMinor != null) T((if (h.gainMinor > 0) "+" else if (h.gainMinor < 0) "−" else "") + pct.abs().toPlainString() + "%", PbType.caption, if (h.gainMinor > 0) c.gain else if (h.gainMinor < 0) c.loss else c.inkMuted,
                    Modifier.says((if (h.gainMinor > 0) "up " else if (h.gainMinor < 0) "down " else "") + pct.abs().toPlainString() + " percent"), maxLines = 1)
            } else {
                T("—", PbType.rowAmount, c.inkFaint)
                Amount(h.investedMinor, PbType.caption, showPaise = false, tint = c.inkMuted, suffix = " put in")
            }
        }
        if (onClick != null) LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
    })
}

private fun plural(n: Int) = if (n == 1) "" else "s"

private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val dayYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
internal fun day(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) dayFmt else dayYearFmt)
private fun dayRange(from: LocalDate, to: LocalDate, today: LocalDate): String = if (from == to) day(to, today) else "${day(from, today)} to ${day(to, today)}"


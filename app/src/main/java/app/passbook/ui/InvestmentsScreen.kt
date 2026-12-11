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
 * rule net worth's Invested is made by ([InvestedValue.of]): a fund at an older price is in the rows, the headline and net worth, at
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
        holdingsSection(held, heldDoc, heldHistory, BoughtSince.of(buys.orEmpty(), heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, priceRows.orEmpty(), today, held), enteredValues, openHolding)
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
            val rate = portfolio.valueMinor?.takeIf { portfolio.excluded == 0 }?.let { v -> app.passbook.data.Xirr.rate(all.map { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() to it.amountMinor }, v, today) }
            val kinds = portfolio.holdings.filter { it.valueMinor != null }.groupBy { app.passbook.data.FundKinds.of(it.scheme) }.mapValues { it.value.sumOf { h -> h.valueMinor!! } }.entries.sortedByDescending { it.value }
            val total = kinds.sumOf { it.value }
            val sips = app.passbook.data.FundKinds.sips(all)
            Card {
                Label("A closer look")
                Gap(PbSpace.s2)
                // A yearly rate worked from a few months of holding blows a small change up into a large figure, so it waits for a year.
                val firstBuy = all.minOfOrNull { it.at }?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                val tooEarly = firstBuy == null || java.time.temporal.ChronoUnit.DAYS.between(firstBuy, today) < 365
                Row(Modifier.readAsOne()) { T("Return a year (XIRR)", PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3)); T(if (tooEarly) "Too early for a yearly return" else rate?.let { java.math.BigDecimal(it * 100).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString() + "%" } ?: "Not enough yet", PbType.bodyStrong) }
                T(when {
                    tooEarly -> "Shown once the first purchase is a year old" + (firstBuy?.let { ", on ${it.plusYears(1).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))}" } ?: "") + ". Before then a yearly rate turns a few months' change into a figure that misleads."
                    rate == null -> "Worked out once every fund has a price."
                    else -> "The yearly rate at which your purchases, on their own dates, would have grown to today's value."
                }, PbType.caption, c.inkFaint)
                if (total > 0) {
                    Gap(PbSpace.s3); Rule(); Gap(PbSpace.s3)
                    kinds.forEach { (kind, value) -> Row(Modifier.readAsOne()) { T(kind, PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3)); T("${value * 100 / total}%  ·  ", PbType.figure, c.inkMuted); Amount(value, PbType.figure, showPaise = false) } }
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
    val active = enabled && !busy
    // Material 3 text button; while a check runs it shows a small circular indicator in place and cannot be pressed again.
    Row(Modifier.widthIn(min = 96.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
        if (busy) { Loader(22.dp, c.inkMuted); GapW(PbSpace.s2) }
        QuietButton(if (busy) "Checking" else "Refresh", onClick, enabled = active, modifier = Modifier.semantics { contentDescription = if (busy) "Checking prices" else "Refresh prices" })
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
            val pct = p.gainPct?.let { " (${it.abs().toPlainString()}%)" } ?: ""
            DeltaPill(if (g > 0) "▲ +${Money.plain(g)}$pct" else if (g < 0) "▼ −${Money.plain(-g)}$pct" else "No gain or loss", if (g != 0L) "on what went in" else null, up = if (g > 0) true else if (g < 0) false else null,
                modifier = Modifier.padding(top = PbSpace.s3).semantics {
                    contentDescription = if (g == 0L) "No gain or loss" else (if (g > 0) "Gain of " else "Loss of ") + Spoken.amount(kotlin.math.abs(g)) + (p.gainPct?.let { ", ${it.abs().toPlainString()} percent" } ?: "") + ", on what went in"
                })
        } else T(if (!loaded) " " else "No current price yet", PbType.bodyStrong, c.inkMuted, Modifier.padding(top = PbSpace.s3), maxLines = 1)
        // A figure that includes an older price says so, with the date, so a value that has not moved is never read as today's.
        PortfolioFigures.olderNote(p, today)?.let { T("Includes $it", PbType.caption, c.stale, Modifier.padding(top = PbSpace.s2), maxLines = 2) }
    }) {
        val shown = PortfolioFigures.headlineMinor(p)
        if (shown != null) Amount(shown, PbType.amountDisplay, showPaise = false)
        else T("—", PbType.amountDisplay, c.inkFaint, Modifier.semantics { contentDescription = "No value yet" })
    }
    Card {
        Row(Modifier.readAsOne(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("Invested")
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
        if (busy) {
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
    val units = h.units?.stripTrailingZeros()?.toPlainString()?.let { "$it units" } ?: "Units not read"
    val sub = when (h.state) {
        Valuation.State.PRICED -> "$units · NAV ₹${h.nav?.toPlainString()} · ${h.navDate?.let { day(it, today) }}"
        // Counted at this price like any other ([PortfolioFigures]); its date is said, in the caution colour, so it is not read as today's.
        Valuation.State.STALE -> "$units · NAV ₹${h.nav?.toPlainString()} as of ${h.navDate?.let { day(it, today) }}, ${h.navAgeDays} days old"
        Valuation.State.NO_PRICE -> "$units · ${h.reason ?: "no price yet"}"
    }
    ValueRow(h.scheme, sub, onClick = onClick, subtitleColor = if (h.state == Valuation.State.PRICED) null else c.stale, leading = { Logo(Brands.fund(h.scheme), h.scheme) }, trailing = {
        Column(horizontalAlignment = Alignment.End) {
            if (h.counted && h.valueMinor != null) {
                Amount(h.valueMinor, PbType.rowAmount, showPaise = false)
                val pct = h.gainPct
                if (pct != null && h.gainMinor != null) T((if (h.gainMinor > 0) "+" else if (h.gainMinor < 0) "−" else "") + pct.abs().toPlainString() + "%", PbType.caption, if (h.gainMinor > 0) c.gain else if (h.gainMinor < 0) c.loss else c.inkMuted,
                    Modifier.says((if (h.gainMinor > 0) "up " else if (h.gainMinor < 0) "down " else "") + pct.abs().toPlainString() + " percent"), maxLines = 1)
            } else {
                T("—", PbType.rowAmount, c.inkFaint)
                Amount(h.investedMinor, PbType.caption, showPaise = false, tint = c.inkMuted, suffix = " in")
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


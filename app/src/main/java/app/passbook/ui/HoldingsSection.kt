package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import app.passbook.statements.Holding
import app.passbook.statements.StatementDoc
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun day(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/**
 * What the owner says a holding is worth today, for holdings no price can be fetched for (a share with no public quote, say).
 * Kept by ISIN with the day it was entered. It is used until a statement dated after that day arrives, which then takes over.
 */
object HeldValues {
    private const val PREFS = "passbook-held"
    class Entered(val valueMinor: Long, val day: LocalDate)
    val all = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Entered>>(emptyMap())

    fun load(context: android.content.Context) {
        all.value = app.passbook.data.OwnerPrefs.of(context, PREFS).all.mapNotNull { (k, v) ->
            val p = (v as? String)?.split("\t") ?: return@mapNotNull null
            runCatching { k to Entered(p[0].toLong(), LocalDate.ofEpochDay(p[1].toLong())) }.getOrNull()
        }.toMap()
    }
    /** A null [minor] goes back to the statement's own value. */
    fun set(context: android.content.Context, isin: String, minor: Long?, today: LocalDate = MoneyTime.today()) {
        val e = app.passbook.data.OwnerPrefs.of(context, PREFS).edit()
        if (minor == null) e.remove(isin) else e.putString(isin, "$minor\t${today.toEpochDay()}")
        e.commit(); load(context)
    }
}

/**
 * What one statement line is worth now. In order: the latest fetched price (AMFI's NAV for a fund, BSE's closing price for a
 * share), when one is stored and it is newer than the statement; the value the owner entered, when it was entered on or after the statement's date; else the statement's own rate.
 */
internal class HoldingValue(val h: Holding, asOn: LocalDate?, entered: HeldValues.Entered? = HeldValues.all.value[h.isin]) {
    private val navDay = day(h.navDate)
    val live: Boolean = h.navText != null && navDay != null && (asOn == null || navDay >= asOn)
    /** The owner's figure is in use. Never for a holding with a live price: that one keeps itself current. */
    val yours: Boolean = !live && entered != null && (asOn == null || !entered.day.isBefore(asOn))
    val valueMinor: Long = if (live) BigDecimal(h.quantity).multiply(BigDecimal(h.navText)).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong() else if (yours) entered!!.valueMinor else h.valueMinor
    /** The live price is BSE's closing price of a share, not a fund's NAV. */
    val close: Boolean = live && h.navSource == app.passbook.prices.Quote.BSE
    val priceLine: String = if (close) "BSE close ₹${h.navText} · ${navDay!!.format(dayMonth)}" else if (live) "NAV ₹${h.navText} · ${navDay!!.format(dayMonth)}" else if (yours) "Value you entered · ${entered!!.day.format(dayMonth)}" else "₹${h.rate} on statement · tap to update"
}

/**
 * Fund purchases the statement cannot contain ([app.passbook.statements.HoldingsTopUp.pick]): made after its date, or in a scheme
 * it does not hold. A holdings statement is a picture of one day; units bought since are real money invested that it cannot
 * show, so they are added on top until the next statement takes them in. Each order is counted once.
 * Each is valued at the fund's latest NAV when one is known, and at what was paid otherwise.
 */
class BoughtSince(val buys: List<app.passbook.data.FundBuy>, val valueMinor: Long) {
    val paidMinor: Long get() = buys.sumOf { it.amountMinor }
    companion object {
        fun of(buys: List<app.passbook.data.FundBuy>, asOn: LocalDate?, prices: List<app.passbook.prices.FundPrice>, today: LocalDate, held: List<Holding>, zone: java.time.ZoneId = MoneyTime.zone): BoughtSince {
            val after = app.passbook.statements.HoldingsTopUp.pick(buys, asOn, held.map { it.name }, zone)
            if (after.isEmpty()) return BoughtSince(emptyList(), 0)
            val p = app.passbook.prices.Valuation.portfolio(after, prices, today)
            return BoughtSince(after, (p.valueMinor ?: 0L) + p.investedExcludedMinor)
        }
    }
}

internal object HoldingsWords {
    /** What the holdings are read from, as it is named on the page: "Groww statement", or a consolidated statement by its own name ("NSDL CAS"). */
    fun source(doc: StatementDoc?): String = (doc?.institution?.takeIf { it.isNotBlank() } ?: "Groww").let { if (app.passbook.statements.Cas.isCas(it)) it else "$it statement" }

    /**
     * Said when money filed under Investment reached a bank account after the statement's day. The statement's lines cannot know
     * of a sale made since, so whatever was sold is still in the holdings figure while the money it brought is in a bank balance:
     * counted twice in net worth until a newer statement is read. Nothing read says which line it was, or whether it was a sale at
     * all (a dividend is filed the same way), so the page says what it knows and what that may mean.
     */
    fun back(b: app.passbook.statements.HoldingsTopUp.Back): String =
        (if (b.count == 1) "1 payment from investments reached your bank after the statement's date, on ${b.first.format(dayMonth)}."
        else "${b.count} payments from investments reached your bank after the statement's date, the first on ${b.first.format(dayMonth)}.") +
            " If that was something listed here being sold, the holdings figure still counts it, and the money is in your bank balance too, until a newer statement is read."
}

/** Holdings as the newest Groww statement states them. Nothing is shown until one has been read. */
fun LazyListScope.holdingsSection(holdings: List<Holding>, doc: StatementDoc?, history: List<TrendPoint> = emptyList(), since: BoughtSince? = null,
    /** Money that came back from investments after the statement's day ([app.passbook.statements.HoldingsTopUp.backSince]); null when none did. */
    back: app.passbook.statements.HoldingsTopUp.Back? = null,
    /** The owner's own values, passed in so the list redraws when one changes. */
    entered: Map<String, HeldValues.Entered> = HeldValues.all.value,
    /** Opens a holding's own page ([HoldingKey]). Only a holding with a live price opens it: a tap on any other still asks for today's value. */
    openHolding: (String) -> Unit = {}) {
    if (holdings.isEmpty() || doc == null) return
    val asOn = day(doc.periodTo)
    val values = holdings.map { HoldingValue(it, asOn, entered[it.isin]) }.sortedByDescending { it.valueMinor }
    val live = values.count { it.live }
    item(key = "held-figure") {
        val c = LocalPb.current
        Card {
            // The holdings listed below and what was bought since, each as shown, so the figure and its rows add up to the rupee.
            val total = Rounded.total(values.map { it.valueMinor } + (since?.valueMinor ?: 0L))
            // The line is each statement's own total, then today's value: real points only, a few months apart.
            // Remembered: built afresh on each recomposition, the list restarted the chart's touch handling and left the headline on a stale figure.
            val points = androidx.compose.runtime.remember(history, total) { val now = System.currentTimeMillis(); (history.filter { it.at < now - 86_400_000L } + TrendPoint(now, total)).sortedBy { it.at } }
            var held by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<TrendPoint?>(null) }
            // The label, the figure and the day it stands for are one statement, read in one stop; the "i" beside them stays a button.
            androidx.compose.foundation.layout.Column(Modifier.readAsOne()) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Label("Holdings · ${HoldingsWords.source(doc)}", Modifier.weight(1f))
                    InfoButton("Holdings", listOfNotNull(
                        "What you held on ${asOn?.format(dayMonthYear) ?: "the statement date"}, as the ${HoldingsWords.source(doc)} states it, plus fund purchases read from email since that day. Anything sold since, and shares bought since, are not known until the next statement.",
                        "The statement valued them at ${Money.plain(doc.closingMinor ?: holdings.sumOf { it.valueMinor }, true)}" + when (doc.balanced) { true -> "; its lines add up to its printed total."; false -> "; its lines do not add up to its printed total."; else -> "." },
                        if (values.none { it.close }) (if (live == values.size) "All ${values.size} are valued here at the latest AMFI NAV." else "$live of ${values.size} are valued here at the latest AMFI NAV; the rest at the statement's own rate.")
                        else (if (live == values.size) "All ${values.size} are" else "$live of ${values.size} are") + " valued here at the latest price: AMFI's NAV for a fund, BSE's last closing price for a share." + (if (live == values.size) "" else " The rest are at the statement's own rate."),
                        "Prices are fetched once a day, late in the evening, from AMFI's and BSE's free public files. They are end-of-day prices, never live ones.",
                    ))
                }
                Amount(held?.value ?: total, PbType.amountHero, Modifier.padding(bottom = PbSpace.s1), showPaise = false)
                T(held?.let { "Statement value on ${Dates.dayMonth(it.at)}" } ?: ("As on ${asOn?.format(dayMonth) ?: "the statement date"}" + (if (since != null && since.buys.isNotEmpty()) " plus ${since.buys.size} purchase${if (since.buys.size == 1) "" else "s"} since" else " · $live of ${values.size} at the latest ${if (values.any { it.close }) "price" else "NAV"}")), PbType.caption, c.inkMuted, maxLines = 1)
                // When the daily price job last ran and which day its prices are for. Nothing is said before its first run.
                val priced by app.passbook.prices.DailyPrices.status.collectAsStateWithLifecycle()
                if (priced.checkedAt != null) T(app.passbook.prices.DailyPrices.line(priced), PbType.caption, if (priced.error != null) c.stale else c.inkFaint)
            }
            if (points.size > 1) {
                Gap(PbSpace.s3)
                TrendChart(points, androidx.compose.runtime.remember(points) { Spoken.trend("Value of holdings", points) }, height = 150.dp, color = c.gain, solid = true, onSelect = { held = it })
                T("${points.size - 1} statement${if (points.size == 2) "" else "s"} and today", PbType.caption, c.inkFaint)
            }
        }
    }
    if (since != null && since.buys.isNotEmpty()) item(key = "held-since") {
        val c = LocalPb.current
        Card {
            Row(Modifier.readAsOne(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Label("Bought since the statement", Modifier.weight(1f)); Amount(since.valueMinor, PbType.figure, showPaise = false) }
            Gap(PbSpace.s2)
            since.buys.sortedByDescending { it.at }.forEach { b -> Row(Modifier.fillMaxWidth().readAsOne().padding(vertical = 3.dp)) { T(b.scheme, PbType.body, modifier = Modifier.weight(1f).padding(end = PbSpace.s2), maxLines = 1); T(Dates.dayMonth(b.at) + " · ", PbType.body, c.inkMuted, maxLines = 1); Amount(b.amountMinor, PbType.body, showPaise = false, tint = c.inkMuted) } }
            Gap(PbSpace.s1)
            T("Fund purchases confirmed by email and not in the statement of ${asOn?.format(dayMonth) ?: "its date"}: ${Money.plain(since.paidMinor)} paid, valued at the latest NAV where one is known. The next statement replaces this.", PbType.caption, c.inkFaint)
        }
    }
    if (back != null) item(key = "held-back") {
        val c = LocalPb.current
        Card {
            Row(Modifier.readAsOne(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Label("Came back since the statement", Modifier.weight(1f)); Amount(back.totalMinor, PbType.figure, showPaise = false) }
            Gap(PbSpace.s2)
            T(HoldingsWords.back(back), PbType.caption, c.inkMuted)
        }
    }
    item(key = "held-mix") {
        val c = LocalPb.current
        val names by app.passbook.statements.HoldingNames.names.collectAsStateWithLifecycle()
        val total = values.sumOf { it.valueMinor }.coerceAtLeast(1)
        // Largest four by name, the rest together, so the bar and its key stay readable.
        val top = values.take(4).map { app.passbook.statements.HoldingNames.of(it.h, names) to it.valueMinor }
        val parts = top + if (values.size > 4) listOf("${values.size - 4} others" to values.drop(4).sumOf { it.valueMinor }) else emptyList()
        val tones = listOf(c.accent, c.gain, c.stale, c.loss, c.inkMuted)
        Card {
            Label("Where it is")
            Gap(PbSpace.s3)
            Row(Modifier.fillMaxWidth().height(14.dp).clip(androidx.compose.foundation.shape.CircleShape), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)) {
                parts.forEachIndexed { i, (_, v) -> androidx.compose.foundation.layout.Box(Modifier.weight((v.toFloat() / total).coerceAtLeast(0.01f)).height(14.dp).background(tones[i % tones.size])) }
            }
            Gap(PbSpace.s3)
            parts.forEachIndexed { i, (name, v) ->
                // The bar above is these lines drawn: each is read as a name and its share, in one stop.
                Row(Modifier.fillMaxWidth().readAsOne().padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tones[i % tones.size]))
                    T(name, PbType.body, modifier = Modifier.weight(1f).padding(horizontal = PbSpace.s2), maxLines = 1)
                    T("${percentTenthHalfUp(v, total)}%", PbType.body.copy(fontFeatureSettings = "tnum"), c.inkMuted, maxLines = 1)
                }
            }
        }
    }
    // Fund units and exchange-traded securities are different things and are listed apart, each with its own subtotal.
    val names = app.passbook.statements.HoldingNames.names.value
    for (kind in HoldingKind.entries) {
        val group = values.filter { HoldingKind.of(it.h, names) == kind }
        if (group.isEmpty()) continue
        item(key = "held-head-${kind.name}") {
            val c = LocalPb.current
            Row(Modifier.padding(top = PbSpace.s3).readAsHeading(), verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                T(kind.title, PbType.section, modifier = Modifier.weight(1f))
                T("${group.size} · ${Money.plain(group.sumOf { it.valueMinor })}", PbType.caption, c.inkMuted)
            }
        }
        item(key = "held-rows-${kind.name}") {
            val live by app.passbook.statements.HoldingNames.names.collectAsStateWithLifecycle()
            val context = androidx.compose.ui.platform.LocalContext.current
            // A holding with no fetched price can be given today's value by hand; one with a live NAV needs nothing.
            var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<HoldingValue?>(null) }
            editing?.let { v ->
                var draft by androidx.compose.runtime.remember(v.h.isin) { androidx.compose.runtime.mutableStateOf("") }
                val c = LocalPb.current
                @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
                androidx.compose.material3.ModalBottomSheet(onDismissRequest = { editing = null }, containerColor = c.surface, contentColor = c.ink) {
                    SheetForm(actions = {
                        PrimaryButton("Save", { Money.parse(draft)?.let { HeldValues.set(context, v.h.isin, it) }; editing = null }, enabled = Money.parse(draft) != null)
                        if (v.yours) QuietButton("Go back to the statement's value", { HeldValues.set(context, v.h.isin, null); editing = null }, danger = true)
                    }) {
                        Heading(app.passbook.statements.HoldingNames.of(v.h, live))
                        T("No price can be fetched for this holding, so it stays at the statement's value of ${Money.plain(v.h.valueMinor)}. Type what all ${v.h.quantity} ${kind.unit} are worth today, as your broker's app shows it. The next statement takes over again.", PbType.caption, c.inkMuted)
                        EntryField(draft, { draft = it.filter { ch -> ch.isDigit() || ch == '.' }.take(14) }, "Current value in rupees", number = true)
                    }
                }
            }
            Card(padded = false) {
                group.forEachIndexed { i, v ->
                    if (i > 0) Rule()
                    ValueRow(app.passbook.statements.HoldingNames.of(v.h, live), "${v.h.quantity} ${kind.unit} · ${v.priceLine}", onClick = if (v.live) ({ openHolding(HoldingKey.held(v.h.isin)) }) else ({ editing = v }), leading = { app.passbook.statements.HoldingNames.of(v.h, live).let { n -> Logo(Brands.fund(n) ?: Brands.merchant(n), n) } }, trailing = { Amount(v.valueMinor, PbType.rowAmount, showPaise = false); if (v.live) LineIcon(Glyph.Chevron, LocalPb.current.inkFaint, 20.dp) })
                }
            }
        }
    }
}

/**
 * What a holding is. An ISIN beginning INF is a fund unit; INE is a company's share. A fund that trades on an exchange
 * (an ETF) is held and priced like a share, so it is listed with the shares.
 */
enum class HoldingKind(val title: String, val unit: String) {
    Fund("Mutual funds", "units"), Listed("Stocks and ETFs", "shares");

    companion object {
        fun of(h: Holding, names: Map<String, String> = emptyMap()): HoldingKind {
            val name = (names[h.isin] ?: "") + " " + h.name
            return if (h.isin.startsWith("INF") && !Regex("(?i)\\bETF\\b").containsMatchIn(name)) Fund else Listed
        }
    }
}

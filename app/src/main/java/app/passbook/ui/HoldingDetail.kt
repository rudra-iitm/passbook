package app.passbook.ui

import app.passbook.data.FundBuy
import app.passbook.data.MoneyTime
import app.passbook.data.PaidFor
import app.passbook.data.TxnRow
import app.passbook.data.Xirr
import app.passbook.prices.FundPrice
import app.passbook.prices.Prices
import app.passbook.prices.Valuation
import app.passbook.statements.Holding
import app.passbook.statements.HoldingNames
import app.passbook.statements.HoldingsTopUp
import app.passbook.statements.StatementDoc
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * What names a holding in the page's route. A row on the Investments tab is one of two things, and each has a name of its own that
 * survives a rebuild of the ledger and the next statement:
 *  - a fund known by its purchases read from email: its scheme name, exactly as [FundBuy.scheme] and [FundPrice.scheme] hold it.
 *    The purchases are deleted and read again on every sync, but the name is the email's own text, so it comes back the same;
 *  - a line of the holdings statement: its ISIN. The line's own key is the statement and its row number, which change with every
 *    new statement; the ISIN does not, and it is what the owner's entered values are already kept under ([HeldValues]).
 */
internal object HoldingKey {
    const val ROUTE = "holding/{key}"
    private const val FUND = "fund:"
    private const val HELD = "isin:"
    fun fund(scheme: String): String = FUND + scheme
    fun held(isin: String): String = HELD + isin
    fun scheme(key: String): String? = key.takeIf { it.startsWith(FUND) }?.removePrefix(FUND)
    fun isin(key: String): String? = key.takeIf { it.startsWith(HELD) }?.removePrefix(HELD)
    /**
     * What to call a holding that is no longer there. A key made from a scheme name is a fund's. One made from an ISIN is a line of
     * a holdings statement, which may be a fund or a share: with the line gone there is no telling which, so it is a holding, as a
     * share's own page is titled.
     */
    fun goneWord(key: String): String = if (scheme(key) != null) "fund" else "holding"
    /** Where to navigate for [key]. Scheme names hold spaces and dashes, so the key is encoded; the navigation library decodes it once. */
    fun route(key: String): String = "holding/" + android.net.Uri.encode(key)
}

/**
 * Everything the holding page shows about one fund, worked out in one place from the very figures its row on the Investments tab is
 * drawn from, so the page and the row cannot disagree. Pure: the page only lays these fields out.
 *
 * A fund reaches the Investments tab in two ways, and its row opens the page for that way ([HoldingKey]):
 *  - by its purchases read from email ([ofFund]): units and cost are added up from those emails, and the value is [Valuation]'s;
 *  - as a line of the newest holdings statement ([ofStatementLine]): units are the statement's, the value is [HoldingValue]'s, and
 *    what was paid is not known.
 * What is not known is said in words and never drawn as a figure: a fund with no dated price is "Not valued", a statement line has
 * no cost, and where there is no cost there is no gain and no yearly return.
 */
internal class HoldingDetail(
    /** The page's title: what kind of thing this is. */
    val title: String,
    val name: String,
    /** The word over the headline: "Value", or "Not valued" when there is no figure to show. */
    val valueLabel: String,
    /** The headline: the figure on this fund's row in the list, to the paisa. Null when the fund is not valued, and then no figure is drawn. */
    val valueMinor: Long?,
    /** Under the headline: the price it was valued at and that price's date, in the row's own words, or why there is no price. */
    val priceLine: String,
    /** The price is not a current one (an older price, the statement's own rate, or none), so its line is in the caution colour, as on the row. */
    val priceCaution: Boolean,
    /** Said in full when the value is not at a current price, or is missing. */
    val notice: Notice?,
    val units: String,
    /** What was put in. Null when the app does not know it; [costNote] then says why. */
    val costMinor: Long?,
    val costNote: String,
    /** Only where the cost is known and the fund is valued; otherwise [gainNote] says why there is none. */
    val gain: Gain?,
    val gainNote: String?,
    /** The yearly return, or the words that stand in for it ("Too early for a yearly return"), with what they mean beneath. */
    val yearly: String,
    val yearlyNote: String,
    /** Purchases of this fund read from email, newest first. */
    val purchases: List<Purchase>,
    val purchasesNote: String,
    /** Where the figures come from: short facts, then the sentences that qualify them. */
    val facts: List<Fact>,
    val notes: List<String>,
    /** The price on each day it is known for (see [points]); empty when there are too few to draw. Values are rupees × 10,000. */
    val pricePoints: List<TrendPoint>,
    val priceCaption: String?,
) {
    /** True when [yearly] is a rate ("12.4%"); false when it is the words that stand in for one. */
    val yearlyIsRate: Boolean get() = yearly.endsWith("%")

    class Notice(val strong: String, val rest: String)
    /** A gain or loss as the Investments headline writes one: [text] in the pill, [rest] after it, [spoken] for a screen reader. */
    class Gain(val minor: Long, val pct: BigDecimal?, val text: String, val rest: String?, val spoken: String, val up: Boolean?) {
        /** The whole pill as it is said: the gain or loss, its percentage, and what it is measured on. "Gain of 2,459 rupees, 10.24 percent, on what went in". */
        val sentence: String get() = if (minor == 0L) "No gain or loss" else spoken + (pct?.let { ", ${it.abs().toPlainString()} percent" } ?: "") + (rest?.let { ", $it" } ?: "")
    }
    /** How a purchase stands against the holdings statement: none read, dated after it (so added on top), or on or before it. */
    enum class Standing { NoStatement, OnTop, Inside }
    /** The bank payment that paid for a purchase: the transaction to open, and the line that says so. */
    class Payment(val txnId: Long, val line: String)
    class Purchase(val orderId: String, val day: String, val amountMinor: Long, val units: String, val standing: Standing, val standingLine: String?, val payment: Payment?)
    class Fact(val label: String, val value: String, val caution: Boolean = false)

    companion object {
        /** A price history is drawn from this many real points up; two would only be a straight line between a purchase and today. */
        const val MIN_POINTS = 3
        private const val SCALE = 4   // NAVs are published to four decimals; a point keeps them all

        private val dayYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        private fun dayOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        private fun plural(n: Int) = if (n == 1) "" else "s"
        private fun asOn(doc: StatementDoc?): LocalDate? = doc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        /** A positive decimal as an email or statement printed it; null for text that is not one, and for the "0" a reading without the figure leaves. */
        private fun decimal(text: String?): BigDecimal? = text?.replace(",", "")?.trim()?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        private fun plain(units: BigDecimal): String = units.stripTrailingZeros().toPlainString()
        private fun statementName(doc: StatementDoc): String = (doc.institution?.takeIf { it.isNotBlank() }?.let { "$it " } ?: "") + "holdings statement"
        private fun addsUp(doc: StatementDoc): String = when (doc.balanced) { true -> "; its lines add up to its printed total"; false -> "; its lines do not add up to its printed total"; else -> "" }
        private fun account(t: TxnRow): String = (t.accountName + " " + Masked.digits(t.masked)).trim()
        /** A statement line and an emailed purchase are the same fund by the one rule for that ([HoldingsTopUp.sameFund]), tried on the line's proper name and on its printed one. */
        private fun same(scheme: String, line: Holding, names: Map<String, String>): Boolean =
            HoldingsTopUp.sameFund(scheme, HoldingNames.of(line, names)) || HoldingsTopUp.sameFund(scheme, line.name)

        /** The units on a fund's row, in the row's words. */
        fun unitsLine(h: Valuation.Holding): String = h.units?.let { "${plain(it)} units" } ?: "Units not read"

        /**
         * The price a fund is valued at and that price's date, in the words its row on the Investments tab uses after the units: a
         * current price plainly, an older one "as of" its date with its age ([Valuation.State.STALE]), and with no usable price the reason.
         */
        fun priceLine(h: Valuation.Holding, today: LocalDate): String = when (h.state) {
            Valuation.State.PRICED -> "NAV ₹${h.nav?.toPlainString()} · ${h.navDate?.let { day(it, today) }}"
            Valuation.State.STALE -> "NAV ₹${h.nav?.toPlainString()} as of ${h.navDate?.let { day(it, today) }}, ${h.navAgeDays} days old"
            Valuation.State.NO_PRICE -> h.reason ?: "no price yet"
        }

        /** A gain or loss, written as the Investments headline writes the portfolio's. */
        fun gainOf(g: Long, pct: BigDecimal?): Gain {
            val p = pct?.let { " (${it.abs().toPlainString()}%)" } ?: ""
            return Gain(g, pct, if (g > 0) "▲ +${Money.plain(g)}$p" else if (g < 0) "▼ −${Money.plain(-g)}$p" else "No gain or loss", if (g != 0L) "on what went in" else null,
                (if (g > 0) "Gain of " else if (g < 0) "Loss of " else "No gain or loss, ") + Money.spoken(abs(g)), if (g > 0) true else if (g < 0) false else null)
        }

        /**
         * One fund's yearly return, under the conditions the Investments page sets for the whole portfolio's ("A closer look"): not
         * before the first purchase is a year old, since a yearly rate worked from a few months blows a small change up into a large
         * figure; only when the fund has a value; and worked out by the one function there is for it ([Xirr.rate]). [mine] are this
         * fund's purchases, [valueMinor] what they are worth now, [pricedOn] the price's date when it is an older one.
         *
         * The Investments page words the whole portfolio's return with this same function ([wholePortfolio]): every purchase of every
         * fund, and a value only once every fund has a price. Only the few words that say whose purchases they are differ.
         */
        fun yearlyReturn(mine: List<FundBuy>, valueMinor: Long?, today: LocalDate, zone: ZoneId = MoneyTime.zone, pricedOn: LocalDate? = null, wholePortfolio: Boolean = false): Pair<String, String> {
            val first = mine.minOfOrNull { it.at }?.let { dayOf(it, zone) }
            val tooEarly = first == null || ChronoUnit.DAYS.between(first, today) < 365
            val rate = valueMinor?.let { v -> Xirr.rate(mine.map { dayOf(it.at, zone) to it.amountMinor }, v, today) }
            return when {
                tooEarly -> "Too early for a yearly return" to "Shown once the first purchase is a year old" + (first?.let { ", on ${it.plusYears(1).format(dayYearFmt)}" } ?: "") +
                    ". Before then a yearly rate turns a few months' change into a figure that misleads."
                rate == null -> "Not enough yet" to if (valueMinor == null) (if (wholePortfolio) "Worked out once every fund has a price." else "Worked out once this fund can be valued.") else "No yearly rate fits these purchases and this value."
                else -> (BigDecimal(rate * 100).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%") to
                    "The yearly rate at which your purchases" + (if (wholePortfolio) "" else " of this fund") + ", on their own dates, would have grown to " + (pricedOn?.let { "its value at the price of ${day(it, today)}." } ?: "today's value.")
            }
        }

        /**
         * The only rows of the ledger this page reads: the payments the ledger counts as money invested. The page narrows the ledger
         * to these once as it arrives, away from the main thread, and builds from them. Narrowing what is already narrowed changes
         * nothing, so [payments] can be handed either.
         */
        fun investmentDebits(ledger: List<TxnRow>): List<TxnRow> = ledger.filter { it.amountMinor < 0 && !it.excluded && it.categoryName == "Investment" }

        /**
         * The bank payment each purchase was paid by, as the ledger paired them when it was built ([paid], kept with each payment
         * as [app.passbook.gmail.Ingest.PAID_FOR]). Nothing is paired here. It used to be, by the ledger's rule run again over the
         * stored rows, and the rows came in another order with another day for each purchase, so two purchases of one amount on one
         * day could each open the other's payment. A payment no longer counted as money invested ([investmentDebits]) is not
         * shown. Returns order id to the payment and how many purchases that payment covered, of any fund.
         */
        fun payments(paid: List<PaidFor>, ledger: List<TxnRow>): Map<String, Pair<TxnRow, Int>> {
            val counted = investmentDebits(ledger).associateBy { it.id }
            val covered = paid.groupingBy { it.txnId }.eachCount()
            return paid.mapNotNull { p -> counted[p.txnId]?.let { p.orderId to (it to covered.getValue(p.txnId)) } }.toMap()
        }

        /**
         * This fund's purchases ([mine]), newest first. Which of them are counted on top of the holdings statement is decided by the
         * one rule for that ([HoldingsTopUp.pick]): only a purchase dated after the statement; with no statement, none.
         */
        private fun purchases(mine: List<FundBuy>, pairs: List<PaidFor>, asOn: LocalDate?, held: List<Holding>, ledger: List<TxnRow>, today: LocalDate, zone: ZoneId): List<Purchase> {
            val top = HoldingsTopUp.pick(mine, asOn, held.map { it.name }, zone).map { it.orderId }.toSet()
            val paid = payments(pairs, ledger)
            val statement = asOn?.let { "the statement of ${day(it, today)}" }
            return mine.sortedByDescending { it.at }.map { b ->
                val units = decimal(b.units); val nav = decimal(b.nav)
                val standing = when { statement == null -> Standing.NoStatement; b.orderId in top -> Standing.OnTop; else -> Standing.Inside }
                Purchase(
                    b.orderId, day(dayOf(b.at, zone), today), b.amountMinor,
                    when { units == null -> "Units not read"; nav == null -> "${plain(units)} units"; else -> "${plain(units)} units at NAV ₹${nav.toPlainString()}" },
                    standing,
                    when (standing) { Standing.NoStatement -> null; Standing.OnTop -> "Counted on top of $statement"; Standing.Inside -> "On or before $statement, so not added on top of it" },
                    paid[b.orderId]?.let { (t, n) -> Payment(t.id, "Paid from ${account(t)} on ${day(dayOf(t.postedAt, zone), today)}" + if (n > 1) ", in one payment of ${Money.plain(-t.amountMinor)} for $n purchases" else "") },
                )
            }
        }

        /** What is said under the purchases: how many there are, and how they stand against the holdings statement. [tail] says what that means on this page. */
        private fun purchasesNote(list: List<Purchase>, doc: StatementDoc?, asOn: LocalDate?, today: LocalDate, tail: String): String {
            val n = list.size; val read = "$n purchase${plural(n)} read from email."
            return when {
                n == 0 -> "No purchase of this fund has been read from email."
                doc == null -> "$read No holdings statement has been read, so none is counted on top of one."
                asOn == null -> "$read The holdings statement's date could not be confirmed, so none is counted on top of it."
                else -> "$read ${list.count { it.standing == Standing.OnTop }} of $n counted on top of the statement of ${day(asOn, today)}: a purchase is added only when dated after the statement, " +
                    "and earlier ones are taken to be inside it already. $tail"
            }
        }

        /**
         * A price history from what the app has really seen: the NAV each purchase was allotted at, on its day, and [known] prices on
         * their own days (the latest NAV; a statement's rate). Nothing is filled in between. Empty under [MIN_POINTS] points.
         */
        private fun points(mine: List<FundBuy>, known: List<Pair<LocalDate, BigDecimal>>, zone: ZoneId): List<TrendPoint> {
            fun scaled(nav: BigDecimal) = nav.setScale(SCALE, RoundingMode.HALF_UP).movePointRight(SCALE).toLong()
            val all = mine.mapNotNull { b -> decimal(b.nav)?.let { TrendPoint(b.at, scaled(it)) } } +
                known.map { (d, nav) -> TrendPoint(d.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), scaled(nav)) }
            return all.sortedBy { it.at }.takeIf { it.size >= MIN_POINTS }.orEmpty()
        }

        /** A point's price as text, to the four decimals a NAV is published with. */
        fun navText(value: Long): String = BigDecimal(value).movePointLeft(SCALE).toPlainString()

        /**
         * The price history in one sentence, for a screen reader, from the very points the chart is drawn from: where the price starts
         * and ends, and its lowest and highest when those fall between ([Spoken.trend]). A price is said without the zeros a NAV is
         * padded with ("64.25 rupees"), and never as an amount: a point holds rupees × 10,000, not paise.
         */
        fun pricesSpoken(points: List<TrendPoint>, today: LocalDate = MoneyTime.today()): String =
            Spoken.trend("Price of this fund", points, today) { BigDecimal(it).movePointLeft(SCALE).stripTrailingZeros().toPlainString().let { p -> p + if (p == "1") " rupee" else " rupees" } }

        /** Under the price history: its first and last price, and which prices it is made of ([seen]), so a sparse line is not read as a daily one. */
        private fun caption(points: List<TrendPoint>, seen: List<String>, today: LocalDate, zone: ZoneId): String? = points.takeIf { it.isNotEmpty() }?.let {
            val which = if (seen.size < 2) seen.joinToString() else seen.dropLast(1).joinToString(", ") + " and " + seen.last()
            "From ₹${navText(it.first().value)} on ${day(dayOf(it.first().at, zone), today)} to ₹${navText(it.last().value)} on ${day(dayOf(it.last().at, zone), today)}: the price $which. Nothing is filled in between."
        }

        /**
         * The page for a fund known by its purchases read from email. [h] must be the holding the Investments list drew its row from
         * (one of `Valuation.portfolio(buys, prices, today).holdings`): the headline is that row's figure by that row's rule.
         * [buys] are every purchase read, [doc] and [held] the newest holdings statement and its lines, [ledger] the counted transactions,
         * [paid] which payment the ledger paired each purchase with.
         */
        fun ofFund(
            h: Valuation.Holding, buys: List<FundBuy>, doc: StatementDoc?, held: List<Holding>, ledger: List<TxnRow>, today: LocalDate,
            names: Map<String, String> = emptyMap(), zone: ZoneId = MoneyTime.zone, paid: List<PaidFor> = emptyList(),
        ): HoldingDetail {
            val mine = buys.filter { it.scheme == h.scheme }
            // The row's own rule ([PortfolioFigures.rows]): a value only where the fund is counted, so one worked from an undated price is never drawn.
            val shown = h.valueMinor?.takeIf { h.counted }
            val asOn = asOn(doc)
            val line = held.firstOrNull { same(h.scheme, it, names) }
            val n = mine.size
            // A dated price can be there while the fund is still not valued: when the units of a purchase could not be read.
            val dated = h.nav != null && h.navDate != null
            val older = dated && (h.navAgeDays ?: 0) > Valuation.STALE_AFTER_DAYS
            val gain = h.gainMinor?.takeIf { shown != null }?.let { gainOf(it, h.gainPct) }
            val (yearly, yearlyNote) = yearlyReturn(mine, shown, today, zone, h.navDate?.takeIf { h.state == Valuation.State.STALE })
            val list = purchases(mine, paid, asOn, held, ledger, today, zone)
            val prices = points(mine, listOfNotNull(if (h.nav != null && h.navDate != null) h.navDate to h.nav else null), zone)
            return HoldingDetail(
                title = "Fund", name = h.scheme, valueLabel = if (shown != null) "Value" else "Not valued", valueMinor = shown,
                priceLine = priceLine(h, today), priceCaution = h.state != Valuation.State.PRICED,
                notice = when (h.state) {
                    Valuation.State.PRICED -> null
                    Valuation.State.STALE -> Notice("Valued at an older price.", "The last price AMFI gave for this fund is dated ${h.navDate?.let { day(it, today) }}, ${h.navAgeDays} days ago, " +
                        "older than ${Valuation.STALE_AFTER_DAYS} days. It is counted at that price all the same, here and in net worth.")
                    Valuation.State.NO_PRICE -> Notice("Not valued.", "${(h.reason ?: "No price yet").trimEnd('.')}. It is left out of the value of your funds until " +
                        (if (h.units == null) "the units of every purchase are read" else "it has a dated price") + "; ${Money.plain(h.investedMinor)} was invested here.")
                },
                units = unitsLine(h), costMinor = h.investedMinor, costNote = "What the $n purchase${plural(n)} read from email paid, added up.",
                gain = gain, gainNote = if (gain == null) "No gain or loss is shown until this fund can be valued." else null,
                yearly = yearly, yearlyNote = yearlyNote,
                purchases = list,
                purchasesNote = purchasesNote(list, doc, asOn, today, "That rule is for the Holdings figure; the value on this page counts every purchase listed here."),
                facts = listOfNotNull(
                    Fact("Units and cost", "$n purchase email${plural(n)}"),
                    if (dated) Fact("Price", "AMFI NAV of ${h.navDate?.let { day(it, today) }}", caution = older) else Fact("Price", "None yet", caution = true),
                    h.price?.lastAttemptAt?.let { Fact("Prices last checked", Dates.shortDateTime(it)) },
                    Fact("Holdings statement", when { doc == null -> "None read yet"; asOn == null -> "Date not confirmed"; else -> asOn.format(dayYearFmt) }),
                ),
                notes = listOfNotNull(
                    "Units and cost are added up from the purchase confirmations read from email. Units bought earlier or elsewhere are not here, and units sold are not subtracted.",
                    h.price?.takeIf { dated && !it.sourceName.isNullOrBlank() }?.let { p -> "The price is AMFI's daily NAV, in rupees a unit, for \"${p.sourceName}\"" + (p.schemeCode?.let { c -> " (scheme code $c)" } ?: "") + "." },
                    // A price kept from an earlier day ([FundPrice]): the newest check did not replace it, and the page says which way that went.
                    h.price?.lastError?.takeIf { dated }?.let { e ->
                        if (e == Prices.NOT_FOUND) "AMFI's latest file lists no scheme that matches this fund's name, so this is the last price read."
                        else "The last price check failed (${e.trimEnd('.')}), so this is the last price read."
                    },
                    if (doc != null && asOn != null && line != null) "The ${statementName(doc)} of ${asOn.format(dayYearFmt)} lists this fund with ${line.quantity} units${addsUp(doc)}. " +
                        "That is the broker's own count on that day; the units on this page are only those bought in the emails read." else null,
                ),
                pricePoints = prices, priceCaption = caption(prices, listOfNotNull("on each day you bought", if (dated) "the latest from AMFI" else null), today, zone),
            )
        }

        /**
         * The page for a line of the holdings statement. [v] must be the value the Investments list drew the row from
         * (`HoldingValue(line, statement date, the owner's entry)`): the headline is that row's figure. The statement gives units and a
         * value but not what was paid, so there is no cost, no gain and no yearly return, and each says why.
         */
        fun ofStatementLine(
            v: HoldingValue, doc: StatementDoc?, buys: List<FundBuy>, ledger: List<TxnRow>, today: LocalDate,
            names: Map<String, String> = emptyMap(), zone: ZoneId = MoneyTime.zone, paid: List<PaidFor> = emptyList(),
        ): HoldingDetail {
            val h = v.h
            val kind = HoldingKind.of(h, names)
            val asOn = asOn(doc)
            val mine = buys.filter { same(it.scheme, h, names) }
            val navDay = h.navDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val atStatement = !v.live && !v.yours
            val on = asOn?.format(dayYearFmt)
            val list = purchases(mine, paid, asOn, listOf(h), ledger, today, zone)
            val printed = asOn?.let { d -> decimal(h.rate)?.let { d to it } }
            val latest = if (v.live && navDay != null) decimal(h.navText)?.let { navDay to it } else null
            val prices = points(mine, listOfNotNull(printed, latest), zone)
            return HoldingDetail(
                title = if (kind == HoldingKind.Fund) "Fund" else "Holding", name = HoldingNames.of(h, names), valueLabel = "Value", valueMinor = v.valueMinor,
                // The row's own line; its invitation to tap belongs to the row, where a tap opens the sheet for typing a value.
                priceLine = v.priceLine.removeSuffix(" · tap to update"), priceCaution = atStatement,
                notice = if (atStatement) Notice("At the statement's price.", "No newer price has been fetched for this holding, so it stays at the statement's own rate of ₹${h.rate}" +
                    (on?.let { ", as on $it" } ?: "") + ".") else null,
                units = "${h.quantity} ${kind.unit}", costMinor = null, costNote = "The statement gives units and a value, not what was paid for them.",
                gain = null, gainNote = "No gain or loss is shown, because what was paid is not known.",
                yearly = "Not shown", yearlyNote = "A yearly return needs every purchase and its date. The statement gives neither, and the purchases read from email may not be all of them.",
                purchases = list,
                purchasesNote = purchasesNote(list, doc, asOn, today, "Those are listed under \"Bought since the statement\" and are not in the value on this page."),
                facts = listOfNotNull(
                    Fact("Units from", (doc?.institution?.takeIf { it.isNotBlank() } ?: "Holdings") + " statement, " + (on ?: "date not confirmed")),
                    doc?.let { Fact("Statement check", when (it.balanced) { true -> "Adds up"; false -> "Does not add up"; else -> "No total to check" }, caution = it.balanced == false) },
                    Fact("Value on the statement", Money.plain(h.valueMinor)),
                    Fact("Valued now at", when { v.close -> "BSE closing price of ${navDay?.let { day(it, today) }}"; v.live -> "AMFI NAV of ${navDay?.let { day(it, today) }}"; v.yours -> "The figure you entered"; else -> "The statement's rate" }, caution = atStatement),
                ),
                notes = listOfNotNull(
                    "What you held on ${on ?: "the statement date"}, as the statement states it. Anything sold since is not known until the next statement.",
                    if (v.close) "The price is the last closing price on BSE for this holding's ISIN (${h.isin}), from BSE's end-of-day file. It is not a live price." else if (v.live) "The price is AMFI's latest NAV for this holding's ISIN (${h.isin}), newer than the statement." else null,
                    if (v.yours) "No price can be fetched for this holding, so it is valued at the figure you entered. The next statement takes over again." else null,
                ),
                pricePoints = prices, priceCaption = caption(prices, listOfNotNull("on each day you bought", printed?.let { "on the statement's day" }, latest?.let { if (v.close) "the latest close on BSE" else "the latest from AMFI" }), today, zone),
            )
        }

        /**
         * The page for [key] ([HoldingKey]), from exactly what the Investments tab reads, or null when nothing held answers to it any
         * more (the ledger is rebuilt on every sync). A fund's holding is taken from the same [Valuation.portfolio] the list draws, and
         * a statement line's value is built as the list builds it, so each headline is its row's figure.
         */
        fun of(
            key: String, buys: List<FundBuy>, prices: List<FundPrice>, held: List<Holding>, doc: StatementDoc?, ledger: List<TxnRow>, today: LocalDate,
            entered: Map<String, HeldValues.Entered> = emptyMap(), names: Map<String, String> = emptyMap(), zone: ZoneId = MoneyTime.zone,
            paid: List<PaidFor> = emptyList(),
        ): HoldingDetail? {
            HoldingKey.scheme(key)?.let { scheme ->
                return Valuation.portfolio(buys, prices, today).holdings.firstOrNull { it.scheme == scheme }?.let { ofFund(it, buys, doc, held, ledger, today, names, zone, paid) }
            }
            val isin = HoldingKey.isin(key) ?: return null
            // As the list has it: no statement, no lines.
            if (doc == null) return null
            return held.firstOrNull { it.isin == isin }?.let { ofStatementLine(HoldingValue(it, asOn(doc), entered[it.isin]), doc, buys, ledger, today, names, zone, paid) }
        }
    }
}

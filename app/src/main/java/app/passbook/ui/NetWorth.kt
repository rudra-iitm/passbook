package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.Account
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * What you have, less what you owe, from the figures the app actually holds.
 *  - Bank: the sum of account balances that are known. Accounts with no balance are left out and counted in [unknown].
 *  - Investments: holdings from the latest Groww statement at current NAVs, or failing that the purchases read from email.
 *  - Owed: what cards say is owed.
 * [history] is the bank total over time; investments have no history here, so the line is the bank side only.
 */
class NetWorth(val bankMinor: Long, val investedMinor: Long, val owedMinor: Long, val unknown: Int, val investedFrom: String, val history: List<TrendPoint>,
    /** Money a card holds in your favour, after a refund or an overpayment. */
    val cardCreditMinor: Long = 0,
    /** Holdings in [investedMinor] at an older price than today's, and holdings that could not be valued at all and are not in it. */
    val olderPrice: Int = 0, val notValued: Int = 0,
    /** Each known bank balance, each holding's value and each card's debt: the rows the net worth and investments pages list. */
    val bankParts: List<Long> = listOf(bankMinor), val investedParts: List<Long> = listOf(investedMinor), val owedParts: List<Long> = listOf(owedMinor),
    /** Cards whose debt is not known, and the first account of any kind with no known balance (where the owner can enter one). */
    val cardsUnknown: Int = 0, val firstUnknownAccount: Long? = null,
    /** Holdings among [notValued] whose price has never been checked: the check made at every start and after a sync has yet to come back. */
    val unchecked: Int = 0,
    /** What each card in credit holds for its owner: the rows the Cards page lists, which [cardCreditMinor] adds up. */
    val cardCreditParts: List<Long> = listOf(cardCreditMinor),
    /** Those of [investedParts] that are shares or ETFs ([HoldingKind.Listed]); the rest are mutual funds. */
    val listedParts: List<Long> = emptyList(),
    /** Each provident fund balance read from an EPF passbook ([app.passbook.statements.Epf.current]): what the owner has, counted with the rest. */
    val providentParts: List<Long> = emptyList(),
    /** The day the provident fund figure is for: the oldest of the passbooks in it. */
    val providentAsOn: LocalDate? = null) {
    /**
     * No account has a known balance, so there is no figure to show: a total of ₹0 would be read as having nothing. Home says the
     * balance is not known yet instead, and how to give it one.
     */
    val balanceUnknown: Boolean get() = unknown + cardsUnknown > 0 && bankParts.isEmpty() && owedParts.isEmpty() && cardCreditMinor == 0L

    /**
     * Home's three tiles, label and figure. A null figure is not known (accounts there, none with a balance; funds held, none
     * valued), shown as "—", never ₹0; the Investments tile waits instead while its first prices are on their way ([investedPending]).
     */
    fun tiles(): List<Pair<String, Long?>> = listOf(
        NetWorthShown.IN_BANK to bankShownMinor.takeUnless { bankParts.isEmpty() && unknown > 0 },
        NetWorthShown.INVESTED to investedFigureMinor,
        NetWorthShown.ON_CARDS to owedShownMinor.takeUnless { owedParts.isEmpty() && cardsUnknown > 0 },
    )
    /**
     * The investments figure for a tile or a row. Null when something is held and none of it could be valued: that is no figure,
     * never ₹0, which would say nothing is held (the Investments page shows none either). Nothing held at all is a true ₹0.
     */
    val investedFigureMinor: Long? get() = investedShownMinor.takeUnless { investedParts.isEmpty() && notValued > 0 }
    /**
     * No figure yet, and one is coming: a holding's price has never been checked. On a first start the purchases are read before
     * any price is fetched, and the tile read ₹0 until one was; it now waits, as a figure still loading. Once every price has
     * been asked for and none came ([unchecked] is 0), no figure is coming and the tile reads "—".
     */
    val investedPending: Boolean get() = investedFigureMinor == null && unchecked > 0
    /**
     * False until holdings and the statement they came from, purchases and prices have all been read once: before that the
     * investments figure is not yet known, and is not shown as nothing.
     */
    var ready: Boolean = true
    val providentMinor: Long get() = providentParts.sum()
    val totalMinor: Long get() = bankMinor + investedMinor + providentMinor + cardCreditMinor - owedMinor

    /** What is drawn, to the rupee: the headline and every part under it, from the one place that makes them add up ([NetWorthShown]). [totalMinor] stays exact. */
    val shown: NetWorthShown = NetWorthShown.of(bankParts, investedParts, owedParts, cardCreditMinor, cardCreditParts, providentParts)
    val bankShownMinor: Long get() = shown.bankMinor
    val investedShownMinor: Long get() = shown.investedMinor
    val owedShownMinor: Long get() = shown.owedMinor
    val totalShownMinor: Long get() = shown.totalMinor
    /** Investments by kind, as shown: shares and ETFs are their rows added up, and mutual funds are the rest of the investments figure, so the two always add up to it. */
    val sharesShownMinor: Long get() = Rounded.total(listedParts)
    val fundsShownMinor: Long get() = investedShownMinor - sharesShownMinor
    /** Everything owned, before what is owed is taken off: [totalShownMinor] plus [owedShownMinor]. */
    val assetsShownMinor: Long get() = shown.bankMinor + shown.investedMinor + shown.providentMinor + shown.heldOnCardsMinor

    /** One kind of asset on the net worth page: what it comes to as shown and its share of [assetsShownMinor], to one decimal place. */
    data class AssetClass(val label: String, val minor: Long, val share: String)
    /**
     * What is owned, by kind, adding up to [assetsShownMinor]. Bank accounts are always listed; any other kind only when there is
     * something in it.
     */
    fun assetClasses(): List<AssetClass> = listOfNotNull(
        BANK_ACCOUNTS to bankShownMinor, (MUTUAL_FUNDS to fundsShownMinor).takeIf { fundsShownMinor != 0L }, (SHARES to sharesShownMinor).takeIf { sharesShownMinor != 0L },
        (app.passbook.statements.Epf.LABEL to shown.providentMinor).takeIf { shown.providentMinor != 0L },
        (NetWorthShown.HELD_ON_CARDS to shown.heldOnCardsMinor).takeIf { shown.heldOnCardsMinor != 0L },
    ).map { (label, minor) -> AssetClass(label, minor, percentTenthHalfUp(minor, assetsShownMinor)) }
    /** Said next to the investments figure whenever it is not all at today's price, so a smaller number is never silent. */
    fun priceNote(): String = listOfNotNull(
        if (olderPrice > 0) "includes $olderPrice holding${if (olderPrice == 1) "" else "s"} at an older price" else null,
        if (notValued > 0) "$notValued holding${if (notValued == 1) "" else "s"} not valued" else null,
    ).joinToString("; ").let { if (it.isEmpty()) "" else " · $it" }
    /**
     * Said under the headline wherever it is drawn, Home and the net worth page alike: which holdings are in the figure at an older
     * price and which are not in it at all. Without it a figure short of a fund reads as the whole of what is owned. Null when
     * every holding is in the figure at today's price.
     */
    fun headlineNote(): String? = priceNote().takeIf { it.isNotEmpty() }?.let { "Investments: " + it.removePrefix(" · ") }

    companion object {
        const val BANK_ACCOUNTS = "Bank accounts"; const val MUTUAL_FUNDS = "Mutual funds"; const val SHARES = "Stocks and ETFs"
        const val UNKNOWN_TITLE = "Balance not known yet"
        const val UNKNOWN_WHY = "Your bank's alerts did not state a balance. Enter it once, or add a statement."
        /** What cards say is owed. A card's balance is kept negative while money is owed on it. */
        fun owedMinor(accounts: List<Account>): Long = owedParts(accounts).sum()
        /** What each card whose balance is known owes ([CardBalance.owedMinor]): the rows every "owed on cards" figure adds up. */
        fun owedParts(accounts: List<Account>): List<Long> = accounts.filter { it.kind == "card" }.mapNotNull { it.balanceMinor }.map(CardBalance::owedMinor)
        /** A card in credit is not debt: what it holds for you is counted with what you have. */
        fun cardCreditMinor(accounts: List<Account>): Long = cardCreditParts(accounts).sum()
        /** What each card in credit holds ([CardBalance.heldMinor]): the rows the "held for you on cards" figure adds up, as the Cards page lists them. */
        fun cardCreditParts(accounts: List<Account>): List<Long> = accounts.filter { it.kind == "card" }.mapNotNull { it.balanceMinor }.map(CardBalance::heldMinor).filter { it > 0 }

        fun of(accounts: List<Account>, invested: InvestedValue, investedFrom: String, history: List<TrendPoint>, epf: List<app.passbook.statements.EpfBalance> = emptyList()): NetWorth {
            val banks = accounts.filter { it.kind == "bank" }
            val bank = banks.mapNotNull { it.balanceMinor }
            return NetWorth(bank.sum(), invested.valueMinor, owedMinor(accounts), banks.count { it.balanceMinor == null }, investedFrom, history,
                cardCreditMinor(accounts), invested.olderPrice, invested.notValued, bank, invested.parts, owedParts(accounts),
                accounts.count { it.kind == "card" && it.balanceMinor == null }, accounts.firstOrNull { (it.kind == "bank" || it.kind == "card") && it.balanceMinor == null }?.id,
                invested.unchecked, cardCreditParts(accounts), invested.listedParts,
                app.passbook.statements.Epf.current(epf).map { it.balanceMinor }, app.passbook.statements.Epf.asOn(epf))
        }

        /**
         * Net worth from everything read so far. The one place it is worked out: the screens ([rememberNetWorth]) and the day's
         * record ([NetWorthLog.take]) both come here, so what is recorded for a day is what the page showed.
         * Investments are the holdings of the latest statement, each at its latest price ([HoldingValue]), plus fund purchases
         * made since; with no statement, the purchases read from email. [rows] are needed only for the bank line over time.
         */
        fun assemble(
            accounts: List<Account>, rows: List<TxnRow>, held: List<app.passbook.statements.Holding>, heldDoc: app.passbook.statements.StatementDoc?,
            buys: List<app.passbook.data.FundBuy>, prices: List<app.passbook.prices.FundPrice>, entered: Map<String, HeldValues.Entered>, today: LocalDate,
            names: Map<String, String> = emptyMap(),
            /** Provident fund balances read from EPF passbooks. */
            epf: List<app.passbook.statements.EpfBalance> = emptyList(),
        ): NetWorth {
            val banks = accounts.filter { it.kind == "bank" }
            val asOn = heldDoc?.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val since = BoughtSince.of(buys, asOn, prices, today, held)
            val (invested, from) = if (held.isNotEmpty()) held.map { HoldingValue(it, asOn, entered[it.isin]) }.let { v ->
                // A line not at a live price or a value the owner entered is at the statement's own, older, rate.
                InvestedValue(v.sumOf { it.valueMinor } + since.valueMinor, v.count { !it.live && !it.yours }, 0, v.map { it.valueMinor } + since.valueMinor,
                    listedParts = v.filter { HoldingKind.of(it.h, names) == HoldingKind.Listed }.map { it.valueMinor }) } to (if (since.buys.isEmpty()) HoldingsWords.source(heldDoc) else "${HoldingsWords.source(heldDoc)} plus ${since.buys.size} purchase${if (since.buys.size == 1) "" else "s"} since")
            else InvestedValue.of(app.passbook.prices.Valuation.portfolio(buys, prices, today)) to "purchases read from email"
            return of(accounts, invested, from,
                combinedSeries(banks.filter { it.balanceMinor != null }.map { a -> balanceSeries(a, rows.filter { it.accountName == a.name && it.masked == a.masked }) }), epf)
        }
    }
}

/**
 * Net worth as it is drawn: the headline and the parts set beside it, in whole rupees (kept in paise, so every figure here ends in
 * 00). Each part is the sum of the rows its own page lists, as those read ([Rounded.total]), and [totalMinor] is the parts added
 * up, never the exact total rounded on its own. ₹100.50 in bank, ₹200.50 invested and ₹50.49 on cards read 101, 201 and 50, so the
 * headline reads 252; the exact ₹250.51 would read 251, and an app that says it adds up would not. Home, the net worth page, the
 * widget and anything else that shows these figures takes them from here. Only what is drawn is rounded: the paise the ledger
 * holds are untouched ([NetWorth.totalMinor]).
 */
data class NetWorthShown(val bankMinor: Long, val investedMinor: Long, val owedMinor: Long, val heldOnCardsMinor: Long = 0, val providentMinor: Long = 0) {
    /** In bank + Investments − On cards, plus a provident fund balance and what cards hold for the owner, each as it reads. */
    val totalMinor: Long get() = bankMinor + investedMinor + providentMinor + heldOnCardsMinor - owedMinor

    /**
     * Every line that goes into [totalMinor], signed as it counts, so they add up to it exactly. What cards hold for the owner (a
     * refund or an overpayment, [CardBalance.heldMinor]) is a line only when there is some: it is in the headline, so it is said.
     */
    fun lines(): List<Pair<String, Long>> = listOfNotNull(
        IN_BANK to bankMinor, INVESTED to investedMinor, (PROVIDENT to providentMinor).takeIf { providentMinor != 0L }, (HELD_ON_CARDS to heldOnCardsMinor).takeIf { heldOnCardsMinor != 0L }, ON_CARDS to -owedMinor)

    /** Said under the headline where only the three tiles sit beneath it (Home), so tiles and headline still add up when a card is in credit. */
    fun heldNote(): String? = listOfNotNull(
        "${Money.plain(heldOnCardsMinor)} held for you on cards".takeIf { heldOnCardsMinor != 0L }, "${Money.plain(providentMinor)} in provident fund".takeIf { providentMinor != 0L },
    ).takeIf { it.isNotEmpty() }?.let { "Includes " + it.joinToString(" and ") }

    companion object {
        // "Investments" is what they are worth now. "Invested" is not used for it: on the Investments page that word named what was
        // put in, a different figure, and the two were read as one. What was put in is "Amount invested" or "put in", everywhere.
        const val IN_BANK = "In bank"; const val INVESTED = "Investments"; const val ON_CARDS = "On cards"; const val HELD_ON_CARDS = "Held for you on cards"; const val PROVIDENT = "Provident fund"

        /**
         * From the exact paise: each known bank balance, each holding's value, each card's debt and what each card in credit holds
         * for the owner ([heldParts]), as their pages list them. A part with no rows is nothing. Two cards holding ₹10.50 and ₹20.50
         * read ₹11 and ₹21 on the Cards page, so the line here reads ₹32; the two added first and rounded once read ₹31. Where only
         * the one figure is to hand ([heldOnCardsMinor]) it stands as a single row.
         */
        fun of(bankParts: Iterable<Long> = emptyList(), investedParts: Iterable<Long> = emptyList(), owedParts: Iterable<Long> = emptyList(), heldOnCardsMinor: Long = 0,
            heldParts: Iterable<Long> = listOf(heldOnCardsMinor), providentParts: Iterable<Long> = emptyList()): NetWorthShown =
            NetWorthShown(Rounded.total(bankParts), Rounded.total(investedParts), Rounded.total(owedParts), Rounded.total(heldParts), Rounded.total(providentParts))
    }
}

/**
 * What a card's balance means for its owner: one rule for the Cards page, Home, net worth and Ask, so no two of them can say a
 * different amount is owed. The ledger keeps a card's balance negative while money is owed on it. A positive balance (after a
 * refund or a payment of more than was due) is money the card holds for the owner: it is never shown or added up as an amount
 * outstanding, and it is counted with what the owner has.
 */
object CardBalance {
    /** What is owed on a card whose balance is [balanceMinor]: nothing when the card is in credit. */
    fun owedMinor(balanceMinor: Long): Long = maxOf(0L, -balanceMinor)
    /** What a card in credit holds for the owner: nothing while money is owed on it. */
    fun heldMinor(balanceMinor: Long): Long = maxOf(0L, balanceMinor)
}

/**
 * What investments are worth, and how many of them are not at today's price: [olderPrice] are in the figure at a price older than today's; [notValued] are not in it.
 * [parts] are the figures the Investments page lists, which add up to [valueMinor]. [unchecked] of the [notValued] have never had
 * their price checked at all, so a figure for them may still be on its way.
 */
class InvestedValue(val valueMinor: Long, val olderPrice: Int, val notValued: Int, val parts: List<Long> = listOf(valueMinor), val unchecked: Int = 0,
    /** Those of [parts] that are shares or ETFs; the rest are mutual funds. */
    val listedParts: List<Long> = emptyList()) {
    companion object {
        /**
         * Purchases read from email, counted as the Investments page counts them ([app.passbook.prices.Valuation.Holding.counted]): a
         * fund whose price is old is valued at that last price and said to be, never left out unsaid.
         */
        fun of(p: app.passbook.prices.Valuation.Portfolio): InvestedValue = p.holdings.filter { it.counted }.let { counted ->
            // No price row at all is a fund never checked; a row with no price in it is a check that was made and got nothing.
            InvestedValue(counted.sumOf { it.valueMinor!! }, p.older.size, p.holdings.size - counted.size, counted.map { it.valueMinor!! }, p.holdings.count { !it.counted && it.price == null }) }
    }
}

@Composable
fun rememberNetWorth(dao: PassbookDao, accounts: List<Account>, rows: List<TxnRow>): NetWorth {
    val host = LocalContext.current.applicationContext as PassbookApp
    val sdao = remember(host) { host.statements.dao() }
    val heldRead by remember(sdao) { sdao.latestHoldings() }.collectAsStateWithLifecycle<List<app.passbook.statements.Holding>?>(null)
    val held = heldRead.orEmpty()
    // Read as a list, so "not read yet" (null) is told from "no statement" (empty): the statement's date decides how each holding
    // is valued and which purchases came after it, and a figure worked out before it is known is a different one for a moment.
    val heldDocRead by remember(sdao) { sdao.latestHoldingsDoc().map { listOfNotNull(it) } }.collectAsStateWithLifecycle<List<app.passbook.statements.StatementDoc>?>(null)
    val heldDoc = heldDocRead?.firstOrNull()
    val buysRead by remember(dao) { dao.fundBuys() }.collectAsStateWithLifecycle<List<app.passbook.data.FundBuy>?>(null)
    val buys = buysRead.orEmpty()
    val pricesRead by remember(host) { host.db.priceDao().prices() }.collectAsStateWithLifecycle<List<app.passbook.prices.FundPrice>?>(null)
    val prices = pricesRead.orEmpty()
    val entered by HeldValues.all.collectAsStateWithLifecycle()
    val ready = heldRead != null && heldDocRead != null && buysRead != null && pricesRead != null
    val names by app.passbook.statements.HoldingNames.names.collectAsStateWithLifecycle()
    val epf by remember(sdao) { sdao.epf() }.collectAsStateWithLifecycle(emptyList())
    return remember(accounts, rows, held, heldDoc, buys, prices, entered, ready, names, epf) {
        NetWorth.assemble(accounts, rows, held, heldDoc, buys, prices, entered, MoneyTime.today(), names, epf).also { it.ready = ready }
    }
}

/**
 * How a change in the bank balance over a period reads in its pill, and how the pill is coloured ([DeltaPill]: true is a gain, null
 * is neither). More in the bank is a gain. Less is ordinary spending and is never drawn as a loss: it keeps its arrow, in the plain
 * ink colour. A change that reads as no rupees is neither and has no arrow: it was drawn "▲ ₹0" in the gain colour, a gain where
 * there was none.
 */
internal object BankChange {
    fun up(changeMinor: Long): Boolean? = if (changeMinor > 0 && Money.rupees(changeMinor) > 0) true else null
    fun words(changeMinor: Long): String = when {
        Money.rupees(changeMinor) == 0L -> "No change"
        changeMinor > 0 -> "▲ " + Money.plain(changeMinor)
        else -> "▼ " + Money.plain(-changeMinor)
    }
}

/** A figure with its label above, for a strip of supporting numbers. A [tint] puts a small dot of that colour before the label. */
@Composable
internal fun Stat(value: Long?, label: String, modifier: Modifier = Modifier, tint: androidx.compose.ui.graphics.Color? = null, unknown: Boolean = false) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (tint != null) Box(Modifier.padding(end = 6.dp).width(8.dp).height(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(tint))
            T(label, PbType.caption, LocalPb.current.inkMuted, maxLines = 1)
        }
        // Not known is a dash, never ₹0 and never the loading shimmer, which would promise a figure that is not coming.
        if (unknown) T("—", PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), LocalPb.current.inkMuted, Modifier.padding(top = 2.dp).semantics { contentDescription = "Not known" })
        else PendingAmount(value, PbType.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), Modifier.padding(top = 2.dp), showPaise = false)
    }
}

/**
 * The first thing on Home, set alone on the page and centred: net worth, and how the bank side has moved lately.
 * The whole block opens the net worth page, where the line and every part of the figure are.
 */
@Composable
fun NetWorthCard(n: NetWorth, onClick: () -> Unit) {
    val c = LocalPb.current
    val recent = androidx.compose.runtime.remember(n.history) { dailyClose(n.history).let { h -> h.lastOrNull()?.let { last -> h.filter { it.at >= last.at - 90L * 86_400_000L } }.orEmpty() } }
    val change = if (recent.size > 1) recent.last().value - recent.first().value else null
    Column(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open net worth", onClick = onClick).padding(top = PbSpace.s5, bottom = PbSpace.s3),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        T("Net worth", PbType.control, c.inkMuted)
        Amount(n.totalShownMinor, PbType.amountDisplay, Modifier.padding(top = PbSpace.s1, start = PbSpace.s2, end = PbSpace.s2), showPaise = false)
        n.headlineNote()?.let { T(it, PbType.caption, c.inkMuted, maxLines = 2) }
        if (change != null) {
            val up = BankChange.up(change) == true
            // Less in the bank is ordinary spending, never drawn as a loss: a fall, like no change at all, is in the plain ink colour.
            Row(
                Modifier.padding(top = PbSpace.s3).clip(androidx.compose.foundation.shape.CircleShape).background(if (up) c.gainSoft else c.surfaceRaised).padding(horizontal = PbSpace.s3, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T(BankChange.words(change), PbType.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontFeatureSettings = "tnum"), if (up) c.gain else c.ink, maxLines = 1)
                T("  in bank since ${Dates.dayMonth(recent.first().at)}", PbType.caption, c.ink.copy(alpha = 0.78f), maxLines = 1)
            }
        }
    }
}

/**
 * What net worth is made of: in the bank, invested, owed on cards. One strip on the page under the figure, ruled into three, each part opening the page that
 * explains its figure. Along its top a thin bar draws the three to scale (what is owed beside what is held), in the colours of
 * the dots by each name, so the dots are its legend rather than decoration. The bar is left out when a part is not known or is
 * below zero, since it could not be drawn true. With large text the three wrap as tiles instead ([Tiles]), since three columns
 * would cut their names.
 */
@Composable
fun NetWorthParts(n: NetWorth, openBank: () -> Unit, openInvest: () -> Unit, openCards: () -> Unit) {
    val c = LocalPb.current
    val parts = n.tiles().zip(listOf(openBank, openInvest, openCards))
    val tints = listOf(c.gain, c.accentBase, c.loss)
    fun unknown(i: Int, label: String, value: Long?) = value == null && !(label == NetWorthShown.INVESTED && n.investedPending)
    if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) {
        Tiles { parts.forEachIndexed { i, (lv, open) -> Tile(open) { Stat(lv.second, lv.first, tint = tints[i], unknown = unknown(i, lv.first, lv.second)) } } }
        return
    }
    // No box of its own: the parts are the anatomy of the figure above them, so they sit on the page as part of it.
    Column(Modifier.fillMaxWidth()) {
        val values = parts.map { it.first.second }
        if (values.all { it != null && it >= 0 } && values.sumOf { it!! } > 0) PartsBar(values.map { it!! }, tints, Modifier.padding(start = PbSpace.s4, end = PbSpace.s4, top = PbSpace.s4))
        Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            parts.forEachIndexed { i, (lv, open) ->
                if (i > 0) Box(Modifier.padding(vertical = PbSpace.s3).width(1.dp).fillMaxHeight().background(c.hairline))
                Stat(lv.second, lv.first, Modifier.weight(1f).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = open)
                    .padding(start = if (i == 0) PbSpace.s4 else PbSpace.s3, end = PbSpace.s2, top = PbSpace.s3, bottom = PbSpace.s3), tint = tints[i], unknown = unknown(i, lv.first, lv.second))
            }
        }
    }
}

/**
 * Parts of a whole as one thin bar, each in its own colour, with a hairline of the card between them. A part too small to see is
 * still given a sliver, so nothing that is there is drawn as absent. Silent: the figures beside it say the same in words.
 */
@Composable
private fun PartsBar(values: List<Long>, tints: List<androidx.compose.ui.graphics.Color>, modifier: Modifier = Modifier) {
    val total = values.sum().toFloat()
    // Drawn out from the left once, when Home first shows the figures; with animations removed it is simply there.
    val calm = reducedMotion()
    val grown = remember { androidx.compose.animation.core.Animatable(if (calm) 1f else 0f) }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (!calm) grown.animateTo(1f, androidx.compose.animation.core.tween(PbMotion.long, easing = PbMotion.standard)) }
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(6.dp).unspoken()) {
        val gap = 2.dp.toPx(); val min = 3.dp.toPx()
        val shown = values.filter { it > 0 }.size
        val room = size.width - gap * (shown - 1).coerceAtLeast(0)
        var x = 0f
        values.forEachIndexed { i, v ->
            if (v <= 0L) return@forEachIndexed
            val w = maxOf(room * (v / total), min)
            val end = minOf(x + w, size.width * grown.value)
            if (end > x) drawRoundRect(tints[i], androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(end - x, size.height), androidx.compose.ui.geometry.CornerRadius(size.height / 2))
            x += w + gap
        }
    }
}

/**
 * A row of supporting tiles under a page's hero, as on Home: three to a line when they fit. With large text a tile would cut its
 * own name ("On car…"), so they wrap to a second line instead.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Tiles(content: @Composable androidx.compose.foundation.layout.FlowRowScope.() -> Unit) {
    // One container holding the figures, as Gemini groups related rows, rather than a box per figure: three boxes of label, number
    // and caption side by side was the most template-like thing on these pages.
    val c = LocalPb.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.lg)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().clip(shape).background(c.glass).padding(vertical = PbSpace.s1),
        maxItemsInEachRow = 3, content = content)
}

/** One figure of [Tiles]: a place in the shared container that opens [onClick]. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun androidx.compose.foundation.layout.FlowRowScope.Tile(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = LocalPb.current
    val tileMin = 104.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
    Column(
        Modifier.weight(1f).widthIn(min = tileMin).clip(androidx.compose.foundation.shape.RoundedCornerShape(PbRadius.md))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3),
        content = content,
    )
}


private val netWorthDay: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)

private enum class Range(val label: String, val days: Long?) { M1("1M", 30), M6("6M", 182), Y1("1Y", 365), All("All", null) }

/**
 * Net worth in full. From the top: the figure with how it changed since the last recorded day and this month, and the day its
 * prices are for; a line over time of net worth, of what is owned or of what is owed; what is owned, by kind, each with its share;
 * the accounts behind the bank figure; and what is owed, card by card. Every row leads to the page that explains its figure, and
 * the parts add up to the headline.
 */
@Composable
fun NetWorthScreen(dao: PassbookDao, onBack: () -> Unit, openAccount: (Long) -> Unit, openCards: () -> Unit, openInvest: () -> Unit) {
    val host = LocalContext.current.applicationContext as PassbookApp
    val loadedAccounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle<List<Account>?>(null)
    val loadedRows by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle<List<TxnRow>?>(null)
    val accounts = loadedAccounts.orEmpty(); val rows = loadedRows.orEmpty()
    val n = rememberNetWorth(dao, accounts, rows)
    val recorded by remember(host) { host.db.netWorthDao().days() }.collectAsStateWithLifecycle<List<app.passbook.data.NetWorthDay>?>(null)
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    val priced by app.passbook.prices.DailyPrices.status.collectAsStateWithLifecycle()
    // Each holdings statement that was read: the day it is for and the total it printed, as the Investments page draws them.
    val statements = remember(docs) {
        docs.filter { it.accountKind == app.passbook.statements.Statements.HOLDINGS && it.status == app.passbook.statements.StatementDoc.READ && it.rows > 0 }.mapNotNull { d ->
            val day = d.periodTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            TrendPoint(day.atTime(18, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli(), d.closingMinor ?: return@mapNotNull null)
        }
    }
    // Investments are part of the figure: until they are read it is not drawn, as on Home, or it would open a moment short of them.
    val cardBills = CardBills.of(rememberCards(dao), remember { MoneyTime.today() })
    NetWorthPage(n, accounts, recorded.orEmpty(), statements, priced, remember { MoneyTime.today() }, cardBills = cardBills, loaded = loadedAccounts != null && loadedRows != null && recorded != null && n.ready,
        onBack = onBack, openAccount = openAccount, openCards = openCards, openInvest = openInvest)
}

/** The net worth page drawn from what [NetWorthScreen] read: no database and no clock of its own, so it can be drawn and checked as it is. */
@Composable
internal fun NetWorthPage(
    n: NetWorth, accounts: List<Account>, days: List<app.passbook.data.NetWorthDay>, statements: List<TrendPoint>, priced: app.passbook.prices.DailyPrices.Status, today: LocalDate,
    loaded: Boolean = true, onBack: () -> Unit = {}, openAccount: (Long) -> Unit = {}, openCards: () -> Unit = {}, openInvest: () -> Unit = {},
    /** What each card's latest statement still asks for and by when, as the Cards and Bills pages give it. */
    cardBills: List<CardBill> = emptyList(),
) {
    val c = LocalPb.current
    var range by rememberSaveable { mutableStateOf(Range.M6) }
    var line by rememberSaveable { mutableStateOf(NetWorthLog.Line.Net) }
    var held by remember { mutableStateOf<TrendPoint?>(null) }
    // One point per day, the day's closing balance: money passing through within a day is not a change in what you have.
    val daily = remember(n.history) { dailyClose(n.history) }
    val now = when (line) { NetWorthLog.Line.Net -> n.totalShownMinor; NetWorthLog.Line.Assets -> n.assetsShownMinor; NetWorthLog.Line.Owed -> n.owedShownMinor }
    val series = remember(days, line, today, now, daily, statements) { NetWorthLog.series(days, line, today, now, System.currentTimeMillis(), daily, statements) }
    val shown = remember(series, range) { series.points.lastOrNull()?.let { last -> range.days?.let { d -> series.points.filter { it.at >= last.at - d * 86_400_000L } } ?: series.points }.orEmpty() }

    Screen(c.toneHome, "Net worth", root = false, onBack = onBack) {
        if (!loaded) { pageSkeleton(); return@Screen }
        item(key = "hero") {
            PageHero(held?.let { "${line.label} · ${Dates.dayMonth(it.at)}" } ?: "Everything you have, less what you owe", below = {
                // Not while a finger is on the chart: the figure is then that day's, and today's notes are not about it.
                if (held == null) {
                    // Which holdings the figure leaves out or holds at an older price, in Home's words under the same figure.
                    n.headlineNote()?.let { T(it, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s1), maxLines = 2) }
                    val since = NetWorthLog.sinceLast(days, today, n.totalShownMinor)
                    val month = NetWorthLog.thisMonth(days, today, n.totalShownMinor)
                    // Coloured as a bank balance's change is ([BankChange]): a rise is a gain, a fall is in the plain ink colour, no change is neither.
                    if (since != null) NetWorthLog.words(since).let { (strong, rest) -> DeltaPill(strong, rest, up = BankChange.up(since.minor), modifier = Modifier.padding(top = PbSpace.s3)) }
                    else T(NetWorthLog.FIRST_DAY, PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s3))
                    if (month != null && month.since != since?.since) NetWorthLog.words(month).let { (strong, rest) -> T("$strong this month, $rest", PbType.caption, c.inkMuted, Modifier.padding(top = PbSpace.s2)) }
                    // The day the prices in the figure are for. End-of-day prices, so never "live".
                    if (priced.checkedAt != null && n.investedShownMinor != 0L) T(app.passbook.prices.DailyPrices.line(priced), PbType.caption, if (priced.error != null) c.stale else c.inkFaint, Modifier.padding(top = PbSpace.s2))
                }
            }) { Amount(held?.value ?: n.totalShownMinor, PbType.amountHero, showPaise = false) }
        }
        item(key = "chart") {
            Card {
                T(line.title, PbType.cardTitle, c.inkMuted)
                // What the earlier part of the line is made of is said above it, so it is never read as more than it is.
                T(when {
                    shown.size < 2 -> "The line starts today: one point is added each day from here on."
                    series.filledBefore == today -> "Up to today: bank balances and holdings statements only, without card debt. Daily records, card debt included, start today."
                    series.filledBefore != null -> "Before ${series.filledBefore.format(netWorthDay)}: bank balances and holdings statements only. Card debt is in the line from that day, when daily records began."
                    line == NetWorthLog.Line.Owed -> "What cards said was owed, one point a day since daily records began."
                    else -> "One point a day, as this page showed it."
                }, PbType.caption, c.inkFaint, Modifier.padding(bottom = PbSpace.s3))
                if (shown.size > 1) TrendChart(shown, remember(shown, line) { Spoken.trend(line.label, shown) }, height = 220.dp, color = if (line == NetWorthLog.Line.Owed) c.loss else c.gain, onSelect = { held = it })
                // The span is the chart's own setting, so it sits in the chart (it was a second row of chips under the page).
                Segmented(Range.entries, range, { it.label }, { range = it; held = null }, Modifier.padding(top = PbSpace.s3))
            }
        }
        item(key = "line") {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                NetWorthLog.Line.entries.forEach { l -> ChoiceChip(l.label, l == line, { line = l; held = null }) }
            }
        }
        section("What you have")
        item(key = "classes") {
            val banks = accounts.filter { it.kind == "bank" }
            Card(padded = false) {
                n.assetClasses().forEachIndexed { i, a ->
                    if (i > 0) Rule(Modifier.padding(start = 68.dp))
                    val share = "${a.share}% of what you have"
                    when (a.label) {
                        NetWorth.BANK_ACCOUNTS -> ValueRow(a.label, (if (banks.size == 1) "1 account" else "${banks.size} accounts") + " · $share" + (if (n.unknown > 0) " · ${n.unknown} not known" else ""),
                            onClick = banks.singleOrNull()?.let { one -> { openAccount(one.id) } }, leading = { IconTile(Glyph.Bank, c.gain) },
                            trailing = { if (banks.isNotEmpty() && n.bankParts.isEmpty()) T("Not known", PbType.caption, c.inkMuted) else Amount(a.minor, PbType.rowAmount, showPaise = false) })
                        NetWorth.MUTUAL_FUNDS -> ValueRow(a.label, share + (priced.fundsDay?.let { " · NAV of ${it.format(netWorthDay)}" } ?: ""), onClick = openInvest, leading = { IconTile(Glyph.Chart, c.accentBase) },
                            trailing = { Amount(a.minor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                        NetWorth.SHARES -> ValueRow(a.label, share + (priced.sharesDay?.let { " · close of ${it.format(netWorthDay)}" } ?: ""), onClick = openInvest, leading = { IconTile(Glyph.Chart, c.stale) },
                            trailing = { Amount(a.minor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                        app.passbook.statements.Epf.LABEL -> ValueRow(a.label, share + (n.providentAsOn?.let { " · as on ${it.format(netWorthDay)}, from the passbook you added" } ?: " · from the passbook you added"),
                            leading = { IconTile(Glyph.Wallet, c.gain) }, trailing = { Amount(a.minor, PbType.rowAmount, showPaise = false) })
                        else -> ValueRow(a.label, "After a refund, or a payment of more than was due · $share", onClick = openCards, leading = { IconTile(Glyph.CardIcon, c.gain) },
                            trailing = { Amount(a.minor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
                    }
                }
                // Funds held with no figure yet: said here, where the figure would be, never as ₹0.
                if (n.investedFigureMinor == null) {
                    Rule(Modifier.padding(start = 68.dp))
                    ValueRow("Investments", "From the ${n.investedFrom}" + n.priceNote(), onClick = openInvest, leading = { IconTile(Glyph.Chart, c.accentBase) }, trailing = {
                        if (!n.investedPending) T("—", PbType.rowAmount, c.inkMuted, Modifier.semantics { contentDescription = "Not known" }) else PendingAmount(null, PbType.rowAmount, showPaise = false)
                        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                    })
                }
            }
        }
        if (accounts.count { it.kind == "bank" } > 1) {
            section("Bank accounts")
            item(key = "banks") {
                Card(padded = false) {
                    accounts.filter { it.kind == "bank" }.forEachIndexed { i, a ->
                        if (i > 0) Rule(Modifier.padding(start = 68.dp))
                        ValueRow(bankOf(a), accountLine(a), onClick = { openAccount(a.id) }, leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                            if (a.balanceMinor != null) Amount(a.balanceMinor, PbType.rowAmount, showPaise = false) else T("Not known", PbType.caption, c.inkMuted)
                            LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                        })
                    }
                }
            }
        }
        section("What you owe")
        item(key = "owed") {
            val cards = NetWorthLog.owed(accounts)
            Card(padded = false) {
                cards.forEach { (a, owed) ->
                    // Of what is owed, how much the latest statement asks for and by when: the part with a date on it.
                    val bill = cardBills.firstOrNull { it.masked == a.masked && it.bank == bankOf(a) }
                    ValueRow(bankOf(a), accountLine(a) + (if (owed == 0L) " · nothing owed" else "") + (bill?.let { " · ${app.passbook.bills.Detector.rupees(it.dueMinor)} ${CardBills.words(it, today)}" } ?: ""), onClick = openCards, leading = { Logo(Brands.bank(a.name), a.name) }, trailing = {
                        if (owed != null) Amount(-owed, PbType.rowAmount, showPaise = false) else T("Not known", PbType.caption, c.inkMuted)
                        LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                    })
                    Rule(Modifier.padding(start = 68.dp))
                }
                ValueRow(if (cards.size > 1) "All cards" else "Card debt", if (n.owedMinor == 0L) "Nothing owed, or no card read yet" else "Counted against net worth", onClick = openCards,
                    leading = { IconTile(Glyph.CardIcon, c.loss) }, trailing = { Amount(-n.owedShownMinor, PbType.rowAmount, showPaise = false); LineIcon(Glyph.Chevron, c.inkFaint, 20.dp) })
            }
        }
        item(key = "rule") {
            T("Net worth is the bank balances the app knows, plus investments from the ${n.investedFrom}${n.priceNote()}, less what cards say is owed." +
                (if (n.unknown > 0) " ${n.unknown} account${if (n.unknown == 1) " has" else "s have"} no known balance and ${if (n.unknown == 1) "is" else "are"} left out." else "") +
                (if (n.cardCreditMinor > 0) " Money a card holds for you after a refund counts with what you have." else "") +
                (if (n.providentMinor > 0) " A provident fund balance is as its passbook stated it and moves only when a newer passbook is added." else "") +
                " Loans, deposits and property are not read yet, so none is counted." + (if (n.providentMinor == 0L) " A provident fund is counted once its EPF passbook is added in Settings, under Gmail and statements." else ""), PbType.caption, c.inkMuted, Modifier.padding(horizontal = PbSpace.s1))
        }
    }
}

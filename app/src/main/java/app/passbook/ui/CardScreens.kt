package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.ui.unit.em
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.PassbookApp
import app.passbook.data.Account
import app.passbook.data.PaidInto
import app.passbook.data.PassbookDao
import app.passbook.data.TxnRow
import app.passbook.statements.CardFacts
import app.passbook.statements.StatementDoc
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dm = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

enum class CardStanding { NoStatement, NothingDue, Paid, Due, Overdue }

/**
 * The moment a card's balance is true at. The balance counts every payment on the card and every bill paid into it from a bank
 * account, so it is as new as the newest of those: never older than something it already counts. An account's own date can be
 * older (a bill paid from a bank does not move it), and a figure dated before a payment it includes reads as a different figure.
 */
internal object CardAsOf {
    /** [balanceAsOf]: when the account says its balance was worked out. [counted]: when each thing the balance counts was posted. */
    fun of(balanceAsOf: Long?, counted: Iterable<Long>): Long? = balanceAsOf?.let { at -> maxOf(at, counted.maxOrNull() ?: at) }
}

/**
 * One credit card with everything known about it: the account, its transactions, and what its statements say.
 * All figures come from statements and transactions that were read; nothing is projected.
 */
class CardView(
    val account: Account, val rows: List<TxnRow>, val statements: List<Pair<StatementDoc, CardFacts>>, today: LocalDate, private val zone: ZoneId,
    /** Card-bill payments seen on a bank account and not on the card itself, which still count towards the bill. */
    private val bankPayments: List<TxnRow> = emptyList(),
) {
    val latest: CardFacts? = statements.firstOrNull()?.second
    val name: String = latest?.product ?: (bankOf(account) + " card")
    /** What is owed on the card ([CardBalance.owedMinor]): nothing when it is in credit. Null when its balance is not known. */
    val owedMinor: Long? = account.balanceMinor?.let(CardBalance::owedMinor)
    /** What the card holds for the owner when it is in credit, shown in place of an amount outstanding; null otherwise. */
    val heldMinor: Long? = account.balanceMinor?.let(CardBalance::heldMinor)?.takeIf { it > 0 }
    private fun after(day: LocalDate?) = if (day == null) emptyList() else rows.filter { it.postedAt >= day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }
    /** Spending since the last statement closed, less refunds: on the card but not yet on a statement. */
    val unbilledMinor: Long = after(latest?.to).filter { !(it.amountMinor > 0 && it.isOwnTransfer) && it.categoryName != "Card payment" }.sumOf { -it.amountMinor }.coerceAtLeast(0)
    /** Payments into the card since the last statement was issued. */
    val paidSinceMinor: Long = (latest?.generated ?: latest?.to).let { from ->
        after(from).filter { it.amountMinor > 0 && !it.isRefund }.sumOf { it.amountMinor } +
            (if (from == null) 0L else bankPayments.filter { it.postedAt >= from.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }.sumOf { -it.amountMinor })
    }
    val remainingDueMinor: Long = ((latest?.totalDueMinor ?: 0L) - paidSinceMinor).coerceAtLeast(0)
    val standing: CardStanding = when {
        latest?.totalDueMinor == null -> CardStanding.NoStatement
        latest.totalDueMinor == 0L -> CardStanding.NothingDue
        remainingDueMinor == 0L -> CardStanding.Paid
        latest.dueDate != null && today.isAfter(latest.dueDate) -> CardStanding.Overdue
        else -> CardStanding.Due
    }
    val sentence: String = when (standing) {
        CardStanding.NoStatement -> "Waiting for a statement to be read"
        CardStanding.NothingDue -> "Nothing due on the ${latest?.to?.format(dm) ?: "last"} statement"
        CardStanding.Paid -> "Statement of ${latest?.to?.format(dm) ?: "last month"} paid" + if (paidSinceMinor > 0) " · ${Money.plain(paidSinceMinor)}" else ""
        CardStanding.Due -> "${Money.plain(remainingDueMinor)} due" + (latest?.dueDate?.let { " by ${it.format(dm)}" } ?: "")
        CardStanding.Overdue -> "${Money.plain(remainingDueMinor)} overdue since ${latest?.dueDate?.format(dm)}"
    }
    /** Share of the credit limit in use, 0..1, when the statement prints a limit. */
    val utilisation: Float? = latest?.limitMinor?.takeIf { it > 0 }?.let { limit -> ((owedMinor ?: 0L).toFloat() / limit).coerceAtLeast(0f) }   // can pass 1: over the limit is said as it is
    /** The same share as the whole percent the page says, half up ([percentHalfUp]): worked out from the paise, not from the bar's fraction. */
    val utilisedPercent: Int? = latest?.limitMinor?.takeIf { it > 0 }?.let { limit -> percentHalfUp((owedMinor ?: 0L).coerceAtLeast(0), limit) }
    /** When the figure on the card's face is true ([CardAsOf]); null when no balance is known. */
    val owedAsOf: Long? = CardAsOf.of(account.balanceAsOf.takeIf { account.balanceMinor != null }, rows.map { it.postedAt } + bankPayments.map { it.postedAt })
    /** The words over the figure on the card's face: what the figure is, and the day it is true on. */
    val heroLabel: String = (if (heldMinor != null) "Held for you" else "Outstanding") +
        (owedAsOf?.let { " · as of ${java.time.Instant.ofEpochMilli(it).atZone(zone).format(dm)}" } ?: "")

    companion object {
        /**
         * The Cards page's "Total outstanding": what each card below owes, as it is shown. A card in credit adds nothing, so this is
         * the figure net worth takes off ([NetWorth.owedShownMinor]) and Home's cards widget shows ([cardsOwedMinor]).
         */
        fun outstandingMinor(cards: List<CardView>): Long = Rounded.total(cards.mapNotNull { it.owedMinor })

        /**
         * "Total outstanding" as the page draws it: [outstandingMinor], or null when there are cards and not one of them has a known
         * balance. Nothing known is not nothing owed, and Home's cards widget ([cardsOwedMinor]) and Ask say "not known" for it too.
         */
        fun outstandingShownMinor(cards: List<CardView>): Long? = if (cards.isNotEmpty() && cards.all { it.owedMinor == null }) null else outstandingMinor(cards)

        /**
         * The three figures the Cards page swipes between, each null while it is not known. What is due and what is unbilled are
         * known only from a statement: until one is read they are unknown, not zero.
         */
        fun summary(cards: List<CardView>): List<Pair<String, Long?>> {
            val read = cards.any { it.latest?.to != null }
            return listOf(
                "Total outstanding" to outstandingShownMinor(cards),
                "Due" to cards.filter { it.standing == CardStanding.Due || it.standing == CardStanding.Overdue }.sumOf { it.remainingDueMinor }.takeIf { read },
                "Unbilled" to cards.sumOf { it.unbilledMinor }.takeIf { read },
            )
        }
    }
}

@Composable
fun rememberCards(dao: PassbookDao): List<CardView> {
    val host = LocalContext.current.applicationContext as PassbookApp
    val accounts by androidx.compose.runtime.remember(dao) { dao.accounts() }.collectAsStateWithLifecycle(emptyList())
    val all by androidx.compose.runtime.remember(dao) { dao.allTxns() }.collectAsStateWithLifecycle(emptyList())
    val paid by androidx.compose.runtime.remember(dao) { dao.paidInto() }.collectAsStateWithLifecycle(emptyList())
    val docs by remember(host) { host.statements.dao().docs() }.collectAsStateWithLifecycle(emptyList())
    return remember(accounts, all, paid, docs) { cardViews(accounts, all, docs, paid, LocalDate.now(MoneyTime.zone), MoneyTime.zone) }
}

/**
 * When each card's figure is true, by account id, exactly as the card's own page dates it ([CardView.owedAsOf]): the cards are built
 * as that page builds them, so Home's widget and the account page cannot date a figure by a rule of their own. The statements are
 * left out, since the day does not depend on them.
 */
internal fun cardsAsOf(accounts: List<Account>, all: List<TxnRow>, paidInto: List<PaidInto>, today: LocalDate = LocalDate.now(MoneyTime.zone), zone: ZoneId = MoneyTime.zone): Map<Long, Long?> =
    cardViews(accounts, all, emptyList(), paidInto, today, zone).associate { it.account.id to it.owedAsOf }

/** Every card as the Cards page shows it, from the ledger as it was built. Pure, so what the page says is tested on its own. */
internal fun cardViews(accounts: List<Account>, all: List<TxnRow>, docs: List<StatementDoc>, paidInto: List<PaidInto>, today: LocalDate, zone: ZoneId,
    facts: (StatementDoc) -> CardFacts = CardFacts::of): List<CardView> {
    val cards = accounts.filter { it.kind == "card" }
    val cardDocs = docs.filter { it.accountKind == "card" && it.status == StatementDoc.READ }
    val paid = paidInto.groupBy({ it.card }, { it.txnId })
    return cards.map { a ->
        val mine = cardDocs.filter { d -> d.last4?.let { a.masked.endsWith(it) || it.endsWith(a.masked) } ?: (cards.size == 1) }
            .map { it to facts(it) }.sortedByDescending { it.second.to ?: LocalDate.MIN }
        // The card bills paid from a bank account that the ledger gave this card when it was built, the same ones its balance took
        // off: never guessed again here, so a bill paid from one bank's account into another bank's card is not given to the wrong card.
        val ids = paid["${a.name}|${a.masked}"].orEmpty().toSet()
        val fromBank = all.filter { it.id in ids && it.amountMinor < 0 }
        CardView(a, all.filter { it.accountName == a.name && it.masked == a.masked }, mine, today, zone, fromBank)
    }
}

/** The statement bars in words: "Totals of the last 3 statements, oldest first: 9,800 rupees, 12,400 rupees, 14,000 rupees." */
internal fun statementBarsSpoken(totals: List<Long>): String = when (totals.size) {
    0 -> "No statement totals yet"
    1 -> "The last statement's total: ${Spoken.amount(totals[0])}."
    else -> "Totals of the last ${totals.size} statements, oldest first: " + totals.joinToString(", ") { Spoken.amount(it) } + "."
}

/** Three figures to swipe between, with dots: what is owed in all, what is due now, and what is not yet billed. */
@Composable
private fun CardsSummary(cards: List<CardView>) {
    val c = LocalPb.current
    val pages = CardView.summary(cards)
    val state = rememberPagerState { pages.size }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(state, Modifier.fillMaxWidth()) { i ->
            Column(Modifier.fillMaxWidth().readAsOne().padding(vertical = PbSpace.s3), horizontalAlignment = Alignment.CenterHorizontally) {
                T(pages[i].first, PbType.body, c.inkMuted)
                val v = pages[i].second
                if (v != null) Amount(v, PbType.amountHero, Modifier.padding(top = PbSpace.s1), showPaise = false)
                else Box(Modifier.height(52.dp).padding(top = PbSpace.s1), contentAlignment = Alignment.Center) { T("Not known yet", PbType.section, c.inkMuted) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.clearAndSetSemantics { }) {
            repeat(pages.size) { i -> Box(Modifier.size(6.dp).clip(CircleShape).background(if (i == state.currentPage) c.ink else c.borderControl.copy(alpha = 0.5f))) }
        }
    }
}

/** The Cards page: the summary to swipe through, then each card as a row with where its statement stands beneath. */
@Composable
fun CardsScreen(dao: PassbookDao, onBack: () -> Unit, openCard: (Long) -> Unit) {
    val c = LocalPb.current
    val cards = rememberCards(dao)
    // "No cards yet" is said only once the ledger has had time to answer; until then the page holds its shape.
    val none = rememberMissing(cards.isNotEmpty())
    Screen(c.toneInvest, "Cards", root = false, onBack = onBack) {
        if (cards.isEmpty() && !none) { pageSkeleton(); return@Screen }
        if (cards.isEmpty()) {
            item(key = "none") { EmptyState(Glyph.CardIcon, "No cards yet", "A credit card appears here once one of its alerts or statements has been read.", PbData.hues(c)[2]) }
            return@Screen
        }
        item(key = "summary") { CardsSummary(cards) }
        items(cards.size, key = { "card-${cards[it].account.id}" }) { i ->
            val v = cards[i]
            Card(padded = false, onClick = { openCard(v.account.id) }) {
                ValueRow(v.name, Masked.digits(v.account.masked), leading = { Logo(Brands.bank(v.account.name), v.account.name) }, trailing = {
                    // A card in credit owes nothing: what it holds for the owner is shown instead, and said to be that.
                    if (v.heldMinor != null) Amount(v.heldMinor, PbType.rowAmount, showPaise = false, tint = c.gain, suffix = " in credit")
                    else if (v.owedMinor != null) Amount(v.owedMinor, PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint)
                    LineIcon(Glyph.Chevron, c.inkFaint, 20.dp)
                })
                Row(Modifier.fillMaxWidth().background(c.surfaceRaised).padding(horizontal = PbSpace.s4, vertical = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
                    T(v.sentence, PbType.body, if (v.standing == CardStanding.Overdue) c.stale else c.inkMuted, Modifier.weight(1f), maxLines = 1)
                    LineIcon(Glyph.Clock, if (v.standing == CardStanding.Overdue) c.stale else c.inkMuted, 20.dp)
                }
            }
        }
    }
}

/**
 * One bar per statement, oldest first, the newest picked out: how the bill has moved from month to month. A drawing says nothing
 * aloud, so whatever holds it says the same totals in one sentence ([statementBarsSpoken]) and names it for the eye ([statementBarsCaption]).
 */
@Composable
private fun StatementBars(totals: List<Long>, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Canvas(modifier.size(width = (totals.size.coerceAtLeast(1) * 14).dp, height = 36.dp)) {
        val peak = totals.maxOrNull()?.coerceAtLeast(1L)?.toFloat() ?: 1f
        val slot = size.width / totals.size.coerceAtLeast(1)
        totals.forEachIndexed { i, v ->
            val h = (v / peak * size.height).coerceAtLeast(4.dp.toPx())
            drawRoundRect(if (i == totals.lastIndex) c.ink else c.borderControl.copy(alpha = 0.7f), Offset(slot * i + slot * 0.2f, size.height - h), Size(slot * 0.6f, h), CornerRadius(slot * 0.2f))
        }
    }
}

/** Over the statement bars, for the eye: what the bars are. A screen reader hears [statementBarsSpoken] in its place. */
internal fun statementBarsCaption(count: Int): String = "Last $count statements"

/**
 * A purchase made [today] lands on the statement after the last one, taken as due a month after the last was: the day, and how
 * far off it is. An estimate, and labelled as one. Null once that day has come.
 */
internal fun boughtTodayDue(lastDue: LocalDate, today: LocalDate): Pair<String, String>? {
    val next = lastDue.plusMonths(1); val days = java.time.temporal.ChronoUnit.DAYS.between(today, next)
    return if (days > 0) next.format(dm) to (if (days == 1L) "in 1 day" else "in $days days") else null
}

/**
 * One fact about the statement: its label, and at the trailing edge its value with, when there is more to say, a second line under
 * it ("20 Jan" over "in 41 days"). The value keeps to its own width and the label has the rest, on two lines when it must; the row
 * keeps clear space above and below, so with the phone's text set large a label on two lines never touches the row after it.
 * Read in one stop: "Bought today, due about, 20 Jan, in 41 days".
 */
@Composable
private fun CardFact(label: String, value: String, more: String? = null) {
    val c = LocalPb.current
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).readAsOne().padding(vertical = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
        T(label, PbType.body, c.inkMuted, Modifier.weight(1f).padding(end = PbSpace.s3), maxLines = 2)
        Column(horizontalAlignment = Alignment.End) {
            T(value, PbType.bodyStrong.copy(fontFeatureSettings = "tnum"), c.ink, maxLines = 1)
            if (more != null) T(more, PbType.caption, c.inkMuted, maxLines = 1)
        }
    }
}

/** Where the latest statement stands, and its figures. Apart from the page, so its layout and what is heard of it are tested. */
@Composable
internal fun CardStatement(v: CardView, today: LocalDate) {
    val c = LocalPb.current
    val f = v.latest
    Card {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val totals = v.statements.take(6).mapNotNull { it.second.totalDueMinor }.asReversed()
            // One bar compares nothing, and bare bars with no words read as a sign (two of them, as "pause"). So bars are drawn from
            // two statements up, under words that say what they are; a screen reader hears the totals themselves, once.
            if (totals.size >= 2) {
                Column(Modifier.says(statementBarsSpoken(totals)), horizontalAlignment = Alignment.CenterHorizontally) {
                    T(statementBarsCaption(totals.size), PbType.caption, c.inkMuted, maxLines = 1)
                    Gap(PbSpace.s2)
                    StatementBars(totals)
                }
                Gap(PbSpace.s2)
            }
            T(v.sentence, PbType.bodyStrong, if (v.standing == CardStanding.Overdue) c.stale else c.ink, maxLines = 2)
        }
        if (f?.totalDueMinor != null) {
            Gap(PbSpace.s3); Rule(); Gap(PbSpace.s2)
            DetailAmount("Total due", f.totalDueMinor)
            f.minDueMinor?.let { DetailAmount("Minimum due", it) }
            f.dueDate?.let { CardFact("Due date", it.format(dm)) }
            // The cycle ahead, taken as one month on from the last: an estimate, and labelled as one.
            f.to?.let { CardFact("Next statement, about", it.plusMonths(1).format(dm)) }
            f.dueDate?.let { d -> boughtTodayDue(d, today)?.let { (day, away) -> CardFact("Bought today, due about", day, away) } }
            if (f.from != null && f.to != null) CardFact("Statement period", "${f.from.format(dm)} – ${f.to.format(dm)}")
            if (v.paidSinceMinor > 0) DetailAmount("Paid since", v.paidSinceMinor)
        }
    }
}

/**
 * One card in full, opened from the Cards page: the card with what is outstanding, how much of the limit is in use,
 * where the latest statement stands with its figures, what is not yet billed, and the card's transactions with a search box.
 * The clock opens the statement history.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CardDetailScreen(dao: PassbookDao, id: Long, onBack: () -> Unit, openTxn: (Long) -> Unit) {
    val c = LocalPb.current
    val v = rememberCards(dao).firstOrNull { it.account.id == id }
    var text by rememberSaveable { mutableStateOf("") }
    var history by remember { mutableStateOf(false) }

    val missing = rememberMissing(v != null)
    Screen(c.toneInvest, v?.name ?: if (missing) "Card" else " ", root = false, onBack = onBack, trailing = {
        if (v != null && v.statements.isNotEmpty()) androidx.compose.material3.FilledTonalIconButton(onClick = { history = true }, modifier = Modifier.semantics { contentDescription = "Statement history" },
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.surfaceRaised)) { LineIcon(Glyph.Clock, c.ink, 22.dp) }
    }) {
        if (v == null) { if (missing) item(key = "gone") { GoneCard("card") }; return@Screen }
        val f = v.latest
        item(key = "tile") {
            // The card itself: bank mark and digits along the top, the outstanding figure at the bottom.
            // Shaped and proportioned like the card in your wallet, washed in a colour of its own so two cards are told apart.
            val hue = PbData.hueFor(v.account.name, c)
            val face = androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.lerp(c.surface, hue, 0.55f), androidx.compose.ui.graphics.lerp(c.surface, hue, 0.14f)))
            // Read as the card is: its bank, its last digits, then what is outstanding, in one stop.
            Box(Modifier.fillMaxWidth().aspectRatio(1.586f).clip(RoundedCornerShape(PbRadius.lg)).background(c.surface).background(face).readAsOne().padding(PbSpace.s5)) {
                Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PbSpace.s2)) {
                    Logo(Brands.bank(v.account.name), v.account.name, size = 32.dp, modifier = Modifier.unspoken())
                    T(bankOf(v.account), PbType.bodyStrong, c.ink)
                }
                T(Masked.digits(v.account.masked), PbType.bodyStrong.copy(letterSpacing = 0.08.em, fontFeatureSettings = "tnum"), c.ink, Modifier.align(Alignment.TopEnd).padding(top = 6.dp))
                Column(Modifier.align(Alignment.BottomStart)) {
                    T(v.heroLabel, PbType.caption, c.ink.copy(alpha = 0.72f))
                    val shown = v.heldMinor ?: v.owedMinor
                    if (shown != null) Amount(shown, PbType.amountHero, showPaise = false) else T("—", PbType.amountHero, c.inkFaint)
                }
            }
        }
        val used = v.utilisation
        if (used != null && f?.limitMinor != null) item(key = "used") {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("${v.utilisedPercent ?: 0}% utilised", PbType.bodyStrong, modifier = Modifier.weight(1f))
                    InfoButton("Credit limit", listOf(
                        "Credit limit ${Money.plain(f.limitMinor)}" + (f.availableMinor?.let { ", of which ${Money.plain(it)} was available" } ?: "") + ", as printed on the statement of ${f.to?.format(dm) ?: "last month"}.",
                        "Utilised is what is outstanding now as a share of that limit.",
                    ))
                }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surfaceRaised)) {
                    Box(Modifier.fillMaxWidth(used.coerceIn(0.02f, 1f)).height(6.dp).clip(CircleShape).background(if (used > 0.6f) c.stale else c.gain))
                }
            }
        }
        item(key = "statement") { CardStatement(v, MoneyTime.today()) }
        item(key = "unbilled") {
            Card(padded = false) {
                ValueRow("Unbilled", f?.to?.let { "Spent since ${it.format(dm)}, not on a statement yet" } ?: "No statement read yet", trailing = {
                    if (f?.to != null) Amount(v.unbilledMinor, PbType.rowAmount, showPaise = false) else T("Not known yet", PbType.body, c.inkMuted)
                })
            }
        }
        if (v.rows.isNotEmpty()) {
            item(key = "search") { SearchField(text, { text = it }) }
            val found = v.rows.filter(LedgerQuery(text)::matches)
            val zone = MoneyTime.zone
            if (found.isEmpty()) item(key = "nothing") { T("Nothing matches.", PbType.caption, c.inkMuted) }
            found.take(80).groupBy { java.time.Instant.ofEpochMilli(it.postedAt).atZone(zone).toLocalDate() }.forEach { (day, list) ->
                item(key = "d-$day") { T(Dates.longDate(list.first().postedAt).substringBeforeLast(" "), PbType.caption, c.inkMuted, Modifier.padding(start = PbSpace.s1)) }
                item(key = "dc-$day") { Card(padded = false) { list.forEachIndexed { i, r -> if (i > 0) Rule(); TxnRowItem(r, onClick = { openTxn(r.id) }) } } }
            }
        }
    }

    if (history && v != null) androidx.compose.material3.ModalBottomSheet(onDismissRequest = { history = false }, containerColor = c.surface, contentColor = c.ink) {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = PbSpace.s5).padding(bottom = PbSpace.s6)) {
            Heading("Statements")
            Gap(PbSpace.s3)
            v.statements.forEachIndexed { i, (doc, facts) ->
                if (i > 0) Rule()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).readAsOne(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(if (facts.from != null && facts.to != null) "${facts.from.format(dm)} – ${facts.to.format(dm)}" else doc.subject, PbType.bodyStrong, maxLines = 1)
                        T((facts.dueDate?.let { "Due ${it.format(dm)}" } ?: "Due date not printed") + if (doc.balanced == true) " · adds up" else if (doc.balanced == false) " · does not add up" else "", PbType.caption, c.inkMuted, maxLines = 1)
                    }
                    if (facts.totalDueMinor != null) Amount(facts.totalDueMinor, PbType.rowAmount, showPaise = false) else T("—", PbType.rowAmount, c.inkFaint)
                }
            }
        }
    }
}

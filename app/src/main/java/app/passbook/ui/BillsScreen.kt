package app.passbook.ui

import app.passbook.data.MoneyTime
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.passbook.bills.Bill
import app.passbook.bills.BillState
import app.passbook.bills.BillStates
import app.passbook.bills.BillStatus
import app.passbook.bills.BillsDao
import app.passbook.bills.BillsUi
import app.passbook.bills.BillsViewModel
import app.passbook.bills.Detector
import app.passbook.bills.BillWords
import app.passbook.bills.Suggestion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---- Bills: overdue, upcoming, paid this cycle, then suggestions ----

/**
 * The list's data lives in a view model tied to this screen's navigation entry. That is what keeps the
 * scroll position on returning from a bill: the rows are already there on the first frame, so the
 * saved position of the list inside `Screen` can be restored instead of being clamped to an empty list.
 */
@Composable
fun BillsScreen(dao: BillsDao, onBack: (() -> Unit)?, openBill: (Long) -> Unit, onAdd: () -> Unit = {}, openCards: (() -> Unit)? = null) {
    val c = LocalPb.current
    val vm: BillsViewModel = viewModel(factory = BillsViewModel.factory(dao))
    val loaded: BillsUi? by vm.ui.collectAsStateWithLifecycle()
    var showIgnored by rememberSaveable { mutableStateOf(false) }
    val ui = loaded
    // What each card's latest statement still asks for, read as the Cards page reads it. A page shown outside the app (a test)
    // has no ledger to ask, and lists none.
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as? app.passbook.PassbookApp
    val statements = if (host == null) emptyList() else CardBills.of(rememberCards(host.db.dao()), MoneyTime.today())
    // Each card's bill once: from its statement, or with no statement listed from a bill tracked on the payments made to the card.
    val cards = ui?.let { CardBills.listed(it, statements) }
    val cardBills = cards?.bills ?: statements

    Screen(c.toneNeutral, "Bills", root = onBack == null, onBack = onBack, trailing = {
        androidx.compose.material3.FilledTonalIconButton(onClick = onAdd, modifier = Modifier.size(PbSpace.s8).semantics { contentDescription = "Add a bill" },
            colors = androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors(containerColor = c.surfaceRaised)) { LineIcon(Glyph.Plus, c.ink, 22.dp) }
    }) {
        item(key = "summary") { BillsSummary(ui, cardBills) }
        if (ui == null) {
            // Same shape as a bill card, so the list does not jump when the first read lands.
            item(key = "loading") { Card { Box(Modifier.fillMaxWidth().heightIn(min = 112.dp)) { T("Reading bills", PbType.caption, c.inkFaint) } } }
            return@Screen
        }

        // Not when the card above already asks for the suggestions to be added (some fall due within the month): the same words
        // twice, one card under the other.
        if (ui.active.isEmpty() && ui.suggestions.none { !it.nextDue.isAfter(ui.today.plusDays(BillsUi.HORIZON_DAYS)) }) item(key = "empty") { EmptyBills(ui, Modifier.animateItem()) }


        // Which section a bill sits in is the model's to say ([BillsUi.sections]), from the same rule as the totals above.
        ui.sections.forEach { section ->
            header(section.title)
            items(section.rows, key = { "bill-${it.state.bill.id}" }) { row -> BillCard(row, onClick = { openBill(row.state.bill.id) }, Modifier.animateItem()) }
        }

        if (cards != null) {
            header("Card bills")
            items(cards.bills, key = { "card-${it.name}-${it.masked}" }) { b -> CardBillCard(b, ui.today, if (b.billId == null) openCards else ({ openBill(b.billId) }), Modifier.animateItem()) }
            // A bill tracked on the payments made to a card and not listed above is still there to open, with no amount claimed for it.
            if (cards.aside.isNotEmpty()) item(key = "card-bills-aside") {
                Card(Modifier.animateItem(), padded = false) {
                    cards.aside.forEachIndexed { i, s -> if (i > 0) Rule(); ListRow(s.bill.name, caption = CardBills.asideWords(s, statements.isNotEmpty(), ui.today), onClick = { openBill(s.bill.id) }) }
                }
            }
            item(key = "card-bills-note") { T(cards.note, PbType.caption, c.inkMuted, Modifier.animateItem()) }
        }

        // The same bills and card bills by day, after the lists they come from: one month at a time, with the arrows to move.
        if (ui.active.isNotEmpty() || cardBills.isNotEmpty()) item(key = "calendar") { DueCalendarCard(ui.active, CardBills.onCalendar(cardBills), ui.today, openBill, Modifier.animateItem()) }

        // A suggestion made from payments to a card is offered only while no card's statement is listed: the statement is that bill.
        val suggestions = ui.suggestions + (if (statements.isEmpty()) ui.cardSuggestions else emptyList())
        if (suggestions.isNotEmpty()) {
            header("Suggestions")
            items(suggestions, key = { "sug-${it.key}" }) { s ->
                SuggestionCard(s, ui.today, onAdd = { vm.add(s) }, onIgnore = { vm.ignore(s) }, Modifier.animateItem())
            }
        }

        if (ui.ignored.isNotEmpty()) {
            item(key = "ignored") {
                Card(Modifier.animateItem().animateContentSize(), padded = false) {
                    ListRow(
                        "Ignored · ${ui.ignored.size}",
                        Modifier.semantics { stateDescription = if (showIgnored) "Expanded" else "Collapsed" },
                        caption = if (showIgnored) "Tap one to restore it as a bill" else "Not treated as recurring. Tap to show.",
                        onClick = { showIgnored = !showIgnored },
                    )
                    if (showIgnored) ui.ignored.forEach { s ->
                        Rule()
                        ListRow(s.bill.name, caption = "${BillWords.rhythm(s)} · ${Detector.rupees(s.bill.expectedAmountMinor)}", onClick = { openBill(s.bill.id) })
                    }
                }
            }
        }


    }
}

/**
 * The bills the owner tracks, each as the Bills page works it out, for the other pages that count them (Regular money, the budget).
 * Null until they are read. A page shown outside the app (a test) has no bills to ask for, and gets none.
 */
@Composable
internal fun rememberTrackedBills(today: LocalDate): List<BillState>? {
    val host = androidx.compose.ui.platform.LocalContext.current.applicationContext as? app.passbook.PassbookApp ?: return emptyList()
    val dao = androidx.compose.runtime.remember(host) { host.db.billsDao() }
    val bills by androidx.compose.runtime.remember(dao) { dao.bills() }.collectAsStateWithLifecycle(null as List<Bill>?)
    val paid by androidx.compose.runtime.remember(dao) { dao.outgoing() }.collectAsStateWithLifecycle(null as List<app.passbook.bills.BillTxn>?)
    return androidx.compose.runtime.remember(bills, paid, today) {
        val all = bills; val out = paid
        if (all == null || out == null) null else BillStates.all(all, out, today, MoneyTime.zone).filter { it.bill.status == Bill.ACTIVE }
    }
}

private fun LazyListScope.header(title: String) = item(key = "bills-sec-$title") {
    Heading(title, modifier = Modifier.animateItem().padding(top = PbSpace.s3))
}

/**
 * A card statement with something still to pay, as Bills lists it. It is read-only here and taken from the Cards page's own
 * figures ([CardView]), so the two pages give the same amount and the same date. [status] comes from the rule every bill uses.
 * [billId] is set when it is not from a statement: a bill the owner tracks on the payments made to the card, listed in the
 * statement's place while none is ([CardBills.listed]).
 */
data class CardBill(val name: String, val bank: String, val masked: String, val dueMinor: Long, val dueDate: LocalDate?, val status: BillStatus, val billId: Long? = null)

object CardBills {
    /** Cards whose latest statement still has an amount to pay, the soonest due date first. A card that is paid, owes nothing or has no statement read is left out. */
    fun of(cards: List<CardView>, today: LocalDate): List<CardBill> = cards
        .filter { it.standing == CardStanding.Due || it.standing == CardStanding.Overdue }
        .map { v -> CardBill(v.name, bankOf(v.account), v.account.masked, v.remainingDueMinor, v.latest?.dueDate, v.latest?.dueDate?.let { BillStates.statusOf(it, today, paid = false) } ?: BillStatus.Upcoming) }
        .sortedBy { it.dueDate ?: LocalDate.MAX }

    /** Card bills as the calendar places them: each on its due date, at what is still to pay. One whose statement printed no due date has no day to sit on. */
    fun onCalendar(cards: List<CardBill>): List<app.passbook.bills.DueCalendar.Other> = cards.mapNotNull { b ->
        b.dueDate?.let { app.passbook.bills.DueCalendar.Other("${b.bank} card", b.dueMinor, it, app.passbook.bills.DueCalendar.Kind.Card, late = b.status == BillStatus.Overdue) } }

    /** "due in 9 days, 20 Dec" or "was due 2 days ago, 9 Dec". A statement that printed no due date says so. */
    fun words(b: CardBill, today: LocalDate): String =
        b.dueDate?.let { BillStates.dueWords(java.time.temporal.ChronoUnit.DAYS.between(today, it)) + ", " + BillWords.date(it, today) } ?: "due date not printed on the statement"

    /** What the "Card bills" section holds: the card bills listed, the tracked ones set [aside] and only named, and the line under them. */
    data class Listed(val bills: List<CardBill>, val aside: List<BillState>, val note: String)

    const val FROM_STATEMENTS = "From each card's latest statement, less what has been paid since. They are kept on the Cards page and are not in the figure at the top."
    const val FROM_PAYMENTS = "Tracked from the payments made to each card, as no card statement with an amount to pay has been read. Card bills are not in the figure at the top."

    /**
     * A card's bill is listed once. [statements] are what the cards themselves ask for, so they are listed whenever there are
     * any, and a bill the owner tracks on the payments made to a card ([BillsUi.cardSide]) is then only named. With no statement
     * listed such a bill stands in its place while it is unpaid, at the amount expected. Null when there is no card bill at all.
     */
    fun listed(ui: BillsUi, statements: List<CardBill>): Listed? = when {
        statements.isNotEmpty() -> Listed(statements, ui.cardSide, FROM_STATEMENTS)
        ui.cardSide.isEmpty() -> null
        else -> ui.cardSide.partition { it.status != BillStatus.Paid }.let { (unpaid, paid) ->
            Listed(unpaid.map { CardBill(it.bill.name, "", "", it.bill.expectedAmountMinor * maxOf(1, it.missed.size), it.dueDate, it.status, it.bill.id) }, paid, FROM_PAYMENTS)
        }
    }

    /** The line of a tracked card bill that is only named: why it has no amount here, or that it is paid. */
    fun asideWords(s: BillState, statementListed: Boolean, today: LocalDate): String =
        if (statementListed) "You track this from payments made to the card. The card's statement is listed instead."
        else "Tracked from payments made to the card · ${BillWords.row(s, today)}"

    /** The line that keeps the figure at the top honest: card bills are not in it, so it says what they come to and where they are. */
    fun beside(cards: List<CardBill>): String? = if (cards.isEmpty()) null else
        "Card bills are separate: ${Detector.rupees(cards.sumOf { it.dueMinor })} on ${if (cards.size == 1) "1 card" else "${cards.size} cards"}, listed below."
}

/** What the top of Bills says in words. Pure, so the words are tested against the lists under them. */
object BillsTop {
    /**
     * What stands in place of the figure when no tracked bill falls due in the next [BillsUi.HORIZON_DAYS] days; null when there
     * is a figure. With a bill overdue it does not say that none is due.
     */
    fun headline(ui: BillsUi): String? = when {
        ui.dueSoon.isNotEmpty() -> null
        ui.overdue.isNotEmpty() -> "No new bill due"
        else -> "No tracked bill due"
    }

    /**
     * "Overdue now": what the tracked bills' due dates gone by come to, and how many card bills are late beside that. It says
     * "None" only when neither is: it read "None" above a card bill in red, "was due 2 days ago".
     */
    fun overdueNow(ui: BillsUi, cards: List<CardBill>): String {
        val late = cards.count { it.status == BillStatus.Overdue }
        val lateCards = if (late == 1) "1 card bill" else "$late card bills"
        return when {
            ui.overdue.isEmpty() && late == 0 -> "None"
            ui.overdue.isEmpty() -> lateCards
            late == 0 -> Detector.rupees(ui.overdueMinor)
            else -> "${Detector.rupees(ui.overdueMinor)}, and $lateCards"
        }
    }

    /**
     * The lines under it: what the figure counts and up to when, then the card bills beside it. With no tracked bill due it never
     * says "nothing due" while a bill is overdue, a card bill is waiting or a suggested payment looks due.
     */
    fun lines(ui: BillsUi, cards: List<CardBill>): List<String> {
        val until = ui.today.plusDays(BillsUi.HORIZON_DAYS)
        val to = BillWords.date(until, ui.today)
        val out = ArrayList<String>()
        // A bill that falls due more than once in the period is counted at each, so the line says how many payments make the figure.
        if (ui.dueSoon.isNotEmpty()) out += (if (ui.dueSoonPayments > ui.dueSoon.size) "${ui.dueSoonPayments} payments on ${bills(ui.dueSoon.size)}" else bills(ui.dueSoon.size)) + " · to $to"
        else {
            if (ui.overdue.isNotEmpty()) out += if (ui.overdue.size == 1) "1 overdue bill is listed below." else "${ui.overdue.size} overdue bills are listed below."
            // Suggestions are not bills yet, but saying "nothing due" while they fall due sooner would be wrong.
            val suggestedSoon = ui.suggestions.count { !it.nextDue.isAfter(until) }
            if (suggestedSoon > 0) out += "$suggestedSoon suggested ${if (suggestedSoon == 1) "payment looks" else "payments look"} due before $to. Add the ones that are bills."
            if (out.isEmpty() && cards.isEmpty()) out += "Nothing due until $to"
        }
        CardBills.beside(cards)?.let { out += it }
        return out
    }
}

/** Three totals, each with its period. The card keeps its height while loading and when a total is zero. */
@Composable
private fun BillsSummary(ui: BillsUi?, cardBills: List<CardBill> = emptyList()) {
    val c = LocalPb.current
    Card(padded = false) {
        Column(Modifier.readAsOne().padding(PbSpace.s4)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Due in the next ${BillsUi.HORIZON_DAYS} days", Modifier.weight(1f))
                if (ui != null) InfoButton("Bills", listOf(howFound(ui), LATE_RULE, coverage(ui), "Suggestions are payments that look recurring. Ignored ones are not suggested again."))
            }
            when {
                ui == null -> T("—", PbType.amountHero, c.inkFaint, Modifier.padding(vertical = PbSpace.s2).says("Loading"))
                ui.dueSoon.isEmpty() -> T(BillsTop.headline(ui).orEmpty(), PbType.section, c.ink, Modifier.padding(vertical = PbSpace.s3))
                else -> Amount(ui.dueSoonMinor, PbType.amountHero, Modifier.padding(vertical = PbSpace.s2), showPaise = false)
            }
            if (ui == null) T(" ", PbType.caption, c.inkMuted) else BillsTop.lines(ui, cardBills).forEach { T(it, PbType.caption, c.inkMuted) }
        }
        Rule()
        Row(Modifier.fillMaxWidth()) {
            Field(
                "Overdue now",
                if (ui == null) "—" else BillsTop.overdueNow(ui, cardBills),
                Modifier.weight(1f).padding(PbSpace.s4),

            )
            Field(
                "Paid this cycle",
                when { ui == null -> "—"; ui.paid.isEmpty() -> "None"; else -> Detector.rupees(ui.paidMinor) },
                Modifier.weight(1f).padding(PbSpace.s4),

            )
        }
    }
}

@Composable
private fun EmptyBills(ui: BillsUi, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier) {
        Heading("No bills set up yet", PbType.heading)
        Gap(PbSpace.s2)
        T(
            if (ui.suggestions.isNotEmpty()) "Add the suggestions below that are bills, and they are tracked here."
            else "Nothing recurring found yet.",
            PbType.body, c.inkMuted,
        )
        if (ui.suggestions.isEmpty()) {
            Gap(PbSpace.s3)
            T(coverage(ui), PbType.caption, c.inkMuted)
        }
    }
}

/** Says how much history there was to look at, so "nothing found" can be told apart from "nothing to look at". */
private fun coverage(ui: BillsUi): String {
    val from = ui.historyFrom; val to = ui.historyTo
    if (from == null || to == null) return "No outgoing payments have been read yet. Connect a source and bills will be suggested from what is read."
    val days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1
    val span = "Outgoing payments read so far cover ${from.shortDate()} to ${to.shortDate()} ($days day${if (days == 1L) "" else "s"}, ${ui.paymentCount} payments)."
    return if (days < 56) "$span A monthly payment needs to be seen twice, so about two months of history." else span
}

private fun howFound(ui: BillsUi): String {
    val from = ui.historyFrom; val to = ui.historyTo
    val checked = if (from == null || to == null) "No outgoing payments read yet." else "Checked ${ui.paymentCount} outgoing payments, ${from.shortDate()} to ${to.shortDate()}."
    return "A bill is matched to a payment by payee, amount and date. Own transfers are left out; payments to people count only when the amount is identical three times. $checked"
}

/** The one rule for a late bill, said to the owner as it is applied. */
private val LATE_RULE = "A bill is overdue from the day after its due date until a matching payment is read or the bill is changed. A due date that has passed is under Overdue now. The figure for the next ${BillsUi.HORIZON_DAYS} days counts due dates from today on, an overdue bill's next one among them."

/** The chip on a bill's page: the status word from the one rule ([BillStates.statusOf]), or that the bill is ignored. */
@Composable
fun BillStatePill(state: BillState, modifier: Modifier = Modifier) {
    if (state.bill.status == Bill.IGNORED) { Pill("Ignored", PillTone.Neutral, modifier); return }
    Pill(state.status.word, when (state.status) { BillStatus.Overdue -> PillTone.Stale; BillStatus.Paid -> PillTone.Ok; BillStatus.DueToday, BillStatus.Upcoming -> PillTone.Neutral }, modifier)
}

/** One bill on one row: who, how often and how much, and where it stands at the trailing edge. Only a late bill is coloured. */
@Composable
private fun BillCard(row: BillsUi.Row, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val s = row.state
    Card(modifier, padded = false) {
        ValueRow(s.bill.name, "${BillWords.rhythm(s)} · ${row.words}", onClick = onClick, subtitleColor = if (row.late) c.stale else null,
            leading = { Logo(Brands.merchant(s.bill.name), s.bill.name) },
            trailing = { Amount(row.amountMinor, PbType.rowAmount, showPaise = false) })
    }
}

/** A card's statement still to pay. It states what the Cards page states; with [openCards] it opens that page. */
@Composable
private fun CardBillCard(b: CardBill, today: LocalDate, openCards: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier, padded = false) {
        ValueRow(listOf(b.name, Masked.digits(b.masked)).filter { it.isNotEmpty() }.joinToString(" "), "${if (b.billId == null) "Card statement" else "Tracked from payments to the card"} · ${CardBills.words(b, today)}", onClick = openCards,
            subtitleColor = if (b.status == BillStatus.Overdue) c.stale else null,
            leading = { if (b.billId == null) Logo(Brands.bank(b.bank), b.bank) else Logo(Brands.merchant(b.name), b.name) },
            trailing = { Amount(b.dueMinor, PbType.rowAmount, showPaise = false) })
    }
}

/** A suggestion is a row with its two answers. Why it was suggested is one line; the full evidence is on the bill's own screen once added. */
@Composable
private fun SuggestionCard(s: Suggestion, today: LocalDate, onAdd: () -> Unit, onIgnore: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    Card(modifier, padded = false) {
        ValueRow(s.name, "${Detector.rupees(s.expectedAmountMinor)} ${s.cadence.every} · seen ${s.occurrences.size} times",
            leading = { Logo(Brands.merchant(s.name), s.name) })
        Row(Modifier.fillMaxWidth().padding(start = PbSpace.s4, end = PbSpace.s2, bottom = PbSpace.s2), verticalAlignment = Alignment.CenterVertically) {
            T(BillWords.suggestionNext(s, today), PbType.caption, c.inkMuted, Modifier.weight(1f), maxLines = 2)
            QuietButton("Ignore", onIgnore, Modifier.named("Ignore ${s.name}"))
            androidx.compose.material3.FilledTonalButton(onClick = onAdd, modifier = Modifier.named("Add ${s.name} as a bill"), colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = c.accentFill, contentColor = c.onAccentFill)) {
                androidx.compose.material3.Text("Add", style = PbType.control)
            }
        }
    }
}

private fun bills(n: Int) = if (n == 1) "1 bill" else "$n bills"

private val shortFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val shortFormatYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** "5 Nov", with the year only when it is not this year. */
fun LocalDate.shortDate(): String = format(if (year == MoneyTime.today().year) shortFormat else shortFormatYear)

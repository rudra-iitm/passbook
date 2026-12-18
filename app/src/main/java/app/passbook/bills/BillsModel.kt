package app.passbook.bills

import app.passbook.data.MoneyTime
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Everything the bills screens show, worked out once from bills + outgoing payments. Which list a bill is in follows from its
 * [BillState.status] alone ([BillStates.statusOf]), so the sections, the totals and the bill's own page cannot disagree.
 */
data class BillsUi(
    val today: LocalDate,
    val overdue: List<BillState>,       // a due date has passed without a payment, longest overdue first
    val upcoming: List<BillState>,      // nothing overdue, not paid, due today or later, soonest first
    val paid: List<BillState>,          // paid for this cycle, most recently paid first
    val suggestions: List<Suggestion>,
    val ignored: List<BillState>,
    val historyFrom: LocalDate?,        // first and last day the ledger covers, so an empty state can say why
    val historyTo: LocalDate?,
    val paymentCount: Int,
    val cardSide: List<BillState> = emptyList(),            // a card's bill followed from payments to the card: in no list or total above
    val cardSuggestions: List<Suggestion> = emptyList(),    // suggestions made from payments to a card, kept apart for the same reason
) {
    /** The bills the lists and totals are about: every active bill but a card's ([cardSide]). */
    val tracked: List<BillState> get() = overdue + upcoming + paid
    val active: List<BillState> get() = tracked + cardSide
    private val horizon: LocalDate get() = today.plusDays(HORIZON_DAYS)

    /** Paid for this cycle and due again within [HORIZON_DAYS]: listed under Upcoming for that next date, at the amount expected. */
    val dueAgain: List<BillState> get() = paid.filter { !it.nextDue.isAfter(horizon) }

    /**
     * Bills with a payment falling due from today to [HORIZON_DAYS] ahead, soonest first: the upcoming ones due in the period,
     * [dueAgain], and an overdue bill whose next due date is in the period ([overdueAndDue]). The two totals split by date and
     * nothing else: a due date gone by without a payment is in [overdueMinor], one from today on is in [dueSoonMinor].
     */
    val dueSoon: List<BillState> get() = tracked.filter { !it.comingDue.isAfter(horizon) }.sortedBy { it.comingDue }

    /** Overdue, and due again within [HORIZON_DAYS]. Listed once, under Overdue, on a line that says both. */
    val overdueAndDue: List<BillState> get() = overdue.filter { !it.comingDue.isAfter(horizon) }

    /** Every payment falling due in the period, each counted: a weekly bill has four or five, not one. */
    val dueSoonPayments: Int get() = dueSoon.sumOf { it.dueBy(horizon).size }
    val dueSoonMinor: Long get() = dueSoon.sumOf { it.bill.expectedAmountMinor * it.dueBy(horizon).size }
    val dueSoonAlreadyPaid: Int get() = dueSoon.count { it.status == BillStatus.Paid }

    /** Every due date gone by without a payment, at the amount expected. */
    val overdueMinor: Long get() = overdue.sumOf { it.bill.expectedAmountMinor * it.missed.size }
    val paidMinor: Long get() = paid.sumOf { it.paid?.paidMinor ?: 0L }
    fun find(id: Long): BillState? = active.firstOrNull { it.bill.id == id } ?: ignored.firstOrNull { it.bill.id == id }

    /** One line of the list: the bill, the date the line is about, the amount it shows and its few words. Only a [late] line is coloured. */
    data class Row(val state: BillState, val due: LocalDate, val amountMinor: Long, val words: String, val late: Boolean)
    data class Section(val title: String, val rows: List<Row>)

    /**
     * The list, section by section, every active bill exactly once. "Overdue" is [overdue], each at all it has missed, so the
     * lines add up to [overdueMinor]; one that is due again in the period says so on the same line ([overdueAndDue]).
     * "Upcoming" is [upcoming] and [dueAgain] together, soonest first, each at one payment. "Paid this cycle" is the rest of
     * [paid]. A section with nothing in it is left out.
     */
    val sections: List<Section> get() {
        val again = dueAgain.toSet()
        val andDue = overdueAndDue.toSet()
        fun row(s: BillState) = Row(s, s.dueDate, s.paid?.paidMinor ?: s.bill.expectedAmountMinor, BillWords.row(s, today), late = false)
        return listOf(
            Section("Overdue", overdue.map { Row(it, it.dueDate, it.bill.expectedAmountMinor * it.missed.size, if (it in andDue) BillWords.rowDueAgain(it, today) else BillWords.row(it, today), late = true) }),
            Section("Upcoming", (upcoming.map(::row) + again.map { Row(it, it.nextDue, it.bill.expectedAmountMinor, BillWords.rowDueAgain(it, today), late = false) }).sortedBy { it.due }),
            Section("Paid this cycle", paid.filter { it !in again }.map(::row)),
        ).filter { it.rows.isNotEmpty() }
    }

    /**
     * The payment that comes next: the line "Upcoming" starts with. With nothing upcoming it is the paid bill that is due again
     * soonest, at the amount expected. Null when every bill set up is overdue, or none is set up. Ask answers "what is due
     * next" with it, so its answer is the page's own first line.
     */
    val next: Row? get() = sections.firstOrNull { it.title == "Upcoming" }?.rows?.firstOrNull()
        ?: paid.minByOrNull { it.nextDue }?.let { Row(it, it.nextDue, it.bill.expectedAmountMinor, BillWords.rowDueAgain(it, today), late = false) }

    companion object {
        const val HORIZON_DAYS = 30L

        fun build(bills: List<Bill>, txns: List<BillTxn>, today: LocalDate, zone: ZoneId): BillsUi {
            val states = BillStates.all(bills, txns, today, zone)
            val (card, active) = states.filter { it.bill.status == Bill.ACTIVE }.partition { it.forCard }
            val (cardSuggested, suggested) = Detector.suggest(txns, bills, today, zone).partition { it.tag == Detector.CARD_BILL }
            return BillsUi(
                today = today,
                overdue = active.filter { it.status == BillStatus.Overdue }.sortedBy { it.dueDate },
                upcoming = active.filter { it.status == BillStatus.Upcoming || it.status == BillStatus.DueToday }.sortedBy { it.dueDate },
                paid = active.filter { it.status == BillStatus.Paid }.sortedByDescending { it.paid?.postedAt },
                suggestions = suggested,
                ignored = states.filter { it.bill.status == Bill.IGNORED },
                historyFrom = txns.minOfOrNull { it.postedAt }?.let { Detector.day(it, zone) },
                historyTo = txns.maxOfOrNull { it.postedAt }?.let { Detector.day(it, zone) },
                paymentCount = txns.size,
                cardSide = card.sortedBy { it.comingDue },
                cardSuggestions = cardSuggested,
            )
        }
    }
}

/**
 * Holds the computed bills for one screen. It lives as long as the screen's navigation entry, so on
 * returning from a detail screen the list is already full on the first frame and keeps its scroll position.
 */
class BillsViewModel(private val dao: BillsDao) : ViewModel() {
    /** null until the first read finishes. */
    val ui: StateFlow<BillsUi?> = combine(dao.bills(), dao.outgoing()) { bills, txns ->
        val zone = MoneyTime.zone
        BillsUi.build(bills, txns, LocalDate.now(zone), zone)
    }
        .flowOn(Dispatchers.Default)
        .onEach { rememberPayments(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The ledger is rebuilt on every sync; the date of the last matched payment is kept on the bill itself. */
    private suspend fun rememberPayments(ui: BillsUi) {
        for (s in ui.active + ui.ignored) {
            val latest = s.history.firstOrNull()?.postedAt ?: continue
            if (s.bill.lastPaidAt == null || latest > s.bill.lastPaidAt) dao.setLastPaidAt(s.bill.id, latest)
        }
    }

    /** Suggestions already acted on. The card stays on screen until the database answers, and a second tap in that moment must not add a second bill. */
    private val decided = HashSet<Suggestion>()
    fun add(s: Suggestion) { if (decided.add(s)) viewModelScope.launch { dao.insert(BillStates.billFrom(s, Bill.ACTIVE, System.currentTimeMillis())) } }
    fun ignore(s: Suggestion) { if (decided.add(s)) viewModelScope.launch { dao.insert(BillStates.billFrom(s, Bill.IGNORED, System.currentTimeMillis())) } }
    fun setStatus(id: Long, status: String) = viewModelScope.launch { dao.setStatus(id, status) }
    fun setExpectedAmount(id: Long, amountMinor: Long) = viewModelScope.launch { if (amountMinor > 0) dao.setExpectedAmount(id, amountMinor) }
    fun shiftDueDay(bill: Bill, days: Long) = viewModelScope.launch { dao.setAnchor(bill.id, bill.anchorEpochDay + days) }

    companion object {
        fun factory(dao: BillsDao): ViewModelProvider.Factory = viewModelFactory { initializer { BillsViewModel(dao) } }
    }
}

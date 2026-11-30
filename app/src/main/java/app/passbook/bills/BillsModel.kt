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

/** Everything the bills screens show, worked out once from bills + outgoing payments. */
data class BillsUi(
    val today: LocalDate,
    val overdue: List<BillState>,       // longest overdue first
    val upcoming: List<BillState>,      // soonest first
    val paid: List<BillState>,          // most recently paid first
    val suggestions: List<Suggestion>,
    val ignored: List<BillState>,
    val historyFrom: LocalDate?,        // first and last day the ledger covers, so an empty state can say why
    val historyTo: LocalDate?,
    val paymentCount: Int,
) {
    val active: List<BillState> get() = overdue + upcoming + paid

    /**
     * Bills whose next payment falls within [HORIZON_DAYS] of today: everything upcoming, plus bills already
     * paid this cycle that come round again inside the period. Overdue bills are totalled separately.
     */
    val dueSoon: List<BillState> get() = (upcoming + paid).filter { !it.nextDue.isAfter(today.plusDays(HORIZON_DAYS)) }
    val dueSoonMinor: Long get() = dueSoon.sumOf { it.bill.expectedAmountMinor }
    val dueSoonAlreadyPaid: Int get() = dueSoon.count { it.status == BillStatus.Paid }
    val overdueMinor: Long get() = overdue.sumOf { it.bill.expectedAmountMinor }
    val paidMinor: Long get() = paid.sumOf { it.paid?.paidMinor ?: 0L }
    fun find(id: Long): BillState? = active.firstOrNull { it.bill.id == id } ?: ignored.firstOrNull { it.bill.id == id }

    companion object {
        const val HORIZON_DAYS = 30L

        fun build(bills: List<Bill>, txns: List<BillTxn>, today: LocalDate, zone: ZoneId): BillsUi {
            val states = bills.map { BillStates.compute(it, txns, today, zone) }
            val active = states.filter { it.bill.status == Bill.ACTIVE }
            return BillsUi(
                today = today,
                overdue = active.filter { it.status == BillStatus.Overdue }.sortedBy { it.dueDate },
                upcoming = active.filter { it.status == BillStatus.Upcoming }.sortedBy { it.dueDate },
                paid = active.filter { it.status == BillStatus.Paid }.sortedByDescending { it.paid?.postedAt },
                suggestions = Detector.suggest(txns, bills, today, zone),
                ignored = states.filter { it.bill.status == Bill.IGNORED },
                historyFrom = txns.minOfOrNull { it.postedAt }?.let { Detector.day(it, zone) },
                historyTo = txns.maxOfOrNull { it.postedAt }?.let { Detector.day(it, zone) },
                paymentCount = txns.size,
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

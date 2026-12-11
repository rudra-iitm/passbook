package app.passbook.bills

import app.passbook.data.Recurring
import app.passbook.gmail.PayeeKey
import java.time.LocalDate
import java.time.YearMonth

/**
 * One regular payment going out, as the Regular money page lists it and the budget counts it: a bill the owner tracks ([bill]), a
 * rhythm found in past payments ([series]), or both when they are the same payments. Whichever it is, it is one line.
 */
data class RegularPayment(val bill: BillState?, val series: Recurring.Series?) {
    init { require(bill != null || series != null) { "a regular payment is a bill, a found rhythm, or both" } }

    val tracked: Boolean get() = bill != null
    val name: String get() = bill?.bill?.name ?: series!!.name

    /** What it costs each time: what the owner expects of a tracked bill, otherwise the usual amount found. */
    val usualMinor: Long get() = bill?.bill?.expectedAmountMinor ?: series!!.typicalMinor

    /** Payments a year. A tracked bill's rhythm is the one it was set up with; a found one may fit no named rhythm, and then none is claimed. */
    val perYear: Int? get() = bill?.cadence?.perYear ?: series!!.takeIf { it.rhythmKnown }?.cadence?.perYear
    val yearlyMinor: Long? get() = perYear?.let { usualMinor * it }

    /**
     * Every payment known for it, as when it was made and for how much (paise). Of a found rhythm, only the payments near its
     * usual amount: something else bought once from the same payee is not the regular payment.
     */
    val paid: List<Pair<Long, Long>> get() =
        (bill?.history.orEmpty().map { it.postedAt to it.paidMinor } +
            series?.let { s -> s.payments.filter { BillStates.amountMatches(s.typicalMinor, it.minor) }.map { it.at to it.minor } }.orEmpty()).distinct()

    /** Whether paying it counts as spending. A card bill, an investment or a transfer made on a rhythm is regular, but is not spending. */
    val spending: Boolean get() =
        bill?.history?.firstOrNull()?.let { it.categoryKind == null || it.categoryKind == "expense" } ?: series?.payments?.lastOrNull()?.spending ?: true

    /**
     * The days in [month] on which it is still expected to be paid. A tracked bill is expected on each due date not yet paid, and
     * one that is late this month is still expected. A found rhythm is expected one cycle after its last payment, unless that day
     * is so long gone ([Recurring.Series.late]) that it may have stopped.
     */
    fun stillDue(month: YearMonth): List<LocalDate> {
        val end = month.atEndOfMonth()
        val days: Sequence<LocalDate> =
            if (bill != null) generateSequence(0) { it + 1 }.map { bill.cadence.step(bill.nextDue, it) }
            else series!!.let { s -> val c = s.cadence; if (c == null || !s.rhythmKnown || s.late) emptySequence() else generateSequence(s.nextDue) { c.after(it) } }
        return days.takeWhile { !it.isAfter(end) }.filter { YearMonth.from(it) == month }.toList()
    }
}

/** Tracked bills and found rhythms as one list. Pure, so the Regular money page, the budget and Ask can all count the same payments. */
object RegularPayments {
    /**
     * Whether [s] is the rhythm of [bill]'s own payments. They are the same when they share a payment. A bill with no payment
     * matched yet is the same when the payee and the amount agree.
     */
    fun same(bill: BillState, s: Recurring.Series): Boolean {
        val mine = bill.history.mapTo(HashSet()) { it.id }
        if (s.payments.any { it.id in mine }) return true
        return mine.isEmpty() && PayeeKey.of(bill.bill.name) == s.key && BillStates.amountMatches(bill.bill.expectedAmountMinor, s.typicalMinor)
    }

    /**
     * Every regular payment going out, each once: the active tracked [bills], and the found [series] that are not a tracked bill's
     * own payments. A bill is listed as the owner set it up, whether or not its payments were also found as a rhythm. The costliest
     * by the year comes first; those with no yearly figure come last.
     */
    fun of(series: List<Recurring.Series>, bills: List<BillState>): List<RegularPayment> {
        val left = series.toMutableList()
        val tracked = bills.map { b -> val mine = left.filter { same(b, it) }; left.removeAll(mine); RegularPayment(b, mine.firstOrNull()) }
        return (tracked + left.map { RegularPayment(null, it) })
            .sortedWith(compareByDescending<RegularPayment> { it.yearlyMinor != null }.thenByDescending { it.yearlyMinor ?: it.usualMinor })
    }

    /** What a year of them comes to at their usual amounts. One with no known rhythm is left out, not guessed at. */
    fun yearlyTotal(list: List<RegularPayment>): Long = list.sumOf { it.yearlyMinor ?: 0L }

    /** A tracked bill's line on the Regular money page: that it is tracked, what it costs and how often, and where it stands. */
    fun trackedWords(s: BillState, today: LocalDate): String =
        "Bill you track · ${Detector.rupees(s.bill.expectedAmountMinor)} ${s.cadence.every} · ${BillWords.row(s, today)}"

    /** One regular payment still expected: what, on which day, how much. */
    data class Due(val name: String, val on: LocalDate, val minor: Long)

    /**
     * What a month's projection needs of the regular payments that count as spending: [paidMinor], what has already gone out for
     * them this month, and [due], what is still expected before the month ends.
     */
    data class Month(val paidMinor: Long, val due: List<Due>) {
        val dueMinor: Long get() = due.sumOf { it.minor }
    }

    /** [spent] is the month's spending, each payment as when it was made and for how much (paise). */
    fun month(list: List<RegularPayment>, spent: List<Pair<Long, Long>>, month: YearMonth): Month {
        val mine = list.filter { it.spending }
        val known = mine.flatMapTo(HashSet()) { it.paid }
        return Month(spent.filter { it in known }.sumOf { it.second }, mine.flatMap { r -> r.stillDue(month).map { Due(r.name, it, r.usualMinor) } }.sortedBy { it.on })
    }
}

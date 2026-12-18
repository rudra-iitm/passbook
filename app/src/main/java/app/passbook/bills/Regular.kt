package app.passbook.bills

import app.passbook.data.MoneyTime
import app.passbook.data.Recurring
import app.passbook.data.TxnRow
import app.passbook.gmail.PayeeKey
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * One regular payment going out, as the Regular money page lists it and the budget counts it: a bill the owner tracks ([bill]), a
 * rhythm found in past payments ([series]), or both when they are the same payments. Whichever it is, it is one line.
 * [others] are the payments that another regular payment owns outright ([RegularPayments.of] works them out), by id.
 */
data class RegularPayment(val bill: BillState?, val series: Recurring.Series?, private val others: Set<Long> = emptySet()) {
    init { require(bill != null || series != null) { "a regular payment is a bill, a found rhythm, or both" } }

    val tracked: Boolean get() = bill != null
    val name: String get() = bill?.bill?.name ?: series!!.name

    /** What it costs each time: what the owner expects of a tracked bill, otherwise the usual amount found. */
    val usualMinor: Long get() = bill?.bill?.expectedAmountMinor ?: series!!.typicalMinor

    /** Payments a year. A tracked bill's rhythm is the one it was set up with; a found one may fit no named rhythm, and then none is claimed. */
    val perYear: Int? get() = bill?.cadence?.perYear ?: series!!.takeIf { it.rhythmKnown }?.cadence?.perYear
    val yearlyMinor: Long? get() = perYear?.let { usualMinor * it }

    /**
     * Every payment known for it, as when it was made and for how much (paise).
     *
     * Money sent to a tracked bill's payee is that bill's money whatever its amount. Rent paid in two halves, or a power bill
     * half as large again as expected, is still the bill being paid: it is not day-to-day spending, and it is no reason to
     * expect the bill a second time. The bill's own matching ([BillStates.matches]) stays narrow, since it decides what the
     * Bills page calls paid. Only a payment that another regular payment owns (a second bill of the same payee, or a rhythm of
     * its own at another amount) is left to that one.
     *
     * Of a found rhythm, only the payments near its usual amount: something else bought once from the same payee is not the
     * regular payment.
     */
    val paid: List<Pair<Long, Long>> get() =
        (bill?.payeePaid.orEmpty().filter { it.id !in others }.map { it.postedAt to it.paidMinor } +
            series?.let { s -> s.payments.filter { BillStates.amountMatches(s.typicalMinor, it.minor) }.map { it.at to it.minor } }.orEmpty()).distinct()

    /** Money to the bill's payee at some other amount than the bill's own matching takes: a part payment, or a bill far larger than expected. */
    private val loose: List<BillTxn> get() = bill?.let { b -> val matched = b.history.mapTo(HashSet()) { it.id }; b.payeePaid.filter { it.id !in others && it.id !in matched } }.orEmpty()

    /**
     * Whether a day can be given for its next payment. A tracked bill has due dates. A found rhythm has one when its gap is a
     * named rhythm that is known; fuel bought every ten days, or a standing instruction seen twice, has none. The month's
     * projection takes a regular payment out of the day-to-day rate only to add it back on the days it is still due, so one
     * with no such day stays in the rate.
     */
    val scheduled: Boolean get() = bill != null || series!!.let { it.cadence != null && it.rhythmKnown }

    /**
     * Whether paying it counts as spending. A card bill, an investment or a transfer made on a rhythm is regular, but is not
     * spending, and nor is a payment from an account kept out of spending. A bill with no payment read to its payee is of no
     * kind that is known, and is not counted as spending until one is read: a savings plan typed in as a bill was added to
     * the month's projection as "regular payments still due".
     */
    val spending: Boolean get() =
        bill?.payeePaid?.firstOrNull()?.let { (it.categoryKind == null || it.categoryKind == "expense") && it.inSpend } ?: series?.payments?.lastOrNull()?.spending ?: false

    /** Whether money back from [payee] is this payment's being returned. */
    fun from(payee: String?): Boolean =
        payee != null && ((bill != null && BillPayee.name(payee) in BillPayee.names(bill.bill)) || (series != null && PayeeKey.of(payee) == series.key))

    /**
     * The days in [month] on which it is still expected to be paid. A tracked bill is expected on each due date the Bills page
     * holds unpaid ([BillState.missed] and those still to come), and one that is late this month is still expected. But a due
     * date is not still due once money has gone to the bill's payee, at some other amount, since that due date's cycle opened
     * ([loose]): the Bills page is still waiting for a payment near the amount expected, and the month's spending already
     * holds what was paid. A found rhythm is expected one cycle after its last payment, unless that day is so long gone
     * ([Recurring.Series.late]) that it may have stopped.
     */
    fun stillDue(month: YearMonth, zone: ZoneId = MoneyTime.zone): List<LocalDate> {
        val end = month.atEndOfMonth()
        if (bill != null) {
            val paidOn = loose.map { Detector.day(it.postedAt, zone) }
            val early = bill.cadence.early.toLong()
            return (bill.missed + bill.dueBy(end)).filter { due -> YearMonth.from(due) == month && paidOn.none { !it.isBefore(due.minusDays(early)) } }
        }
        val s = series!!; val c = s.cadence
        val days: Sequence<LocalDate> = if (c == null || !s.rhythmKnown || s.late) emptySequence() else generateSequence(RegularPayments.nextDue(s, zone)) { c.after(it) }
        return days.takeWhile { !it.isAfter(end) }.filter { YearMonth.from(it) == month }.toList()
    }
}

/** Tracked bills and found rhythms as one list. Pure, so the Regular money page, the budget and Ask can all count the same payments. */
object RegularPayments {
    /**
     * Whether [s] is the rhythm of [bill]'s own payments. They are the same when they share a payment that is the rhythm's own,
     * one near its usual amount. A rhythm holds every payment to its payee, so a bill for a yearly plan shares that one payment
     * with the rhythm of the monthly charge without being it: folded together, ₹199 a month was lost under ₹1,499 a year.
     * A bill with no payment matched yet is the same when the payee and the amount agree.
     */
    fun same(bill: BillState, s: Recurring.Series): Boolean {
        val mine = bill.history.mapTo(HashSet()) { it.id }
        if (s.payments.any { it.id in mine && BillStates.amountMatches(s.typicalMinor, it.minor) }) return true
        return mine.isEmpty() && PayeeKey.of(bill.bill.name) == s.key && BillStates.amountMatches(bill.bill.expectedAmountMinor, s.typicalMinor)
    }

    /**
     * Every regular payment going out, each once: the active tracked [bills], and the found [series] that are not a tracked bill's
     * own payments. A bill is listed as the owner set it up, whether or not its payments were also found as a rhythm. The costliest
     * by the year comes first; those with no yearly figure come last. A card's bill followed from the bank's side
     * ([BillState.forCard]) is left out: paying a card moves money already spent, and no rhythm is found from such payments either.
     */
    fun of(series: List<Recurring.Series>, bills: List<BillState>): List<RegularPayment> {
        val left = series.toMutableList()
        val folded = bills.filter { !it.forCard }.map { b -> val mine = left.filter { same(b, it) }; left.removeAll(mine); b to mine.firstOrNull() }
        // What each one owns outright: a bill the payments matched to it, a rhythm the payments near its usual amount. The rest of
        // what a bill's payee was paid is the bill's too ([RegularPayment.paid]), but never what another one owns.
        fun own(b: BillState): List<Long> = b.history.map { it.id }
        fun own(s: Recurring.Series): List<Long> = s.payments.filter { BillStates.amountMatches(s.typicalMinor, it.minor) }.map { it.id }
        val tracked = folded.map { (b, s) ->
            val mine = own(b) + s?.let(::own).orEmpty()
            val others = folded.filter { it.first !== b }.flatMap { (o, os) -> own(o) + os?.let(::own).orEmpty() } + left.flatMap(::own)
            RegularPayment(b, s, others.toHashSet().apply { removeAll(mine.toSet()) })
        }
        return (tracked + left.map { RegularPayment(null, it) })
            .sortedWith(compareByDescending<RegularPayment> { it.yearlyMinor != null }.thenByDescending { it.yearlyMinor ?: it.usualMinor })
    }

    /**
     * The day a found rhythm going out is next expected: one cycle after its own last payment, one near its usual amount. The
     * rhythm's last payment may be something else bought from the same payee (a yearly plan beside a monthly charge), and a
     * cycle counted from that one names the wrong day. The page's line and the month's projection both take the day from here.
     */
    fun nextDue(s: Recurring.Series, zone: ZoneId = MoneyTime.zone): LocalDate {
        val c = s.cadence ?: return s.nextDue
        val own = s.payments.filter { BillStates.amountMatches(s.typicalMinor, it.minor) }.maxOfOrNull { it.at }
        return if (own == null || own == s.lastAt) s.nextDue else c.after(Detector.day(own, zone))
    }

    /**
     * The regular payments going out as the Regular money page lists them, from the ledger's [rows] and the active [bills]. The
     * page, the budget's projection and Ask all take their list from here, so they count the same payments.
     */
    fun goingOut(rows: List<TxnRow>, bills: List<BillState>, today: LocalDate, zone: ZoneId = MoneyTime.zone): List<RegularPayment> =
        of(Recurring.find(rows, outgoing = true, today = today, zone = zone), bills)

    /** What a year of them comes to at their usual amounts. One with no known rhythm is left out, not guessed at. */
    fun yearlyTotal(list: List<RegularPayment>): Long = list.sumOf { it.yearlyMinor ?: 0L }

    /** A tracked bill's line on the Regular money page: that it is tracked, what it costs and how often, and where it stands. */
    fun trackedWords(s: BillState, today: LocalDate): String =
        "Bill you track · ${Detector.rupees(s.bill.expectedAmountMinor)} ${s.cadence.every} · ${BillWords.row(s, today)}"

    /** One regular payment still expected: what, on which day, how much. */
    data class Due(val name: String, val on: LocalDate, val minor: Long)

    /**
     * What a month's projection needs of the regular payments that count as spending and have a day to be expected on
     * ([RegularPayment.scheduled]): [paidMinor], what has already gone out for them this month, and [due], what is still
     * expected before the month ends.
     */
    data class Month(val paidMinor: Long, val due: List<Due>) {
        val dueMinor: Long get() = due.sumOf { it.minor }
    }

    /**
     * [spent] is the month's spending, each payment as when it was made and for how much (paise). [back] is the money that came
     * back in the month and was taken off that spending: who from, and how much. What a regular payment has cost this month is
     * what was paid for it less what its payee returned, and no less than nothing. A premium paid and refunded is no longer in
     * the month's spending, so taking the whole premium out of the day-to-day rate left a rate of nothing.
     */
    fun month(list: List<RegularPayment>, spent: List<Pair<Long, Long>>, month: YearMonth, zone: ZoneId = MoneyTime.zone, back: List<Pair<String?, Long>> = emptyList()): Month {
        val mine = list.filter { it.spending && it.scheduled }
        val left = spent.toMutableList(); val returned = back.toMutableList()
        var paid = 0L
        for (r in mine) {
            val own = r.paid.toHashSet()
            val gone = left.filter { it in own }; left.removeAll(gone)
            val came = returned.filter { r.from(it.first) }; returned.removeAll(came)
            paid += (gone.sumOf { it.second } - came.sumOf { it.second }).coerceAtLeast(0)
        }
        return Month(paid, mine.flatMap { r -> r.stillDue(month, zone).map { Due(r.name, it, r.usualMinor) } }.sortedBy { it.on })
    }
}

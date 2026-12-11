package app.passbook.bills

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * A month of money going out on set days, laid on a calendar: each tracked bill and subscription on the days it falls due,
 * each card's bill on its due date, and each monthly fund instalment on its usual day. It shows what the lists already say, by
 * day: nothing here is a new figure. A date in the past is shown only where a payment was actually read for it; the calendar
 * never claims a payment was missed that it merely has no record of.
 */
object DueCalendar {
    enum class Kind(val word: String) { Bill("Bill"), Card("Card bill"), Sip("Fund instalment") }

    /** One thing on one day. [paid]: a payment for it has been read. [late]: unpaid and past its day. [billId] opens a tracked bill's page. */
    data class Entry(val day: LocalDate, val name: String, val amountMinor: Long, val kind: Kind, val paid: Boolean = false, val late: Boolean = false, val billId: Long? = null)

    /** Something due on a known day that is not a tracked bill: a card's bill, a fund instalment. */
    data class Other(val name: String, val amountMinor: Long, val day: LocalDate, val kind: Kind, val late: Boolean = false)

    data class Month(val month: YearMonth, val entries: List<Entry>) {
        /** How many empty cells come before the 1st in a week that starts on Monday. */
        val leading: Int get() = month.atDay(1).dayOfWeek.value - 1
        val length: Int get() = month.lengthOfMonth()
        fun on(day: Int): List<Entry> = entries.filter { it.day.dayOfMonth == day }
        /** Still to go out this month: everything not yet paid, late ones included. */
        val dueMinor: Long get() = entries.filter { !it.paid }.sumOf { it.amountMinor }
        val paidMinor: Long get() = entries.filter { it.paid }.sumOf { it.amountMinor }
        val days: List<Int> get() = entries.map { it.day.dayOfMonth }.distinct().sorted()
    }

    /**
     * Every day in [month] a tracked bill falls on. The bill's own cycle ([BillState.dueDate]) is as its page says: paid, late or
     * to come. Later cycles are to come, at the amount expected. Earlier cycles appear only when a payment that fits them was
     * read, on the day it was paid.
     */
    fun of(bill: BillState, month: YearMonth, zone: ZoneId): List<Entry> {
        val out = ArrayList<Entry>()
        val first = month.atDay(1); val last = month.atEndOfMonth()
        // The cycle the bill is in, and those after it.
        var k = 0
        while (true) {
            val day = bill.cadence.step(bill.dueDate, k)
            if (day.isAfter(last)) break
            if (!day.isBefore(first)) {
                if (k == 0) out += Entry(bill.paidOn?.takeIf { bill.status == BillStatus.Paid && YearMonth.from(it) == month } ?: day, bill.bill.name,
                    bill.paid?.paidMinor?.takeIf { bill.status == BillStatus.Paid } ?: bill.bill.expectedAmountMinor, Kind.Bill, paid = bill.status == BillStatus.Paid, late = bill.status == BillStatus.Overdue, billId = bill.bill.id)
                else out += Entry(day, bill.bill.name, bill.bill.expectedAmountMinor, Kind.Bill, billId = bill.bill.id)
            }
            if (++k > 60) break
        }
        // Earlier payments read for this bill, each on the day it was made. The current cycle's own payment is already above.
        for (t in bill.history) {
            if (t.id == bill.paid?.id && bill.status == BillStatus.Paid) continue
            val day = Instant.ofEpochMilli(t.postedAt).atZone(zone).toLocalDate()
            if (YearMonth.from(day) == month) out += Entry(day, bill.bill.name, t.paidMinor, Kind.Bill, paid = true, billId = bill.bill.id)
        }
        return out
    }

    fun month(month: YearMonth, bills: List<BillState>, others: List<Other>, zone: ZoneId): Month =
        Month(month, (bills.flatMap { of(it, month, zone) } + others.filter { YearMonth.from(it.day) == month }.map { Entry(it.day, it.name, it.amountMinor, it.kind, late = it.late) })
            .sortedWith(compareBy<Entry> { it.day }.thenByDescending { it.amountMinor }))

    /**
     * What is worth a reminder now: everything not yet paid whose day is between yesterday and [days] days from [today]. This
     * month's entries and, near a month's end, the next month's.
     */
    fun ahead(bills: List<BillState>, others: List<Other>, today: LocalDate, zone: ZoneId, days: Long = 3): List<Entry> =
        listOf(YearMonth.from(today.minusDays(1)), YearMonth.from(today), YearMonth.from(today.plusDays(days))).distinct().flatMap { month(it, bills, others, zone).entries }
            .filter { !it.paid && !it.day.isBefore(today.minusDays(1)) && !it.day.isAfter(today.plusDays(days)) }

    /** One line under the calendar: what the month still asks for and what it has already taken. */
    fun words(m: Month, rupees: (Long) -> String): String = when {
        m.entries.isEmpty() -> "Nothing falls due in this month."
        m.dueMinor > 0 && m.paidMinor > 0 -> "${rupees(m.dueMinor)} still to go out · ${rupees(m.paidMinor)} already paid"
        m.dueMinor > 0 -> "${rupees(m.dueMinor)} to go out"
        else -> "${rupees(m.paidMinor)} paid, nothing more due"
    }
}

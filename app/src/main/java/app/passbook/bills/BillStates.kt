package app.passbook.bills

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max

enum class BillStatus(val word: String) { Overdue("Overdue"), Upcoming("Upcoming"), Paid("Paid") }

/**
 * Where one bill stands today.
 * [dueDate] is the due date of the cycle today falls in. [daysUntilDue] is negative once that date has passed.
 * [paid] is the payment matched to this cycle, [differenceMinor] is paid minus expected (0 when not paid).
 * [nextDue] is the next date money is expected to leave: [dueDate] while unpaid, the following cycle once paid.
 * [history] is every payment that matches the bill, newest first.
 */
data class BillState(
    val bill: Bill,
    val status: BillStatus,
    val cadence: Cadence,
    val dueDate: LocalDate,
    val daysUntilDue: Long,
    val paid: BillTxn?,
    val paidOn: LocalDate?,
    val differenceMinor: Long,
    val nextDue: LocalDate,
    val history: List<BillTxn>,
)

/** Pure: works out each bill's state from the bill and the outgoing payments. */
object BillStates {
    /**
     * A payment belongs to a bill when the payee is the same and the amount is within 30% of the
     * expected amount (or within ₹50, for small bills). Wide enough for a utility bill that moves
     * month to month, narrow enough to leave unrelated purchases from the same payee out.
     */
    fun amountMatches(expectedMinor: Long, paidMinor: Long): Boolean =
        abs(paidMinor - expectedMinor) <= max(expectedMinor * 30 / 100, 5_000L)

    fun matches(bill: Bill, t: BillTxn): Boolean =
        t.amountMinor < 0 && t.payeeKey == bill.payeeKey && amountMatches(bill.expectedAmountMinor, t.paidMinor)

    fun compute(bill: Bill, txns: List<BillTxn>, today: LocalDate, zone: ZoneId): BillState {
        val cadence = Cadence.of(bill.cadence)
        val anchor = LocalDate.ofEpochDay(bill.anchorEpochDay)
        val early = cadence.early.toLong()
        val history = txns.filter { matches(bill, it) }.sortedByDescending { it.postedAt }

        // The cycle today falls in: it opens `early` days before its due date and closes when the next one opens.
        var k = 0
        while (k < 5_000 && !today.isBefore(cadence.step(anchor, k + 1).minusDays(early))) k++
        val due = cadence.step(anchor, k)
        val next = cadence.step(anchor, k + 1)
        val opens = due.minusDays(early)
        val closes = next.minusDays(early)

        val paid = history
            .filter { val d = Detector.day(it.postedAt, zone); !d.isBefore(opens) && d.isBefore(closes) }
            .minByOrNull { abs(ChronoUnit.DAYS.between(due, Detector.day(it.postedAt, zone))) }
        val daysUntil = ChronoUnit.DAYS.between(today, due)
        val status = when {
            paid != null -> BillStatus.Paid
            daysUntil < -cadence.grace -> BillStatus.Overdue
            else -> BillStatus.Upcoming
        }
        return BillState(
            bill, status, cadence, due, daysUntil, paid, paid?.let { Detector.day(it.postedAt, zone) },
            paid?.let { it.paidMinor - bill.expectedAmountMinor } ?: 0L, if (paid != null) next else due, history,
        )
    }

    /** "due in 5 days", "due today", "was due 3 days ago". */
    fun dueWords(daysUntilDue: Long): String = when {
        daysUntilDue == 0L -> "due today"
        daysUntilDue == 1L -> "due tomorrow"
        daysUntilDue > 1L -> "due in $daysUntilDue days"
        daysUntilDue == -1L -> "was due yesterday"
        else -> "was due ${-daysUntilDue} days ago"
    }

    /** "₹20 more than expected", "₹15 less than expected", or null when the amounts agree. */
    fun differenceWords(differenceMinor: Long): String? = when {
        differenceMinor > 0 -> "${Detector.rupees(differenceMinor)} more than expected"
        differenceMinor < 0 -> "${Detector.rupees(-differenceMinor)} less than expected"
        else -> null
    }

    /** A new bill from a suggestion. The anchor is the last payment's date, so that payment counts as its cycle's. */
    fun billFrom(s: Suggestion, status: String, now: Long): Bill = Bill(
        name = s.name, payeeKey = s.payeeKey, expectedAmountMinor = s.expectedAmountMinor, cadence = s.cadence.key,
        anchorEpochDay = s.lastPaidOn.toEpochDay(), status = status, createdFrom = Bill.SUGGESTED, createdAt = now,
        lastPaidAt = s.occurrences.last().postedAt,
    )
}

package app.passbook.bills

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Where a bill stands today. [BillStates.statusOf] is the one rule that decides it. The list's sections, the totals above the
 * list, the bill's own page, Home and Ask all read the status it gives; none works one out for itself.
 */
enum class BillStatus(val word: String) { Overdue("Overdue"), DueToday("Due today"), Upcoming("Upcoming"), Paid("Paid") }

/**
 * Where one bill stands today.
 * [dueDate] is the due date of the cycle today falls in. [daysUntilDue] is negative once that date has passed.
 * [paid] is the payment matched to this cycle, [differenceMinor] is paid minus expected (0 when not paid).
 * [nextDue] is the next date money is expected to leave: [dueDate] while unpaid, the following cycle once paid.
 * [followingDue] is the due date after [dueDate], paid or not.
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
    val followingDue: LocalDate = cadence.step(dueDate, 1),
)

/** Pure: works out each bill's state from the bill and the outgoing payments. */
object BillStates {
    /**
     * The one rule for where a bill stands. [paid]: a matching payment was found for the cycle [dueDate] belongs to.
     *
     * There is no grace period. An unpaid bill is overdue from the day after its due date, the same day the Cards page calls a
     * card bill overdue, and it stays overdue until a matching payment is read. A bill that sat under "Upcoming" as "was due 5
     * days ago" told the owner two things at once; with no days of grace no page can.
     */
    fun statusOf(dueDate: LocalDate, today: LocalDate, paid: Boolean): BillStatus = when {
        paid -> BillStatus.Paid
        today.isAfter(dueDate) -> BillStatus.Overdue
        today == dueDate -> BillStatus.DueToday
        else -> BillStatus.Upcoming
    }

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
        return BillState(
            bill, statusOf(due, today, paid != null), cadence, due, ChronoUnit.DAYS.between(today, due), paid, paid?.let { Detector.day(it.postedAt, zone) },
            paid?.let { it.paidMinor - bill.expectedAmountMinor } ?: 0L, if (paid != null) next else due, history, next,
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

/**
 * What the pages say about a bill, each fact once. The words come from [BillState.status] and nothing else, so a page cannot
 * call a bill "Due" in one place and "was due 5 days ago" in the next. Pure, so the words are tested with the rule.
 */
object BillWords {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val weekdayDate = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

    /** "5 Nov", with the year only when it is not [today]'s. */
    fun date(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) dayMonth else dayMonthYear)

    /** A bill's line in a list, after how often it repeats: "due in 5 days", "was due 3 days ago", "paid 5 Nov". */
    fun row(s: BillState, today: LocalDate): String = when (s.status) {
        BillStatus.Paid -> "paid " + (s.paidOn?.let { date(it, today) } ?: "this cycle")
        BillStatus.Overdue, BillStatus.DueToday, BillStatus.Upcoming -> BillStates.dueWords(s.daysUntilDue)
    }

    /**
     * The line of a bill that is paid for this cycle and listed again for its next due date. It says both, since the total
     * above the list counts it as paid this cycle and as due in the period.
     */
    fun rowDueAgain(s: BillState, today: LocalDate): String =
        row(s, today) + ", " + BillStates.dueWords(ChronoUnit.DAYS.between(today, s.nextDue)).replaceFirst("due", "due again")

    /** The bill's own page in a line: where it stands, with the count of days. The count is said here and not again beside the date. */
    fun headline(s: BillState): String = when (s.status) {
        BillStatus.Paid -> "Paid for this cycle"
        BillStatus.Overdue, BillStatus.DueToday, BillStatus.Upcoming -> BillStates.dueWords(s.daysUntilDue).replaceFirstChar { it.uppercase() }
    }

    /** What the headline rests on: the payment found, or that none has been. */
    fun basis(s: BillState, today: LocalDate): String = when (s.status) {
        BillStatus.Overdue -> "No matching payment found since ${date(s.dueDate.minusDays(s.cadence.early.toLong()), today)}."
        BillStatus.DueToday, BillStatus.Upcoming -> "No payment for this due date has been read yet."
        BillStatus.Paid -> {
            val paid = s.paid; val on = s.paidOn
            if (paid == null || on == null) "" else "${Detector.rupees(paid.paidMinor)} on ${date(on, today)}, ${BillStates.differenceWords(s.differenceMinor) ?: "as expected"}."
        }
    }

    /** The date beside "Repeats": a label, the date, and a line under it. */
    data class DueField(val label: String, val value: String, val caption: String)

    /**
     * While a bill is unpaid this is its due date, with the one after it beneath; the headline has already said how far off it
     * is. Once paid it is the next due date, and how far off that is, which nothing else on the page says.
     */
    fun dueField(s: BillState, today: LocalDate): DueField = when (s.status) {
        BillStatus.Paid -> DueField("Next due", s.nextDue.format(weekdayDate), BillStates.dueWords(ChronoUnit.DAYS.between(today, s.nextDue)))
        BillStatus.Overdue, BillStatus.DueToday, BillStatus.Upcoming -> DueField("Due date", s.dueDate.format(weekdayDate), "After that, ${date(s.followingDue, today)}")
    }

    /** A suggestion's line: when its next payment is looked for. Once that day has gone it says so, and never calls a past day "next". */
    fun suggestionNext(s: Suggestion, today: LocalDate): String =
        if (s.nextDue.isBefore(today)) "Expected around ${date(s.nextDue, today)}, not seen yet" else "Next around ${date(s.nextDue, today)}"
}

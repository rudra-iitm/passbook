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
 * [dueDate] is the due date the bill is waiting on: the oldest one not paid, or once paid the one the payment settled.
 * [daysUntilDue] is negative once that date has passed.
 * [paid] is the payment that settled [dueDate], [differenceMinor] is paid minus expected (0 when not paid).
 * [nextDue] is the next date money is expected to leave: [dueDate] while unpaid, the following due date once paid.
 * [followingDue] is the due date after [dueDate], paid or not.
 * [history] is every payment that matches the bill, newest first.
 * [payeePaid] is every payment to the bill's payee whatever its amount, newest first; [history] is the part of it near the amount expected.
 * [missed] are the due dates that have passed without a payment, oldest first. It is empty unless the bill is overdue, and then
 * [dueDate] is its first.
 * [comingDue] is the first due date from today on that is not paid. An overdue bill has one too: the next one is still expected.
 * [late] is set when the newest payment fell in the waiting due date's own cycle and was counted for the due date before it.
 * [lastPaidOn] is the day of the newest matching payment.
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
    val payeePaid: List<BillTxn> = history,
    val missed: List<LocalDate> = if (status == BillStatus.Overdue) listOf(dueDate) else emptyList(),
    val comingDue: LocalDate = if (status == BillStatus.Overdue) followingDue else nextDue,
    val late: Late? = null,
    val lastPaidOn: LocalDate? = paidOn,
) {
    /**
     * Whether this is a card's bill followed from the bank's side: the payments matched to it are filed as paying a card. What a
     * card asks for is on its statement, which the Cards page reads and Bills lists under "Card bills". So such a bill is kept
     * apart from the tracked bills' lists and totals ([BillsUi.cardSide]) and from the regular payments, where paying a card
     * was never counted: the same card bill stood on the page twice, at two amounts, and once in the figure at the top.
     */
    val forCard: Boolean get() = history.firstOrNull()?.categoryName == Detector.CARD_PAYMENT

    /** A payment made on [on] and counted for the due date [due], which had passed. */
    data class Late(val on: LocalDate, val due: LocalDate)

    /**
     * The due dates from today up to and including [until] that are not paid, soonest first. A weekly bill has four or five in
     * thirty days. They are stepped from the bill's own first due date, so a bill due on the 31st does not drift to the 28th.
     */
    fun dueBy(until: LocalDate): List<LocalDate> {
        val anchor = LocalDate.ofEpochDay(bill.anchorEpochDay)
        var k = 0
        while (k < 5_000 && cadence.step(anchor, k).isBefore(comingDue)) k++
        return generateSequence(k) { it + 1 }.map { cadence.step(anchor, it) }.takeWhile { !it.isAfter(until) }.toList()
    }
}

/** Pure: works out each bill's state from the bill and the outgoing payments. */
object BillStates {
    /**
     * The one rule for where a bill stands. [paid]: a matching payment was found for the cycle [dueDate] belongs to.
     *
     * There is no grace period. An unpaid bill is overdue from the day after its due date, the same day the Cards page calls a
     * card bill overdue, and it stays overdue until a matching payment is read ([compute] keeps the due date it is waiting on).
     * A bill that sat under "Upcoming" as "was due 5 days ago" told the owner two things at once; with no days of grace no page can.
     */
    fun statusOf(dueDate: LocalDate, today: LocalDate, paid: Boolean): BillStatus = when {
        paid -> BillStatus.Paid
        today.isAfter(dueDate) -> BillStatus.Overdue
        today == dueDate -> BillStatus.DueToday
        else -> BillStatus.Upcoming
    }

    /**
     * A payment belongs to a bill when the payee is the same ([BillPayee], under any spelling of its name) and the amount is
     * within 30% of the expected amount (or within ₹50, for small bills). Wide enough for a utility bill that moves
     * month to month, narrow enough to leave unrelated purchases from the same payee out.
     */
    fun amountMatches(expectedMinor: Long, paidMinor: Long): Boolean =
        abs(paidMinor - expectedMinor) <= max(expectedMinor * 30 / 100, 5_000L)

    fun matches(bill: Bill, t: BillTxn): Boolean =
        t.amountMinor < 0 && BillPayee.same(bill, t) && amountMatches(bill.expectedAmountMinor, t.paidMinor)

    /**
     * Where [bill] stands on [today], from the payments read.
     *
     * A bill's due dates run on from its first ([Bill.anchorEpochDay]), and each has a cycle that opens [Cadence.early] days
     * before it and closes when the next one opens. The matching payments are taken oldest first, each settling one due date:
     *  - A payment settles the due date of the cycle it falls in. Due dates before that one are then let go: a payment made on
     *    time says the bill is being paid, whatever was not read earlier.
     *  - But when an older due date is still unpaid and the payment came more than [Cadence.tolerance] days before the due date
     *    of the cycle it falls in, it is late for the one before, and its own cycle's due date is still expected. A bill due on
     *    the 5th and paid on 27 December was paid three weeks late; it was not paid nine days early for January.
     *  - A payment in a cycle already paid, nearer the next due date than its own, is the next one's, paid ahead.
     *
     * A due date that nothing settled stays unpaid. So an unpaid bill is overdue from the day after its due date until a
     * matching payment is read or the owner changes the bill; it does not turn "Upcoming" when the next cycle opens, as it did.
     *
     * Only what could have been read is asked for: due dates from before the first payment in the ledger are not. With no
     * payment read at all, only the cycle today falls in is.
     *
     * [taken] are payments that are another bill's ([all]), by id: they match this bill too, and are not its.
     */
    fun compute(bill: Bill, txns: List<BillTxn>, today: LocalDate, zone: ZoneId, taken: Set<Long> = emptySet()): BillState {
        val cadence = Cadence.of(bill.cadence)
        val anchor = LocalDate.ofEpochDay(bill.anchorEpochDay)
        val early = cadence.early.toLong()
        val payeePaid = txns.filter { it.amountMinor < 0 && BillPayee.same(bill, it) }.sortedByDescending { it.postedAt }
        val history = payeePaid.filter { it.id !in taken && amountMatches(bill.expectedAmountMinor, it.paidMinor) }
        fun day(t: BillTxn) = Detector.day(t.postedAt, zone)
        fun due(k: Int) = cadence.step(anchor, k)
        fun opens(k: Int) = due(k).minusDays(early)

        // The cycle today falls in: the last one already open.
        var now = 0
        while (now < 5_000 && !today.isBefore(opens(now + 1))) now++
        val ledgerFrom = txns.minOfOrNull { it.postedAt }?.let { Detector.day(it, zone) }
        val first = if (ledgerFrom == null) now else (0..now).firstOrNull { !due(it).isBefore(ledgerFrom) } ?: (now + 1)

        val settled = HashMap<Int, BillTxn>()
        var last = first - 1                    // the newest due date settled; nothing before `first` is asked for
        var w = -1                              // the cycle the payment in hand falls in
        for (p in history.asReversed()) {
            val d = day(p)
            while (w < 5_000 && !d.isBefore(opens(w + 1))) w++
            if (w < first) continue
            val owed = last + 1
            when {
                w >= owed -> {
                    val lateForTheOneBefore = owed < w && d.isBefore(due(w).minusDays(cadence.tolerance.toLong()))
                    last = if (lateForTheOneBefore) w - 1 else w
                    settled[last] = p
                }
                w == last && ChronoUnit.DAYS.between(d, due(w + 1)) < abs(ChronoUnit.DAYS.between(due(w), d)) -> { last = w + 1; settled[last] = p }
                // Otherwise it is a second payment in a cycle already paid, and settles nothing.
            }
        }

        val lastPaidOn = history.firstOrNull()?.let(::day)
        val paid = settled[last]?.takeIf { last >= now }
        if (paid != null) {
            val next = due(last + 1)
            return BillState(
                bill, BillStatus.Paid, cadence, due(last), ChronoUnit.DAYS.between(today, due(last)), paid, day(paid),
                paid.paidMinor - bill.expectedAmountMinor, next, history, next, payeePaid, emptyList(), next, null, lastPaidOn,
            )
        }
        val owed = last + 1
        val dueDate = due(owed)
        val missed = (owed..now).map(::due).filter { it.isBefore(today) }
        val coming = generateSequence(owed) { it + 1 }.map(::due).first { !it.isBefore(today) }
        val late = settled[owed - 1]?.let(::day)?.takeIf { !it.isBefore(opens(owed)) }?.let { BillState.Late(it, due(owed - 1)) }
        return BillState(
            bill, statusOf(dueDate, today, paid = false), cadence, dueDate, ChronoUnit.DAYS.between(today, dueDate), null, null,
            0L, dueDate, history, due(owed + 1), payeePaid, missed, coming, late, lastPaidOn,
        )
    }

    /**
     * Every bill's state, with each payment counted for one bill. Two tracked bills of one payee at nearby amounts (two plans of
     * one service) both match a payment: it is the bill's whose expected amount it is nearer, and the older bill's when they are
     * as near. One ₹299 payment marked a ₹299 bill and a ₹349 bill paid, and "Paid this cycle" said ₹598. A bill that is
     * ignored takes no payment from a tracked one.
     */
    fun all(bills: List<Bill>, txns: List<BillTxn>, today: LocalDate, zone: ZoneId): List<BillState> {
        val active = bills.filter { it.status == Bill.ACTIVE }
        val taken = HashMap<Long, HashSet<Long>>()      // a bill's id, and the payments matching it that are another bill's
        if (active.size > 1) for (t in txns) {
            val fits = active.filter { matches(it, t) }
            if (fits.size < 2) continue
            val owner = fits.minWith(compareBy<Bill> { abs(it.expectedAmountMinor - t.paidMinor) }.thenBy { it.id })
            for (b in fits) if (b !== owner) taken.getOrPut(b.id) { HashSet() } += t.id
        }
        return bills.map { compute(it, txns, today, zone, taken[it.id].orEmpty()) }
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

    /**
     * How often a bill repeats, as its line and its page say it. A bill whose stored rhythm this version does not know (one
     * written by a later version, or damaged) is shown and counted as monthly, and says that it is.
     */
    fun rhythm(s: BillState): String = if (Cadence.read(s.bill.cadence) != null) s.cadence.label else "Read as monthly"

    /** Under "Repeats" on such a bill's page: what was stored, and that it is not known. Null for a rhythm that is known. */
    fun rhythmNotKnown(bill: Bill): String? = if (Cadence.read(bill.cadence) != null) null else "The rhythm stored for this bill, “${bill.cadence}”, is not one this version knows."

    /** "5 Nov", with the year only when it is not [today]'s. */
    fun date(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) dayMonth else dayMonthYear)

    /**
     * A bill's line in a list, after how often it repeats: "due in 5 days", "was due 3 days ago", "paid 5 Nov". An overdue bill
     * is dated from the oldest due date not paid, and says how many have gone by once there is more than one.
     */
    fun row(s: BillState, today: LocalDate): String = when (s.status) {
        BillStatus.Paid -> "paid " + (s.paidOn?.let { date(it, today) } ?: "this cycle")
        BillStatus.Overdue -> BillStates.dueWords(s.daysUntilDue) + if (s.missed.size > 1) ", ${s.missed.size} payments missed" else ""
        BillStatus.DueToday, BillStatus.Upcoming -> BillStates.dueWords(s.daysUntilDue)
    }

    /**
     * The line of a bill that stands one way for one due date and is counted again for its next: paid this cycle and due again
     * in the period, or overdue and due again in the period. It says both, since the totals above the list count both.
     */
    fun rowDueAgain(s: BillState, today: LocalDate): String =
        row(s, today) + ", " + BillStates.dueWords(ChronoUnit.DAYS.between(today, s.comingDue)).replaceFirst("due", "due again")

    /** The bill's own page in a line: where it stands, with the count of days. The count is said here and not again beside the date. */
    fun headline(s: BillState): String = when (s.status) {
        BillStatus.Paid -> "Paid for this cycle"
        BillStatus.Overdue, BillStatus.DueToday, BillStatus.Upcoming -> BillStates.dueWords(s.daysUntilDue).replaceFirstChar { it.uppercase() }
    }

    /**
     * What the headline rests on: the payment found, or that none has been. An overdue bill names the last payment that was
     * read, which is a day the owner can check. A payment that came close to this due date and was counted for the one before
     * is named too, so the page does not seem to have missed it.
     */
    fun basis(s: BillState, today: LocalDate): String = when (s.status) {
        BillStatus.Overdue -> s.late?.let { "${countedBefore(it, today)} No payment for this due date has been read." }
            ?: s.lastPaidOn?.let { "No matching payment since the one on ${date(it, today)}." } ?: "No matching payment has been read."
        BillStatus.DueToday, BillStatus.Upcoming -> "No payment for this due date has been read yet." + (s.late?.let { " " + countedBefore(it, today) } ?: "")
        BillStatus.Paid -> {
            val paid = s.paid; val on = s.paidOn
            if (paid == null || on == null) "" else "${Detector.rupees(paid.paidMinor)} on ${date(on, today)}, ${BillStates.differenceWords(s.differenceMinor) ?: "as expected"}."
        }
    }

    private fun countedBefore(l: BillState.Late, today: LocalDate) = "The payment on ${date(l.on, today)} was counted for the due date before, ${date(l.due, today)}."

    /** The date beside "Repeats": a label, the date, and a line under it. */
    data class DueField(val label: String, val value: String, val caption: String)

    /**
     * While a bill is unpaid this is its due date, with the one after it beneath; the headline has already said how far off it
     * is. Once paid it is the next due date, and how far off that is, which nothing else on the page says. With more than one
     * due date gone by it is the oldest, and the line beneath counts them and gives the next one still to come.
     */
    fun dueField(s: BillState, today: LocalDate): DueField = when (s.status) {
        BillStatus.Paid -> DueField("Next due", s.nextDue.format(weekdayDate), BillStates.dueWords(ChronoUnit.DAYS.between(today, s.nextDue)))
        BillStatus.Overdue, BillStatus.DueToday, BillStatus.Upcoming -> DueField("Due date", s.dueDate.format(weekdayDate),
            if (s.missed.size > 1) "${s.missed.size} payments missed. After those, ${date(s.comingDue, today)}" else "After that, ${date(s.followingDue, today)}")
    }

    /** A suggestion's line: when its next payment is looked for. Once that day has gone it says so, and never calls a past day "next". */
    fun suggestionNext(s: Suggestion, today: LocalDate): String =
        if (s.nextDue.isBefore(today)) "Expected around ${date(s.nextDue, today)}, not seen yet" else "Next around ${date(s.nextDue, today)}"
}

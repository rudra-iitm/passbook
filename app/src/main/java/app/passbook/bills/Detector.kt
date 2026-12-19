package app.passbook.bills

import app.passbook.ui.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/**
 * How often a bill repeats.
 * [perYear]: how many payments a year it means, for what a bill costs a year.
 * [tolerance]: how many days either side of the expected date still counts as on time when detecting.
 * [early]: how many days before a due date its cycle opens (a payment that early belongs to that due date).
 * There is no grace period here: when an unpaid bill becomes overdue is decided in one place, [BillStates.statusOf].
 */
enum class Cadence(val key: String, val label: String, val every: String, val perYear: Int, val tolerance: Int, val early: Int) {
    Weekly("weekly", "Weekly", "every week", 52, 1, 2),
    Monthly("monthly", "Monthly", "every month", 12, 5, 10),
    Quarterly("quarterly", "Quarterly", "every 3 months", 4, 10, 30),
    /** Set up by hand only: two payments a year apart are too few for the detector to call a rhythm. */
    Yearly("yearly", "Yearly", "every year", 1, 15, 30);

    /** The due date [k] cycles after [from]. Month steps keep the day of month, clipped to the month's length. */
    fun step(from: LocalDate, k: Int): LocalDate = when (this) {
        Weekly -> from.plusWeeks(k.toLong())
        Monthly -> from.plusMonths(k.toLong())
        Quarterly -> from.plusMonths(3L * k)
        Yearly -> from.plusYears(k.toLong())
    }

    /** How many cycles lie between two payments: 1, 2 (one cycle missing), or 0 when the gap fits neither. */
    fun cyclesBetween(a: LocalDate, b: LocalDate): Int =
        (1..2).firstOrNull { abs(ChronoUnit.DAYS.between(step(a, it), b)) <= tolerance } ?: 0

    companion object {
        /** The rhythm stored under [key], whatever its case or spacing. Null when it is none this version knows. */
        fun read(key: String): Cadence? = key.trim().lowercase().let { k -> entries.firstOrNull { it.key == k } }

        /**
         * As [read], with a rhythm this version does not know taken as monthly so the bill can still be shown and counted.
         * The pages say so of such a bill ([BillWords.rhythm]): read as monthly without a word, a yearly bill looked like twelve.
         */
        fun of(key: String): Cadence = read(key) ?: Monthly
    }
}

/** A recurring payment found in the history, not yet confirmed by the owner. */
data class Suggestion(
    val payeeKey: String,
    val name: String,
    val expectedAmountMinor: Long,      // positive paise
    val cadence: Cadence,
    val occurrences: List<BillTxn>,     // oldest first
    val lastPaidOn: LocalDate,
    val nextDue: LocalDate,
    val sameAmount: Boolean,
    val tag: String,                    // Subscription | Bill | Regular payment
    val reason: String,
) {
    /** Stable across ledger rebuilds, for list keys. */
    val key: String get() = "$payeeKey|${cadence.key}|$expectedAmountMinor"
}

/**
 * Finds recurring outgoing payments: the same payee, similar amounts, a regular gap.
 *
 * Rules, in plain words:
 *  - Payments are grouped by payee, then by amount (within a group no amount is more than 20% above the smallest).
 *  - Every gap in a group must fit one cadence: monthly within 5 days, weekly within 1, quarterly within 10.
 *    One missing cycle is allowed once there are at least three payments.
 *  - Identical amounts need 2 payments (3 for weekly). Varying amounts need 3 (4 for weekly).
 *  - Payments to people need 3 identical amounts (rent). Own transfers never count.
 *  - The last payment must be recent enough that the next one is not more than a cycle late.
 */
object Detector {
    /** The category a payment made to a credit card is filed under, and the tag of a suggestion made from such payments. */
    const val CARD_PAYMENT = "Card payment"
    const val CARD_BILL = "Card bill"

    private const val SPREAD = 1.20
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun detect(txns: List<BillTxn>, today: LocalDate, zone: ZoneId): List<Suggestion> =
        txns.asSequence()
            .filter { it.amountMinor < 0 && !it.isOwnTransfer && it.payeeKey != null }
            .groupBy { it.payeeKey!! }
            .flatMap { (key, group) -> amountGroups(group).mapNotNull { fromGroup(key, it, today, zone) } }
            .sortedWith(compareByDescending<Suggestion> { it.lastPaidOn }.thenBy { it.name })

    /**
     * Suggestions the owner has not already answered: no active or ignored bill covers the same payee and amount. The payee is
     * the same under any spelling of its name ([BillPayee]), as it is when a bill is matched to its payments, so a payment a
     * bill already counts is never offered as a second bill.
     */
    fun suggest(txns: List<BillTxn>, bills: List<Bill>, today: LocalDate, zone: ZoneId): List<Suggestion> =
        detect(txns, today, zone).filter { s ->
            bills.none { b -> BillPayee.same(b, s) && (BillStates.amountMatches(b.expectedAmountMinor, s.expectedAmountMinor) || s.occurrences.any { BillStates.amountMatches(b.expectedAmountMinor, it.paidMinor) }) }
        }

    private fun amountGroups(group: List<BillTxn>): List<List<BillTxn>> {
        val out = mutableListOf<MutableList<BillTxn>>()
        for (t in group.sortedBy { it.paidMinor }) {
            val current = out.lastOrNull()
            if (current != null && t.paidMinor <= current.first().paidMinor * SPREAD) current += t else out += mutableListOf(t)
        }
        return out
    }

    private const val INVESTMENT = "Investment"

    private val EVERYDAY = setOf("Groceries", "Eating out", "Transport", "Shopping", "Health", "Travel", "Entertainment")

    private fun fromGroup(key: String, group: List<BillTxn>, today: LocalDate, zone: ZoneId): Suggestion? {
        if (group.size < 2) return null
        val byDate = group.sortedBy { it.postedAt }
        val days = byDate.map { day(it.postedAt, zone) }
        val same = byDate.all { it.paidMinor == byDate.first().paidMinor }
        val person = byDate.any { it.isPerson }
        if (person && !same) return null
        // Shops you simply visit often are not bills. Day-to-day categories qualify only when the amount is identical every time.
        val everyday = byDate.any { it.categoryName in EVERYDAY }
        if (everyday && !same) return null
        // Money put into investments on a rhythm is a SIP, not a bill: it is on Investments, and Regular money leaves it out of
        // spending. Offered here it was a bill to "add" that would then count as due every month.
        if (byDate.any { it.categoryName == INVESTMENT }) return null

        val cadence = listOf(Cadence.Monthly, Cadence.Weekly, Cadence.Quarterly).firstOrNull { c ->
            val need = when {
                person -> 3
                c == Cadence.Weekly -> if (same) 3 else 4
                else -> if (same) 2 else 3
            }
            if (byDate.size < need) return@firstOrNull false
            val gaps = days.zipWithNext { a, b -> c.cyclesBetween(a, b) }
            gaps.none { it == 0 } && gaps.count { it == 2 } <= (if (byDate.size >= 3) 1 else 0) && gaps.count { it == 1 } + 1 >= need - 1
        } ?: return null

        val last = days.last()
        // Stopped long ago: the payment after next would already be later than a payment is allowed to be. Not worth suggesting.
        if (cadence.step(last, 2).plusDays(cadence.tolerance.toLong()).isBefore(today)) return null

        val name = byDate.last().payee ?: byDate.last().payeeRaw ?: return null
        val amounts = byDate.map { it.paidMinor }.sorted()
        val expected = if (same) amounts.first() else amounts[amounts.size / 2]
        val tag = when {
            person -> "Regular payment"
            byDate.any { it.categoryName == CARD_PAYMENT } -> CARD_BILL
            byDate.any { it.categoryName == "Rent" } -> "Rent"
            same || byDate.any { it.categoryName == "Subscriptions" } -> "Subscription"
            else -> "Bill"
        }
        return Suggestion(key, name, expected, cadence, byDate, last, cadence.step(last, 1), same, tag, reason(name, amounts, days, cadence))
    }

    /** "₹199 to Example on 5 Sep, 5 Oct, 5 Nov — about monthly". Always says what was seen, never a guess. */
    fun reason(name: String, sortedAmounts: List<Long>, days: List<LocalDate>, cadence: Cadence): String {
        val lo = sortedAmounts.first(); val hi = sortedAmounts.last()
        val amount = if (lo == hi) rupees(lo) else "Between ${rupees(lo)} and ${rupees(hi)}"
        val shown = days.takeLast(4).joinToString(", ") { it.format(dayMonth) }
        val earlier = days.size - 4
        val dates = if (earlier > 0) "$shown and $earlier earlier" else shown
        return "$amount to $name on $dates — about ${cadence.label.lowercase()}"
    }

    fun rupees(minor: Long): String = Money.plain(minor, paise = minor % 100 != 0L)
    fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
}

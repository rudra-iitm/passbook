package app.passbook.data

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Queries for Home, the breakdown and the category list. A period is a list of cash-flow months (yyyy-MM). */

private const val JOINED = "FROM Txn t JOIN Account a ON a.id = t.accountId LEFT JOIN Category c ON c.id = t.categoryId"

/** Same rule as PassbookDao: outgoing, not excluded, on a counted account, and not a transfer. */
private const val IS_SPEND = "t.amountMinor < 0 AND t.excluded = 0 AND a.countInSpend = 1 AND (c.kind IS NULL OR c.kind = 'expense')"

/** A refund matched to the payment it returns ([Spending.REFUND_SOURCE]): filed under that payment's expense category and month, it is taken off spending there. */
private const val IS_REFUND = "t.amountMinor > 0 AND t.categorySource = 'refund' AND t.excluded = 0 AND a.countInSpend = 1 AND c.kind = 'expense'"

private const val IS_NETTED = "(($IS_SPEND) OR ($IS_REFUND))"

/** Cash flow counts both directions and leaves out own transfers and card payments. */
private const val IS_FLOW = "t.excluded = 0 AND a.countInSpend = 1 AND (c.kind IS NULL OR c.kind != 'transfer')"

private const val TXN_ROW = "SELECT $TXN_ROW_COLUMNS"

/** Money back filed under Refund, with no payment matched to it ([Spending.isUnmatchedRefund]): not income, and not taken off any spending. */
private const val IS_UNMATCHED_REFUND = "t.amountMinor > 0 AND t.categoryId = ${Seed.REFUND}"

/**
 * One transaction that counts towards cash flow. [refund]: a refund matched to its payment, which lowers money out; [month] its
 * cash-flow month. [unmatchedRefund]: money back with no payment matched to it, counted on a line of its own rather than as money in.
 */
data class FlowRow(val postedAt: Long, val amountMinor: Long, val refund: Boolean = false, val month: String? = null, val unmatchedRefund: Boolean = false)

@Dao
interface HomeDao {
    /** Spending, with matched refunds taken off their payment's category in its month; no category's month counts below nothing. */
    @Query("SELECT COALESCE(SUM(net), 0) FROM (SELECT MAX(0, SUM(-t.amountMinor)) AS net $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED GROUP BY t.cashflowMonth, t.categoryId)")
    fun spend(months: List<String>): Flow<Long>

    /** Per category, netted as in [spend]. [CategoryTotal.count] counts payments, not refunds. A category refunded in full is left out. */
    @Query("""SELECT categoryId, name, SUM(net) AS totalMinor, SUM(n) AS count FROM (
        SELECT t.categoryId AS categoryId, c.name AS name, MAX(0, SUM(-t.amountMinor)) AS net, SUM(CASE WHEN t.amountMinor < 0 THEN 1 ELSE 0 END) AS n
        $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED GROUP BY t.cashflowMonth, t.categoryId)
        GROUP BY categoryId HAVING SUM(net) > 0 ORDER BY totalMinor DESC""")
    fun breakdown(months: List<String>): Flow<List<CategoryTotal>>

    /**
     * Spending per cash-flow month and category, netted but not yet floored at nothing: what [Categories.rollUp] turns into the figures
     * Home, the breakdown and the category pages show, with each subcategory counted inside its parent.
     */
    @Query("SELECT t.cashflowMonth AS month, t.categoryId AS categoryId, SUM(-t.amountMinor) AS netMinor, SUM(CASE WHEN t.amountMinor < 0 THEN 1 ELSE 0 END) AS count $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED GROUP BY t.cashflowMonth, t.categoryId")
    fun cells(months: List<String>): Flow<List<Categories.Cell>>

    /** The payments of several categories (a parent and its subcategories) and the refunds taken off them. */
    @Query("$TXN_ROW $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED AND t.categoryId IN (:ids) ORDER BY t.postedAt DESC")
    fun spendTxnsIn(months: List<String>, ids: List<Long>): Flow<List<TxnRow>>

    /** The payments of one category and the refunds taken off them. */
    @Query("$TXN_ROW $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED AND ((:categoryId IS NULL AND t.categoryId IS NULL) OR t.categoryId = :categoryId) ORDER BY t.postedAt DESC")
    fun spendTxns(months: List<String>, categoryId: Long?): Flow<List<TxnRow>>

    @Query("SELECT t.postedAt AS postedAt, t.amountMinor AS amountMinor, ($IS_REFUND) AS refund, t.cashflowMonth AS month, ($IS_UNMATCHED_REFUND) AS unmatchedRefund $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_FLOW ORDER BY t.postedAt")
    fun flowRows(months: List<String>): Flow<List<FlowRow>>

    @Query("SELECT MIN(postedAt) FROM Txn") fun earliestTxnAt(): Flow<Long?>

    /** Every payment that counts as spending in the months given, for the Home summary and the budget. Payments are positive, matched refunds negative. */
    @Query("SELECT t.postedAt AS postedAt, -t.amountMinor AS amountMinor, t.payee AS payee, c.name AS category, t.cashflowMonth AS month, t.categoryId AS categoryId $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_NETTED ORDER BY t.postedAt")
    fun spendRows(months: List<String>): Flow<List<app.passbook.ai.Spend>>

    /** Money moved into investments in the period: outgoing rows categorised as Investment. */
    @Query("SELECT COALESCE(SUM(-t.amountMinor), 0) $JOINED WHERE t.cashflowMonth IN (:months) AND t.amountMinor < 0 AND t.excluded = 0 AND c.name = 'Investment'")
    fun invested(months: List<String>): Flow<Long>

    /** The largest movements that count towards cash flow in the period, biggest first. */
    @Query("$TXN_ROW $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_FLOW ORDER BY ABS(t.amountMinor) DESC LIMIT 40")
    fun flowTxns(months: List<String>): Flow<List<TxnRow>>
}

/**
 * Home's category figures with each subcategory counted inside its parent ([Categories.rollUp]), following the owner's categories as
 * they change. Their sum is the period's spending, the same figure as [HomeDao.spend] when there are no subcategories.
 */
fun HomeDao.rolledUp(months: List<String>, book: Flow<CategoryBook> = Categories.book): Flow<List<Categories.Line>> =
    kotlinx.coroutines.flow.combine(cells(months), book) { c, b -> Categories.rollUp(c, b) }

/** The period's spending, as the sum of [rolledUp]'s figures: what Home, the widget and the breakdown say was spent. */
fun HomeDao.rolledSpend(months: List<String>, book: Flow<CategoryBook> = Categories.book): Flow<Long> =
    kotlinx.coroutines.flow.combine(cells(months), book) { c, b -> Categories.total(Categories.rollUp(c, b)) }

/** [rolledUp] as the breakdown's rows: one per top-level category, its subcategories counted inside it. */
fun HomeDao.rolledBreakdown(months: List<String>, book: Flow<CategoryBook> = Categories.book): Flow<List<CategoryTotal>> =
    kotlinx.coroutines.flow.combine(cells(months), book) { c, b -> Categories.rollUp(c, b).map { CategoryTotal(it.categoryId, it.name, it.totalMinor, it.count) } }

/** One day that has at least one transaction: that day's net and the running total up to and including it. */
data class FlowDay(val day: LocalDate, val netMinor: Long, val runningMinor: Long)

/**
 * Money in and out over a period. [outMinor] is positive. [days] holds only days with transactions. [refundsMinor] is money back
 * with no payment matched to it: it is not money in (it is not earned), so it is its own line, and it is in the net, since it did arrive.
 *
 * A refund matched to a payment lowers [outMinor], which never goes below nothing: "money out" is what was paid, and less than
 * nothing was never paid. When the period's matched refunds come to more than its payments (a day that holds only the refund of
 * a payment made days before), what is left over is [refundedBeyondMinor]. It did arrive, so it is in [netMinor]; dropping it
 * made such a day's net nothing while its header on the Transactions list said the money came back.
 */
data class CashFlow(val inMinor: Long, val outMinor: Long, val inCount: Int, val outCount: Int, val days: List<FlowDay>, val refundsMinor: Long = 0, val refundCount: Int = 0,
    val refundedBeyondMinor: Long = 0) {
    /** Everything that moved, added up: the same figure as the last day's running total. */
    val netMinor: Long get() = inMinor + refundsMinor + refundedBeyondMinor - outMinor
    /** Enough days with transactions for a line to say something: fewer than three would be a dot or a single stroke, and one day an axis from a day to itself. */
    val chartable: Boolean get() = days.size >= 3

    companion object {
        val Empty = CashFlow(0, 0, 0, 0, emptyList())

        fun of(rows: List<FlowRow>, zone: ZoneId = MoneyTime.zone): CashFlow {
            var inSum = 0L; var outSum = 0L; var inN = 0; var outN = 0; var backSum = 0L; var backN = 0
            val byDay = sortedMapOf<LocalDate, Long>()
            for (r in rows) {
                // A matched refund is not money in: it lowers what went out.
                if (r.refund) outSum -= r.amountMinor
                // One with no payment matched lowers no spending and is not income either: it is counted on its own.
                else if (r.unmatchedRefund && r.amountMinor > 0) { backSum += r.amountMinor; backN++ }
                else if (r.amountMinor > 0) { inSum += r.amountMinor; inN++ } else if (r.amountMinor < 0) { outSum -= r.amountMinor; outN++ } else continue
                val posted = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
                // A refund that came after its payment's month is drawn on that month's last day, so the period's line stays inside it.
                val end = if (r.refund) r.month?.let { runCatching { java.time.YearMonth.parse(it).atEndOfMonth() }.getOrNull() } else null
                val day = if (end != null && posted.isAfter(end)) end else posted
                byDay[day] = (byDay[day] ?: 0L) + r.amountMinor
            }
            var running = 0L
            val days = byDay.map { (day, net) -> running += net; FlowDay(day, net, running) }
            // Money out is shown no lower than nothing; what the refunds came to beyond the payments is kept, so the net loses nothing.
            return CashFlow(inSum, outSum.coerceAtLeast(0), inN, outN, days, backSum, backN, (-outSum).coerceAtLeast(0))
        }
    }
}

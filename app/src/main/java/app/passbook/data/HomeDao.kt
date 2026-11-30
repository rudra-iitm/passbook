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

/** Cash flow counts both directions and leaves out own transfers and card payments. */
private const val IS_FLOW = "t.excluded = 0 AND a.countInSpend = 1 AND (c.kind IS NULL OR c.kind != 'transfer')"

private const val TXN_ROW = """
    SELECT t.id, t.postedAt, t.amountMinor, t.payee, t.categoryId, c.name AS categoryName, c.kind AS categoryKind,
           a.name AS accountName, a.masked, t.inStatement, t.cashflowMonth, t.payeeRaw, t.categorySource, t.mode
"""

/** One transaction that counts towards cash flow. */
data class FlowRow(val postedAt: Long, val amountMinor: Long)

@Dao
interface HomeDao {
    @Query("SELECT COALESCE(SUM(-t.amountMinor), 0) $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_SPEND")
    fun spend(months: List<String>): Flow<Long>

    @Query("SELECT t.categoryId AS categoryId, c.name AS name, SUM(-t.amountMinor) AS totalMinor, COUNT(*) AS count $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_SPEND GROUP BY t.categoryId ORDER BY totalMinor DESC")
    fun breakdown(months: List<String>): Flow<List<CategoryTotal>>

    @Query("$TXN_ROW $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_SPEND AND ((:categoryId IS NULL AND t.categoryId IS NULL) OR t.categoryId = :categoryId) ORDER BY t.postedAt DESC")
    fun spendTxns(months: List<String>, categoryId: Long?): Flow<List<TxnRow>>

    @Query("SELECT t.postedAt AS postedAt, t.amountMinor AS amountMinor $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_FLOW ORDER BY t.postedAt")
    fun flowRows(months: List<String>): Flow<List<FlowRow>>

    @Query("SELECT MIN(postedAt) FROM Txn") fun earliestTxnAt(): Flow<Long?>

    /** Every payment that counts as spending in the months given, for the Home summary. Amounts are positive. */
    @Query("SELECT t.postedAt AS postedAt, -t.amountMinor AS amountMinor, t.payee AS payee, c.name AS category $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_SPEND ORDER BY t.postedAt")
    fun spendRows(months: List<String>): Flow<List<app.passbook.ai.Spend>>

    /** Money moved into investments in the period: outgoing rows categorised as Investment. */
    @Query("SELECT COALESCE(SUM(-t.amountMinor), 0) $JOINED WHERE t.cashflowMonth IN (:months) AND t.amountMinor < 0 AND t.excluded = 0 AND c.name = 'Investment'")
    fun invested(months: List<String>): Flow<Long>

    /** The largest movements that count towards cash flow in the period, biggest first. */
    @Query("$TXN_ROW $JOINED WHERE t.cashflowMonth IN (:months) AND $IS_FLOW ORDER BY ABS(t.amountMinor) DESC LIMIT 40")
    fun flowTxns(months: List<String>): Flow<List<TxnRow>>
}

/** One day that has at least one transaction: that day's net and the running total up to and including it. */
data class FlowDay(val day: LocalDate, val netMinor: Long, val runningMinor: Long)

/** Money in and out over a period. [outMinor] is positive. [days] holds only days with transactions. */
data class CashFlow(val inMinor: Long, val outMinor: Long, val inCount: Int, val outCount: Int, val days: List<FlowDay>) {
    val netMinor: Long get() = inMinor - outMinor

    companion object {
        val Empty = CashFlow(0, 0, 0, 0, emptyList())

        fun of(rows: List<FlowRow>, zone: ZoneId = MoneyTime.zone): CashFlow {
            var inSum = 0L; var outSum = 0L; var inN = 0; var outN = 0
            val byDay = sortedMapOf<LocalDate, Long>()
            for (r in rows) {
                if (r.amountMinor > 0) { inSum += r.amountMinor; inN++ } else if (r.amountMinor < 0) { outSum -= r.amountMinor; outN++ } else continue
                val day = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
                byDay[day] = (byDay[day] ?: 0L) + r.amountMinor
            }
            var running = 0L
            val days = byDay.map { (day, net) -> running += net; FlowDay(day, net, running) }
            return CashFlow(inSum, outSum, inN, outN, days)
        }
    }
}

package app.passbook.data

import app.passbook.ai.Spend

/**
 * How spending is summed wherever it is shown. A refund matched to the payment it returns ([REFUND_SOURCE]) is filed by the
 * ledger build under that payment's category and in that payment's cash-flow month; here it is taken off that category in that
 * month. Each category's month is then counted as no less than nothing, so a refund can never make spending negative.
 * The same rule is written in SQL in [HomeDao] for Home, the breakdown and the budget rows.
 */
object Spending {
    /** The categorySource of a refund matched to its payment. */
    const val REFUND_SOURCE = "refund"

    /** A matched refund that nets against spending: money in, marked as a refund, filed under an expense category. */
    fun nets(amountMinor: Long, categorySource: String?, categoryKind: String?): Boolean =
        amountMinor > 0 && categorySource == REFUND_SOURCE && categoryKind == "expense"
    fun nets(r: TxnRow): Boolean = nets(r.amountMinor, r.categorySource, r.categoryKind)

    /**
     * Money back filed under Refund with no payment matched to it. It is not income (nothing was earned), so it is never money in,
     * regular income or income at tax time; and since no payment was matched, it lowers no category's spending either.
     */
    fun isUnmatchedRefund(r: TxnRow): Boolean = r.amountMinor > 0 && r.categoryId == Seed.REFUND
    /** Any money back, matched to its payment or not. */
    fun isRefund(r: TxnRow): Boolean = nets(r) || isUnmatchedRefund(r)

    /** Signed amounts (spending positive, refunds negative) by month and category, to category totals each month no less than nothing. */
    fun <K> net(items: List<Triple<String?, K, Long>>): Map<K, Long> {
        val out = LinkedHashMap<K, Long>()
        for ((key, list) in items.groupBy { it.first to it.second }) out.merge(key.second, maxOf(0L, list.sumOf { it.third }), Long::plus)
        return out
    }

    /**
     * [Spend] rows (a refund's amount is negative), netted per category. A subcategory's rows count in their parent, under the parent's
     * name ([Categories.rollUp] is the same rule): a row that carries its category's id is keyed by its top-level category.
     */
    fun byCategory(rows: List<Spend>, book: CategoryBook = Categories.current): Map<String?, Long> =
        net(rows.map { Triple(it.month, it.categoryId?.let { id -> book.rootOf(id).takeIf { r -> r != id }?.let(book::name) } ?: it.category, it.amountMinor) })
    fun total(rows: List<Spend>, book: CategoryBook = Categories.current): Long = byCategory(rows, book).values.sum()

    /** A ledger row that is spending: money out that is not a transfer, an investment, cash moved, or income. */
    fun isSpend(r: TxnRow): Boolean = r.amountMinor < 0 && r.categoryKind != "transfer" && r.categoryKind != "income" && r.categorySource != "transfer" && r.categoryName != "Own transfer"

    /**
     * Ledger rows, netted per month and category; a category is its id, or its name where rows carry no id. A subcategory's rows are
     * netted inside their parent ([Categories.rollUp]), so a total never depends on how payments are split between a parent and its
     * subcategories; with no subcategories the key is the row's own category, as it always was.
     */
    fun ofRows(rows: List<TxnRow>, book: CategoryBook = Categories.current): Long =
        net(rows.filter { isSpend(it) || nets(it) }.map { Triple(it.cashflowMonth, (it.categoryId?.let(book::rootOf)) to (if (it.categoryId == null) it.categoryName else null), -it.amountMinor) }).values.sum()
}

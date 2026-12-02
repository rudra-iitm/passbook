package app.passbook.ui

import app.passbook.data.TxnRow
import kotlin.math.abs

/** Which way the money went. */
enum class Direction(val label: String) { Any("All"), In("Money in"), Out("Money out") }

/** How far back to look. */
enum class Span(val label: String, private val back: Long, private val count: Long) {
    All("All time", 0, 0), ThisMonth("This month", 0, 1), LastMonth("Last month", 1, 1), ThreeMonths("3 months", 2, 3);

    /** The yyyy-MM keys covered, counting back from [now]; null means any month. Three months is this month and the two before it. */
    fun monthKeys(now: java.time.YearMonth): Set<String>? = if (count == 0L) null else (0 until count).map { Dates.monthKey(now.minusMonths(back - it)) }.toSet()
}

private val whitespace = Regex("\\s+")

/** Stands for "no category" in the category choices. */
const val UNCATEGORISED = "Uncategorised"

/**
 * Everything the Transactions screen can narrow by. Pure, so it can be tested without a screen.
 * Search words must all be found; they are looked for in the payee (as shown and as the bank wrote it),
 * the well-known name, the category, the account and its digits, and the amount in rupees.
 */
/** How large a payment is, either way. The edges are rupees; a band holds its lower edge and stops short of its upper one. */
enum class Band(val label: String, val fromMinor: Long, val toMinor: Long) {
    Any("Any amount", 0, Long.MAX_VALUE), Small("Under ₹200", 0, 20_000), Medium("₹200 to ₹1,000", 20_000, 100_000),
    Large("₹1,000 to ₹10,000", 100_000, 1_000_000), Huge("₹10,000 and over", 1_000_000, Long.MAX_VALUE);
    fun holds(amountMinor: Long): Boolean = kotlin.math.abs(amountMinor).let { it >= fromMinor && it < toMinor }
}

data class LedgerQuery(
    val text: String = "", val show: LedgerFilter = LedgerFilter.All, val direction: Direction = Direction.Any,
    val accounts: Set<String> = emptySet(),     // "Axis Bank ··8531"
    val categories: Set<String> = emptySet(),   // category names, or UNCATEGORISED
    val months: Set<String>? = null,            // yyyy-MM keys; null = any
    val band: Band = Band.Any,
    /** Tag names in lower case; a row must carry at least one. Empty: any row, tagged or not. */
    val tags: Set<String> = emptySet(),
) {
    /** How many filters are set, not counting the search text. Shown on the filter button. */
    val active: Int get() = (if (show != LedgerFilter.All) 1 else 0) + (if (direction != Direction.Any) 1 else 0) + (if (accounts.isNotEmpty()) 1 else 0) + (if (categories.isNotEmpty()) 1 else 0) + (if (band != Band.Any) 1 else 0) + (if (months != null) 1 else 0) + (if (tags.isNotEmpty()) 1 else 0)
    val narrowed: Boolean get() = active > 0 || text.isNotBlank()

    /** The search words, split once per query rather than once per row. */
    private val words: List<String> = text.trim().lowercase().split(whitespace).filter { it.isNotEmpty() }.map { it.replace(",", "").removePrefix("₹") }

    /** [yours]: the owner's own note and tags for this transaction, which the search also looks in. [rowTags]: its tags, for [tags]. */
    fun matches(r: TxnRow, yours: String = "", rowTags: List<String> = emptyList()): Boolean {
        if (tags.isNotEmpty() && rowTags.none { it.lowercase() in tags }) return false
        when (show) {
            LedgerFilter.All -> {}
            LedgerFilter.Attention -> if (!r.needsAttention) return false
            LedgerFilter.Transfers -> if (!(r.isOwnTransfer || r.categoryKind == "transfer")) return false
            LedgerFilter.NotCounted -> if (!r.excluded) return false
        }
        when (direction) { Direction.In -> if (r.amountMinor <= 0) return false; Direction.Out -> if (r.amountMinor >= 0) return false; Direction.Any -> {} }
        if (accounts.isNotEmpty() && r.accountLabel !in accounts) return false
        if (categories.isNotEmpty() && (r.categoryName ?: UNCATEGORISED) !in categories) return false
        if (months != null && r.cashflowMonth !in months) return false
        if (!band.holds(r.amountMinor)) return false
        if (words.isEmpty()) return true
        val hay = listOfNotNull(r.payee, r.payeeRaw, brandAlias(r.payee), r.categoryName, r.accountName, r.masked, (abs(r.amountMinor) / 100).toString(), yours).joinToString(" ").lowercase()
        return words.all { w -> hay.contains(w) }
    }
}

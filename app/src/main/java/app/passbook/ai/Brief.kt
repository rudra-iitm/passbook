package app.passbook.ai

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/**
 * One payment that counts as spending. [amountMinor] is positive paise; a refund matched to its payment is negative, filed under
 * that payment's category and cash-flow [month] (yyyy-MM). Sum through [app.passbook.data.Spending], never row by row.
 */
data class Spend(val postedAt: Long, val amountMinor: Long, val payee: String?, val category: String?, val month: String? = null,
    /** The category's id, so a subcategory's payment is counted inside its parent ([app.passbook.data.Spending.byCategory]). */
    val categoryId: Long? = null)

/**
 * The figures the Home summary may mention, worked out from the ledger and nothing else. The summary is only ever a way of
 * saying these; it never contains a number that is not one of them.
 */
data class BriefFacts(
    val month: String, val day: Int, val spentMinor: Long, val count: Int,
    /** Spending in the month before, up to the same day of the month. Null when the ledger does not reach back that far. */
    val beforeMonth: String?, val beforeMinor: Long?,
    val topCategory: String?, val topCategoryMinor: Long,
    val biggestPayee: String?, val biggestMinor: Long,
) {
    val differenceMinor: Long? get() = beforeMinor?.let { spentMinor - it }
    /** Within two percent either way is "about the same": a ₹40 gap on ₹30,000 is not news. */
    val trend: Trend? get() = beforeMinor?.let { b -> if (b == 0L && spentMinor == 0L) Trend.Same else if (abs(spentMinor - b) * 50 <= maxOf(spentMinor, b)) Trend.Same else if (spentMinor > b) Trend.More else Trend.Less }

    enum class Trend { More, Less, Same }

    companion object {
        /**
         * [rows] are this month's and last month's spending. [historyStart] is the first day the ledger covers: a comparison is made only
         * when the whole of last month's span is on record, so a ledger that begins mid-month is never read as a cheap month.
         */
        fun of(rows: List<Spend>, today: LocalDate, zone: ZoneId = app.passbook.data.MoneyTime.zone, historyStart: LocalDate?): BriefFacts {
            val thisMonth = YearMonth.from(today); val lastMonth = thisMonth.minusMonths(1)
            fun day(r: Spend) = Instant.ofEpochMilli(r.postedAt).atZone(zone).toLocalDate()
            // A row belongs to a month when it happened in it and is filed in it: a refund received this month for a payment last month
            // is last month's, and had not happened by this day of last month. Refunds are netted (app.passbook.data.Spending).
            fun inMonth(r: Spend, m: YearMonth) = YearMonth.from(day(r)) == m && (r.month == null || r.month == m.toString())
            val now = rows.filter { inMonth(it, thisMonth) && !day(it).isAfter(today) }
            val cutoff = minOf(today.dayOfMonth, lastMonth.lengthOfMonth())
            val covered = historyStart != null && !historyStart.isAfter(lastMonth.atDay(1))
            val before = if (covered) app.passbook.data.Spending.total(rows.filter { inMonth(it, lastMonth) && day(it).dayOfMonth <= cutoff }) else null
            val top = app.passbook.data.Spending.byCategory(now).filterKeys { it != null }.maxByOrNull { it.value }
            val paid = now.filter { it.amountMinor > 0 }
            val biggest = paid.maxByOrNull { it.amountMinor }
            return BriefFacts(
                thisMonth.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), today.dayOfMonth, app.passbook.data.Spending.total(now), paid.size,
                if (before != null) lastMonth.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) else null, before,
                top?.key, top?.value ?: 0L, biggest?.payee?.takeIf { it.isNotBlank() }, biggest?.amountMinor ?: 0L,
            )
        }
    }
}

/**
 * The summary at the top of Home. [plain] always works and is exact. [prompt] and [accept] let Gemini Nano say the same facts in
 * friendlier words, and refuse its answer unless every figure in it is one of the facts and it says nothing the facts do not.
 */
object Brief {
    private fun rupees(minor: Long): String {
        val s = app.passbook.ui.Money.rupees(minor).toString()
        if (s.length <= 3) return "₹$s"
        var rest = s.dropLast(3); val parts = ArrayDeque<String>()
        while (rest.length > 2) { parts.addFirst(rest.takeLast(2)); rest = rest.dropLast(2) }
        if (rest.isNotEmpty()) parts.addFirst(rest)
        return "₹" + parts.joinToString(",") + "," + s.takeLast(3)
    }

    /** The summary with no model involved. */
    fun plain(f: BriefFacts): String {
        if (f.count == 0) return "Nothing spent in ${f.month} yet."
        val first = buildString {
            append(rupees(f.spentMinor)).append(" spent in ").append(f.month).append(" so far")
            val diff = f.differenceMinor
            when (f.trend) {
                BriefFacts.Trend.More -> append(", ${rupees(diff!!)} more than by this day in ${f.beforeMonth}")
                BriefFacts.Trend.Less -> append(", ${rupees(diff!!)} less than by this day in ${f.beforeMonth}")
                BriefFacts.Trend.Same -> append(", about the same as by this day in ${f.beforeMonth}")
                null -> {}
            }
            append(".")
        }
        val parts = ArrayList<String>()
        if (f.topCategory != null && f.topCategoryMinor > 0) parts += "${f.topCategory} is the largest category at ${rupees(f.topCategoryMinor)}"
        if (f.biggestMinor > 0 && f.count > 1) parts += "the biggest single payment was ${rupees(f.biggestMinor)}" + (f.biggestPayee?.let { " to $it" } ?: "")
        val second = parts.joinToString("; ").replaceFirstChar { it.uppercase() }
        return if (second.isEmpty()) first else "$first $second."
    }

    const val SYSTEM = "You write a short summary of one person's spending for a finance app. Use only the facts given. " +
        "Copy every amount exactly as written, with its ₹ sign and commas. Never add advice, opinions, greetings, percentages or any number that is not in the facts. " +
        "Write two plain sentences addressed to \"you\", at most 45 words in total."

    fun prompt(f: BriefFacts): String = buildString {
        append("## Facts\n")
        append("- Month: ${f.month}, day ${f.day}\n")
        append("- Spent so far this month: ${rupees(f.spentMinor)} in ${f.count} payments\n")
        when (f.trend) {
            BriefFacts.Trend.More -> append("- That is ${rupees(f.differenceMinor!!)} more than by the same day in ${f.beforeMonth}\n")
            BriefFacts.Trend.Less -> append("- That is ${rupees(f.differenceMinor!!)} less than by the same day in ${f.beforeMonth}\n")
            BriefFacts.Trend.Same -> append("- That is about the same as by the same day in ${f.beforeMonth}\n")
            null -> {}
        }
        // One of the owner's own category names is their words, and never reaches a model: the line is left out of the prompt (the exact
        // summary on screen still says it).
        if (f.topCategory != null && f.topCategoryMinor > 0 && app.passbook.data.Seed.categories.any { it.name == f.topCategory }) append("- Largest category: ${f.topCategory}, ${rupees(f.topCategoryMinor)}\n")
        if (f.biggestMinor > 0 && f.count > 1) append("- Biggest single payment: ${rupees(f.biggestMinor)}" + (f.biggestPayee?.let { " to $it" } ?: "") + "\n")
        append("\n## Summary\n")
    }

    /** A model is worth asking only when there is something to phrase; "nothing spent yet" needs no rewording. */
    fun worthAsking(f: BriefFacts): Boolean = f.count >= 3

    private val number = Regex("[0-9][0-9,]*(?:\\.[0-9]+)?")
    private val advice = Regex("\\b(should|recommend|consider|try to|advice|advise|budget|save more|cut back|great job|well done|congrat)", RegexOption.IGNORE_CASE)
    private val otherSpan = Regex("\\b(year|years|yearly|annual|annually|yesterday|tomorrow|week|weeks|weekly|quarter|quarterly|decade|daily|ever|always|record)\\b", RegexOption.IGNORE_CASE)
    private val saysMore = Regex("\\b(more than|higher|increase|up from|above|rose|risen|over what)", RegexOption.IGNORE_CASE)
    private val saysLess = Regex("\\b(less than|lower|decrease|down from|below|fell|fallen|fewer|under what)", RegexOption.IGNORE_CASE)

    /**
     * The model's answer, cleaned up, or null when it must not be shown. Refused when: it is the wrong length; it leaves out the amount
     * spent; it compares with anything but the month before, or names another span of time; any number in it is not one of the facts; it mentions a percentage; it gives advice; or it says "more" where the facts say
     * "less" (or the reverse). A refusal costs nothing: the exact summary is already on screen.
     */
    fun accept(answer: String, f: BriefFacts): String? {
        val text = answer.trim().removeSurrounding("\"").replace(Regex("[*_#`]"), "").replace(Regex("\\s+"), " ").trim()
        if (text.length !in 30..300 || text.count { it == '.' || it == '!' || it == '?' } > 4) return null
        if ('%' in text || Regex("\\bper ?cent", RegexOption.IGNORE_CASE).containsMatchIn(text) || advice.containsMatchIn(text)) return null
        if (!text.contains(rupees(f.spentMinor))) return null
        // An amount (a number after ₹) must be one of the ledger's amounts; a bare number may only be the day or the payment count.
        val amounts = listOfNotNull(f.spentMinor, f.topCategoryMinor.takeIf { it > 0 }, f.biggestMinor.takeIf { it > 0 }, f.differenceMinor?.let { abs(it) }?.takeIf { it > 0 }).map { app.passbook.ui.Money.rupees(it).toString() }.toSet()
        val counts = setOf(f.day.toString(), f.count.toString())
        for (m in number.findAll(text)) {
            if (m.value.contains('.')) return null
            val digits = m.value.replace(",", "")
            val isAmount = text.substring(0, m.range.first).trimEnd().endsWith("₹")
            if (digits !in (if (isAmount) amounts else counts)) return null
        }
        // A month named in the answer must be one the facts are about, and the names the facts give must not be swapped for others.
        val months = java.time.Month.entries.map { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH) }
        if (months.any { it != f.month && it != f.beforeMonth && Regex("\\b$it\\b", RegexOption.IGNORE_CASE).containsMatchIn(text) }) return null
        if (text.contains(rupees(f.biggestMinor)) && f.biggestMinor != f.spentMinor && f.biggestMinor != f.topCategoryMinor && f.biggestPayee != null && " to " in text && !text.contains(f.biggestPayee, ignoreCase = true)) return null
        // The only comparison the facts make is with the same days of the month before. A model once wrote "than on November
        // 30th last year": every number was right and the sentence was false. So no other span of time may be named, and a
        // sentence that compares must say what with.
        if (otherSpan.containsMatchIn(text)) return null
        if ((saysMore.containsMatchIn(text) || saysLess.containsMatchIn(text) || Regex("\\b(same as|compared|than)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) &&
            !(f.beforeMonth != null && text.contains(f.beforeMonth, ignoreCase = true)) && !Regex("\\blast month\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        // The comparison is with everything spent up to this day of that month. "On this day in October" would be one day's spending.
        if (Regex("\\bon (this|the same|that) (day|date)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        // "the 30th" names a date; the facts speak of a day only as "by this day".
        if (Regex("\\b[0-9]{1,2}(st|nd|rd|th)\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
        when (f.trend) {
            BriefFacts.Trend.More -> if (saysLess.containsMatchIn(text)) return null
            BriefFacts.Trend.Less -> if (saysMore.containsMatchIn(text)) return null
            BriefFacts.Trend.Same, null -> if (saysMore.containsMatchIn(text) || saysLess.containsMatchIn(text)) return null
        }
        return if (text.last() in ".!?") text else "$text."
    }
}

package app.passbook.ui

import app.passbook.data.MoneyTime
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Money {
    /** 110000 -> "1,10,000" (Indian digit grouping). */
    fun groupIndian(n: Long): String {
        val s = n.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        var rest = s.dropLast(3)
        val parts = ArrayDeque<String>()
        while (rest.length > 2) { parts.addFirst(rest.takeLast(2)); rest = rest.dropLast(2) }
        if (rest.isNotEmpty()) parts.addFirst(rest)
        return parts.joinToString(",") + "," + last3
    }

    /** Whole rupees in [minor], ignoring its sign, rounded half up: ₹1,234.99 is ₹1,235, never cut to ₹1,234. A minus sign goes in front. */
    fun rupees(minor: Long): Long = (abs(minor) + 50) / 100

    fun plain(minor: Long, paise: Boolean = false): String {
        val sign = if (minor < 0) "−" else ""
        return sign + "₹" + if (paise) groupIndian(abs(minor) / 100) + ".%02d".format(abs(minor) % 100) else groupIndian(rupees(minor))
    }

    /** "59K", "1.4L", "2.3Cr": for chart axes, where the full figure would not fit. */
    fun short(minor: Long): String {
        val r = abs(minor) / 100.0
        val text = when {
            r >= 1e7 -> "%.1fCr".format(r / 1e7)
            r >= 1e5 -> "%.1fL".format(r / 1e5)
            r >= 1e3 -> "%.0fK".format(r / 1e3)
            else -> "%.0f".format(r)
        }.replace(".0", "")
        return (if (minor < 0) "−" else "") + text
    }

    /**
     * What someone typed as an amount, in paise: "1,250", "₹480.5", "99.99". Null when it is not a positive amount with at most
     * two decimals, or is too large to be a real entry (ten crore rupees and up).
     */
    fun parse(text: String): Long? {
        val s = text.trim().removePrefix("₹").replace(",", "").trim()
        if (!Regex("[0-9]{1,9}(\\.[0-9]{0,2})?").matches(s)) return null
        val minor = java.math.BigDecimal(s.removeSuffix(".")).movePointRight(2).toLong()
        return minor.takeIf { it > 0 }
    }

    /** For screen readers. Says the paise when the figure on screen shows them and they are not zero. */
    fun spoken(minor: Long, paise: Boolean = false): String {
        val p = abs(minor) % 100
        val whole = if (paise) abs(minor) / 100 else rupees(minor)
        // One of them is a rupee, and one paisa a paisa: "1 rupees" is heard as a slip every time it is said.
        return (if (minor < 0) "minus " else "") + groupIndian(whole) + (if (whole == 1L) " rupee" else " rupees") + (if (paise && p != 0L) " and $p " + (if (p == 1L) "paisa" else "paise") else "")
    }
}

/**
 * How what is drawn is said aloud. Left to itself a screen reader meets "₹4,29,809" as a symbol and a run of digits, "··4821" as two
 * dots, and "−" and "▲" as nothing at all; these give it words instead. The one place the spoken form is decided, so a figure is
 * said the same way on every page. Pure.
 */
object Spoken {
    /** Said in place of a figure the screen is hiding: a figure is never spoken while it cannot be seen. */
    const val HIDDEN = "Hidden"

    /** Said for the dash drawn where a figure would be and none is known. */
    const val NOT_KNOWN = "Not known"

    /**
     * An amount: "4,29,809 rupees"; a negative is "minus 250 rupees"; with [sign], money coming in is "plus", as a figure drawn
     * with its sign shows it. Paise are said when the figure shows them ([Money.spoken]). A figure [hidden] on screen is [HIDDEN].
     */
    fun amount(minor: Long, paise: Boolean = false, sign: Boolean = false, hidden: Boolean = false): String =
        if (hidden) HIDDEN else (if (sign && minor > 0) "plus " else "") + Money.spoken(minor, paise)

    // A sign counts only at the start of a word ("Oct-₹500" has none) and only when it touches the ₹, as the app writes its own
    // negatives ("−₹250"): in "Rent - ₹18,000" the hyphen sets the name apart from its amount, and it was being said as money
    // taken away. The digits keep their commas but not one that follows them.
    private val money = Regex("(?:(?<![\\w.])([+−-]))?₹\\s?([0-9]+(?:,[0-9]+)*)(?:\\.([0-9]+))?(?:(Cr|L|K)(?![A-Za-z]))?")
    // Dots are a masked number only with digits after them (a letter or three may come first, "··X821"): "•• Savings" is a word.
    private val masked = Regex("[·•]{2,}\\s?([A-Za-z]{0,3}[0-9][A-Za-z0-9]*)")
    private val up = Regex("▲\\s*\\+?\\s*")
    private val down = Regex("▼\\s*[−-]?\\s*")
    // Between two numbers with nothing else there the sign is a range ("3−5 days"), not something taken away.
    private val range = Regex("(?<=[0-9])−(?=[0-9])")
    private val minus = Regex("−\\s?(?=[0-9])")
    // A run of dots and the spaces among them is one pause, so dots left with no digits after them ("Kaveri ···· · Groceries") add no second comma.
    private val dot = Regex("\\s*(?:[·•]+\\s*)+")

    /**
     * A line as drawn, as it should be said: "−₹250 · Kaveri ··4821" is "minus 250 rupees, Kaveri ending 4821". A figure becomes an
     * amount (paise only when there are some; "₹1.4L" is "1.4 lakh rupees"), a masked number becomes "ending" and its last four
     * digits, an up or down arrow becomes the word, and the dot between two facts becomes a comma. A dash standing alone where a
     * figure would be is [NOT_KNOWN]. A line with none of these comes back unchanged, so a caller can tell that nothing needs
     * saying differently.
     */
    fun text(shown: String): String {
        if (shown.trim() == "—") return NOT_KNOWN
        if (shown.none { it == '₹' || it == '·' || it == '•' || it == '−' || it == '▲' || it == '▼' }) return shown
        var s = up.replace(shown, "up ")
        s = down.replace(s, "down ")
        s = money.replace(s) { m ->
            val (sign, whole, part, scale) = m.destructured
            val words = when (scale) { "Cr" -> " crore"; "L" -> " lakh"; "K" -> " thousand"; else -> "" }
            // One is a rupee, as [Money.spoken] has it. "1 lakh" and "1.5" are rupees.
            val rupees = if (whole == "1" && words.isEmpty()) " rupee" else " rupees"
            (when (sign) { "" -> ""; "+" -> "plus "; else -> "minus " }) + when {
                // Two decimals are paise, said only when there are some; any other fraction (a fund's price, "1.4L") is read as written.
                part.length == 2 && words.isEmpty() -> whole + rupees + (part.toInt().takeIf { it != 0 }?.let { " and $it " + if (it == 1) "paisa" else "paise" } ?: "")
                part.isNotEmpty() -> "$whole.$part$words rupees"
                else -> "$whole$words$rupees"
            }
        }
        s = masked.replace(s) { "ending " + it.groupValues[1].takeLast(4) }
        s = range.replace(s, " to ")
        s = minus.replace(s, "minus ")
        s = dot.replace(s, ", ")
        return s.trim().trim(',').trim()
    }

    private val dayOnly = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val dayAndYear = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    /**
     * A line chart in one sentence, from the points it is drawn from: [what] it shows, where it starts and ends, and its lowest and
     * highest when those fall in between. "Balance from 12 Sep to 10 Dec: 1,10,000 rupees at the start, 1,24,000 rupees at the end;
     * lowest 98,000 rupees on 3 Oct, highest 1,31,000 rupees on 20 Nov." A day outside [today]'s year is said with its year.
     */
    fun trend(what: String, points: List<TrendPoint>, today: LocalDate = MoneyTime.today()): String = trend(what, points, today) { amount(it) }

    /**
     * The same sentence for a chart whose values are not paise: [said] puts one value into words. A fund's price is kept to four
     * decimals, and said as an amount it would come out a hundred times too large.
     */
    fun trend(what: String, points: List<TrendPoint>, today: LocalDate = MoneyTime.today(), said: (Long) -> String): String {
        fun day(p: TrendPoint): String = Instant.ofEpochMilli(p.at).atZone(MoneyTime.zone).toLocalDate().let { it.format(if (it.year == today.year) dayOnly else dayAndYear) }
        val first = points.firstOrNull() ?: return "$what: nothing to show yet."
        val last = points.last()
        if (points.size == 1) return "$what on ${day(first)}: ${said(first.value)}."
        val low = points.minBy { it.value }; val high = points.maxBy { it.value }
        val between = listOfNotNull(
            if (low.value < minOf(first.value, last.value)) "lowest ${said(low.value)} on ${day(low)}" else null,
            if (high.value > maxOf(first.value, last.value)) "highest ${said(high.value)} on ${day(high)}" else null,
        )
        return "$what from ${day(first)} to ${day(last)}: ${said(first.value)} at the start, ${said(last.value)} at the end" + (if (between.isEmpty()) "" else "; " + between.joinToString(", ")) + "."
    }
}

/**
 * Totals that are shown beside their parts. Each part is shown rounded to the rupee, so a total rounded on its own can be ₹1 off
 * the parts shown next to it (₹17,077.50 + ₹9,564.50 reads 17,078 + 9,565 = 26,643 beside a total of 26,642). Such a total is the
 * sum of its parts as shown; a total shown alone is the rounded exact sum, as [Amount] already does. Only what is drawn changes:
 * the stored and worked-out paise are untouched, and pages that show paise show them exactly.
 */
object Rounded {
    /** [minor] as a figure without paise shows it (half up, away from zero), still in paise. */
    fun of(minor: Long): Long = (if (minor < 0) -1 else 1) * Money.rupees(minor) * 100
    /** The total of signed parts, each as shown. */
    fun total(parts: Iterable<Long>): Long = parts.sumOf { of(it) }
    fun total(vararg parts: Long): Long = parts.sumOf { of(it) }
}

/** A share as a whole percent, half up: 15.76 percent is 16, never cut down to 15. Nothing of nothing is 0. */
internal fun percentHalfUp(part: Long, whole: Long): Int = if (whole <= 0L) 0 else Math.round(part * 100.0 / whole).toInt()

/** The same share to one decimal place, half up, for where a share is written that finely: 41.66 percent is "41.7", never cut down to "41.6". */
internal fun percentTenthHalfUp(part: Long, whole: Long): String = if (whole <= 0L) "0.0" else
    java.math.BigDecimal(part).multiply(java.math.BigDecimal(100)).divide(java.math.BigDecimal(whole), 1, java.math.RoundingMode.HALF_UP).toPlainString()

/**
 * How much of [whole] is done, as a whole percent, half up ([percentHalfUp]), except that it reads 100 only once nothing is left:
 * 995 of 1,000 is 99, since "100% categorised" with five rows still waiting would not be true.
 */
internal fun percentDone(done: Int, whole: Int): Int = percentHalfUp(done.toLong(), whole.toLong()).let { if (done < whole) minOf(it, 99) else it }

object Dates {
    private val zone: ZoneId get() = MoneyTime.zone
    private val en = Locale.ENGLISH
    private val dateTime = DateTimeFormatter.ofPattern("d MMM, h:mm a", en)
    private val longDate = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", en)
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM", en)
    private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", en)
    private val monthOnly = DateTimeFormatter.ofPattern("MMMM", en)
    private val key = DateTimeFormatter.ofPattern("yyyy-MM")

    private fun at(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone)
    fun shortDateTime(ms: Long): String = at(ms).format(dateTime).replace("AM", "am").replace("PM", "pm")
    fun longDate(ms: Long): String = at(ms).format(longDate)
    /** "9:10 am" */
    fun time(ms: Long): String = at(ms).format(DateTimeFormatter.ofPattern("h:mm a", en)).replace("AM", "am").replace("PM", "pm")
    fun dayMonth(ms: Long): String = at(ms).format(dayMonth)
    fun daysOld(ms: Long): Long = java.time.temporal.ChronoUnit.DAYS.between(at(ms).toLocalDate(), LocalDate.now(zone))

    fun monthKey(ym: YearMonth): String = ym.format(key)
    fun monthName(ym: YearMonth): String = ym.format(monthOnly)
    fun monthYear(key: String): String = YearMonth.parse(key).format(monthYear)
    fun monthName(key: String): String = YearMonth.parse(key).format(monthOnly)
    /** The open month of the ledger, which counts in Indian months ([app.passbook.data.MoneyTime]). */
    fun currentMonth(): YearMonth = MoneyTime.thisMonth()
    /** "1–14 Nov" for the open month, "1–31 Oct" for a closed one. */
    fun span(ym: YearMonth): String {
        val today = MoneyTime.today()
        val last = if (YearMonth.from(today) == ym) today.dayOfMonth else ym.lengthOfMonth()
        return "1–$last ${ym.atDay(1).format(DateTimeFormatter.ofPattern("MMM", en))}"
    }
}

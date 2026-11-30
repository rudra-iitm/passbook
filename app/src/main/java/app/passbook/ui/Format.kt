package app.passbook.ui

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
        return (if (minor < 0) "minus " else "") + groupIndian(if (paise) abs(minor) / 100 else rupees(minor)) + " rupees" + (if (paise && p != 0L) " and $p paise" else "")
    }
}

object Dates {
    private val zone: ZoneId get() = ZoneId.systemDefault()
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
    fun dayMonth(ms: Long): String = at(ms).format(dayMonth)
    fun daysOld(ms: Long): Long = java.time.temporal.ChronoUnit.DAYS.between(at(ms).toLocalDate(), LocalDate.now(zone))

    fun monthKey(ym: YearMonth): String = ym.format(key)
    fun monthName(ym: YearMonth): String = ym.format(monthOnly)
    fun monthYear(key: String): String = YearMonth.parse(key).format(monthYear)
    fun monthName(key: String): String = YearMonth.parse(key).format(monthOnly)
    /** The open month of the ledger, which counts in Indian months ([app.passbook.data.MoneyTime]). */
    fun currentMonth(): YearMonth = app.passbook.data.MoneyTime.thisMonth()
    /** "1–14 Nov" for the open month, "1–31 Oct" for a closed one. */
    fun span(ym: YearMonth): String {
        val today = app.passbook.data.MoneyTime.today()
        val last = if (YearMonth.from(today) == ym) today.dayOfMonth else ym.lengthOfMonth()
        return "1–$last ${ym.atDay(1).format(DateTimeFormatter.ofPattern("MMM", en))}"
    }
}

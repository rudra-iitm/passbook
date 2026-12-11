package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.Month
import java.time.MonthDay

/**
 * The check every full-context answer passes before it is shown: each sum of money, each count and each date the model wrote must be a
 * value that the app itself worked out in this conversation (a tool's result or the context pack). Formatting is free ("1,05,000",
 * "105000", "₹1.05 lakh", "1.05L", "105k" are one figure); rounding is allowed to the precision the figure is written in, and to the
 * rupee. Words like "about" allow 5%. Pure, so the rules are tested.
 *
 * Only the values the app put under its own keys count, each as what its key says it is: sums of money under [MONEY], counts under
 * [COUNTS], days under [DATES]. Nothing is read out of words (a sentence, a payee's name, a title, an account's last four digits, an id
 * or a time), since those can hold any digits at all, some of them written by someone else or echoed back from the model's own call.
 */
object Grounding {
    enum class Kind { Money, Count, Percent, Date }

    /** One figure the text states: what it said, what kind it is, its value (rupees, a count, a percent) and how far off it may be. */
    data class Claim(val said: String, val kind: Kind, val value: BigDecimal, val slack: BigDecimal, val date: LocalDate? = null, val monthDay: MonthDay? = null)

    /** What the app worked out: the sums of money, counts, percentages and days in the results, and the date ranges they covered. */
    class Facts {
        val money = HashSet<BigDecimal>()
        val counts = HashSet<BigDecimal>()
        val percents = HashSet<BigDecimal>()
        val dates = HashSet<LocalDate>()
        val ranges = LinkedHashSet<ClosedRange<LocalDate>>()
        /** The names the app gave (payees, accounts, categories, tags, titles), so digits inside one the model writes are not taken as a figure. */
        val names = HashSet<String>()
        /** Accounts' last four digits, for the same reason: "the account ending 4821" is not ₹4,821. */
        val accountDigits = HashSet<String>()
        fun addAll(other: Facts) { money += other.money; counts += other.counts; percents += other.percents; dates += other.dates; ranges += other.ranges; names += other.names; accountDigits += other.accountDigits }
    }

    /**
     * The keys under which the tool results ([AgentTools]) and the context pack ([ContextPack]) put a sum of money, in rupees. A key not
     * here is never read as money: "id", "last4", "when" and every name are not.
     */
    val MONEY = setOf("rupees", "spent", "balance", "value", "expected", "spending", "money_in", "invested", "total", "now", "before", "change", "bank", "cards_owed", "held_on_cards")
    /** Objects whose every value is a sum of money, under a name the owner knows ("spending_by_category": {"Rent": 25000}). */
    val MONEY_BY_NAME = setOf("spending_by_category")
    /** The keys under which they put a count of payments or transactions. */
    val COUNTS = setOf("count", "payments", "transactions")
    /** The keys under which they put a percentage. No result gives one yet, so a percentage the model works out itself is never grounded. */
    val PERCENTS = setOf("percent")
    /** The keys under which they put a day, as YYYY-MM-DD (a row's "when" has its time after it). */
    val DATES = setOf("today", "first_day", "last_day", "as_of", "due", "from", "to", "when")
    /** The keys under which they put a name: a payee, an account, a category, a tag, a title, a line of a breakdown, what was left out. */
    val NAMES = setOf("payee", "name", "label", "category", "account", "title", "tags", "also_written_as", "same_person", "what")

    private val months = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
    private val iso = Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")
    private val dayMonth = Regex("(?i)\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+($months)\\.?(?:,?\\s+(\\d{4}))?\\b")
    private val monthDay = Regex("(?i)\\b($months)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s+(\\d{4}))?")
    private val slashDate = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{2,4})\\b")
    private val clock = Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\s*(?:am|pm|AM|PM)?\\b")
    private val monthYear = Regex("(?i)\\b($months)\\.?\\s+(\\d{4})\\b|\\b(\\d{4})-(\\d{2})\\b|\\bFY\\s*\\d{2,4}(?:\\s*[-–/]\\s*\\d{2,4})?")
    private val year = Regex("(?<![\\d,.₹])(19\\d{2}|20\\d{2})(?![\\d,]|\\.\\d)")
    private val hedge = Regex("(?i)(about|around|roughly|nearly|almost|approximately|approx\\.?|~|close to|just over|just under|over|under|more than|less than)\\s*$")

    private const val CURRENCY = "(?:₹|rs\\.?|inr|rupees?)"
    private const val UNIT = "(?:lakhs?|lacs?|crores?|cr|l|k|thousand)"
    private val COUNT_NOUNS = "payments?|transactions?|txns?|times|purchases?|refunds?|transfers?|orders?|bills?|accounts?|entries|rides?|visits?|holdings?|funds?|spellings?|payees?|shops?|merchants?|statements?"
    // Commas only between digits, so a figure followed by a comma ("₹1,20,000, mostly rent") is still read, and checked.
    private val amount = Regex("(?i)(" + CURRENCY + "\\s*)?(-|−)?(\\d+(?:,\\d+)*(?:\\.\\d+)?)\\s*(" + UNIT + ")?(?![a-z])(\\s*(?:rupees?|/-))?")
    private val countAfter = Regex("(?i)^\\s+(?:[a-z\\-]+\\s+){0,2}(" + COUNT_NOUNS + ")\\b")
    private val percentAfter = Regex("(?i)^\\s*(%|percent|per cent)")

    private fun monthOf(s: String): Month = Month.entries.first { it.name.startsWith(s.lowercase().take(3).uppercase()) }

    /** Every figure [text] states, in the order it states them. Times of day, years and month names are not figures. */
    fun claims(text: String): List<Claim> {
        val out = mutableListOf<Claim>()
        var t = text
        fun blank(r: IntRange) { t = t.substring(0, r.first) + " ".repeat(r.last - r.first + 1) + t.substring(r.last + 1) }
        // Dates first, so their digits are never read as money or counts.
        for (m in iso.findAll(t).toList()) { runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()?.let { out += Claim(m.value, Kind.Date, BigDecimal.ZERO, BigDecimal.ZERO, date = it) }; blank(m.range) }
        for (m in dayMonth.findAll(t).toList()) { dateClaim(m.value, m.groupValues[1].toInt(), monthOf(m.groupValues[2]), m.groupValues[3])?.let { out += it }; blank(m.range) }
        for (m in monthDay.findAll(t).toList()) { dateClaim(m.value, m.groupValues[2].toInt(), monthOf(m.groupValues[1]), m.groupValues[3])?.let { out += it }; blank(m.range) }
        for (m in slashDate.findAll(t).toList()) {
            val y = m.groupValues[3].toInt().let { if (it < 100) 2000 + it else it }
            runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()?.let { out += Claim(m.value, Kind.Date, BigDecimal.ZERO, BigDecimal.ZERO, date = it) }
            blank(m.range)
        }
        for (m in clock.findAll(t).toList()) blank(m.range)
        for (m in monthYear.findAll(t).toList()) blank(m.range)
        // A year alone ("in 2025") is not a figure; "₹2025" or "2000 rupees" is.
        for (m in year.findAll(t).toList()) {
            val before = t.substring(0, m.range.first).takeLast(6).lowercase()
            val after = t.substring(m.range.last + 1).take(10).lowercase()
            if (Regex("(₹|rs\\.?|inr)\\s*$").containsMatchIn(before) || Regex("^\\s*(rupees?|/-|k\\b|lakh|crore|cr\\b|l\\b)").containsMatchIn(after)) continue
            blank(m.range)
        }
        for (m in amount.findAll(t)) {
            val currency = m.groups[1] != null
            val raw = m.groupValues[3]
            val unit = m.groupValues[4].lowercase()
            val suffix = m.groupValues[5].isNotBlank()
            // "1.05L" is a figure; "l" alone after a plain small number with no currency is not read as lakh unless written against it.
            val unitTight = unit.isNotEmpty() && (unit.length > 1 || text.getOrNull(m.groups[4]!!.range.first - 1)?.isDigit() == true)
            val digits = raw.replace(",", "")
            val n = digits.toBigDecimalOrNull() ?: continue
            val after = t.substring(m.range.last + 1)
            val before = t.substring(0, m.range.first)
            val hedged = hedge.containsMatchIn(before.takeLast(16))
            if (percentAfter.containsMatchIn(after)) { out += Claim(m.value.trim() + "%", Kind.Percent, n, if (hedged) BigDecimal(2) else precision(digits).max(BigDecimal("0.5"))); continue }
            val money = currency || suffix || (unitTight && unit.isNotEmpty()) || raw.contains(',') || (n >= BigDecimal(1000) && !countAfter.containsMatchIn(after))
            if (money) {
                val mult = when { unit.startsWith("la") || unit == "l" -> BigDecimal(100_000); unit.startsWith("cr") -> BigDecimal(10_000_000); unit == "k" || unit == "thousand" -> BigDecimal(1000); else -> BigDecimal.ONE }
                val use = if (unitTight || mult == BigDecimal.ONE) mult else BigDecimal.ONE
                val value = n.multiply(use)
                // Written as "1.05 lakh", it is right to the nearest 0.005 lakh; written in full, to the rupee.
                var slack = if (use == BigDecimal.ONE) BigDecimal.ONE else precision(digits).multiply(use).divide(BigDecimal(2)).max(BigDecimal.ONE)
                if (hedged) slack = slack.max(value.multiply(BigDecimal("0.05")))
                out += Claim(m.value.trim(), Kind.Money, value, slack)
                continue
            }
            // "your top 5 shops", "the last 3 payments": how many were asked for, not a figure from the records.
            if (Regex("(?i)\\b(top|first|last|latest|next)\\s*$").containsMatchIn(before)) continue
            if (countAfter.containsMatchIn(after) && n.scale() <= 0) out += Claim(m.value.trim() + countAfter.find(after)!!.value.trimEnd(), Kind.Count, n, BigDecimal.ZERO)
        }
        return out
    }

    /** The step of the last digit written: "1.05" → 0.01, "120" → 1. */
    private fun precision(digits: String): BigDecimal = digits.substringAfter('.', "").let { if (it.isEmpty() || !digits.contains('.')) BigDecimal.ONE else BigDecimal.ONE.movePointLeft(it.length) }

    private fun dateClaim(said: String, day: Int, month: Month, year: String): Claim? {
        if (day !in 1..31) return null
        val md = runCatching { MonthDay.of(month, day) }.getOrNull() ?: return null
        val y = year.toIntOrNull()
        return Claim(said, Kind.Date, BigDecimal.ZERO, BigDecimal.ZERO, date = y?.let { runCatching { md.atYear(it) }.getOrNull() }, monthDay = if (y == null) md else null)
    }

    /**
     * Collects the sums of money, counts and days in [json] (a tool's result or the context pack), each from the keys that say what it is
     * ([MONEY], [MONEY_BY_NAME], [COUNTS], [DATES]), and the range of each object with both a "from" and a "to". Words are never read.
     */
    fun facts(json: Any?, into: Facts = Facts()): Facts {
        fun number(v: Any?): BigDecimal? = (v as? Number)?.let { BigDecimal(it.toString()).abs().stripTrailingZeros() }
        when (json) {
            is JSONObject -> {
                val from = json.optString("from").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val to = json.optString("to").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (from != null && to != null && !to.isBefore(from)) into.ranges += from..to
                for (k in json.keys()) {
                    val v = json.opt(k)
                    when (k) {
                        in MONEY -> number(v)?.let { into.money += it }
                        in COUNTS -> number(v)?.let { into.counts += it }
                        in PERCENTS -> number(v)?.let { into.percents += it }
                        in DATES -> (v as? String)?.let { d -> runCatching { LocalDate.parse(d.take(10)) }.getOrNull() }?.let { into.dates += it }
                        in MONEY_BY_NAME -> (v as? JSONObject)?.let { o -> for (name in o.keys()) { into.names += name; number(o.opt(name))?.let { into.money += it } } }
                        in NAMES -> names(v, into)
                        "last4" -> (v as? String)?.takeIf { d -> d.isNotEmpty() && d.all(Char::isDigit) }?.let { into.accountDigits += it }
                    }
                    if (v is JSONObject || v is JSONArray) facts(v, into)
                }
            }
            is JSONArray -> for (i in 0 until json.length()) json.opt(i).let { if (it is JSONObject || it is JSONArray) facts(it, into) }
        }
        return into
    }

    private fun names(v: Any?, into: Facts) {
        when (v) {
            is String -> if (v.isNotBlank()) into.names += v.trim()
            is JSONArray -> for (i in 0 until v.length()) names(v.opt(i), into)
        }
    }

    private val moneyWords = Regex("(?i)₹|\\b(rs|inr|rupees?|lakhs?|lacs?|crores?|cr)\\b")
    private val moneyBefore = Regex("(?i)(₹|\\brs\\.?|\\binr)\\s*$")
    private val moneyAfter = Regex("(?i)^\\s*(?:(?:" + UNIT + "|rupees?)\\b|/-)")
    /** What comes before an account's last four digits when they are written as such: "ending 4821", "••4821", "a/c 4821". */
    private val accountBefore = Regex("(?i)(••|•|xx+|\\*+|\\bending(?:\\s+(?:in|with))?|\\bends\\s+(?:in|with)|\\ba/c|\\baccount|\\bcard)\\s*(?:no\\.?\\s*)?$")

    /**
     * [text] with each name the app gave ([Facts.names]) that holds digits blanked where the text writes it as it is ("Shop 4512",
     * "Kaveri ••4821"), so those digits are read as part of the name and not as a figure. A name written like money (with a rupee sign
     * or "lakh" in it), or one written where money would be (after "₹" or before "lakh"), is left for the check, as is any figure the
     * text writes outside a name. An account's last four digits are blanked only where written as such ("ending 4821", "••4821").
     */
    private fun withoutNames(text: String, facts: Facts): String {
        var t = text
        fun blank(r: IntRange) { t = t.substring(0, r.first) + " ".repeat(r.last - r.first + 1) + t.substring(r.last + 1) }
        for (n in facts.names.filter { n -> n.any(Char::isDigit) && n.any(Char::isLetter) && !moneyWords.containsMatchIn(n) }.sortedByDescending { it.length }) {
            for (m in Regex("(?i)(?<![\\p{L}\\d])" + Regex.escape(n) + "(?![\\p{L}\\d])").findAll(t).toList()) {
                if (moneyBefore.containsMatchIn(t.substring(0, m.range.first)) || moneyAfter.containsMatchIn(t.substring(m.range.last + 1))) continue
                blank(m.range)
            }
        }
        for (d in facts.accountDigits) for (m in Regex("(?<![\\d,.])" + d + "(?![\\d,]|\\.\\d)").findAll(t).toList()) {
            if (accountBefore.containsMatchIn(t.substring(0, m.range.first)) && !moneyAfter.containsMatchIn(t.substring(m.range.last + 1))) blank(m.range)
        }
        return t
    }

    /** The figures [text] states, leaving out the digits of names the app gave ([withoutNames]). What the check reads. */
    fun figures(text: String, facts: Facts): List<Claim> = claims(withoutNames(text, facts))

    /** Whether [c] matches something the app worked out. */
    fun grounded(c: Claim, f: Facts): Boolean = when (c.kind) {
        Kind.Money -> f.money.any { (it - c.value.abs()).abs() <= c.slack } ||
            // Written in paise ("₹820.25") or rounded to the rupee from paise.
            f.money.any { (it.setScale(0, RoundingMode.HALF_UP) - c.value.abs()).abs() <= c.slack }
        Kind.Count -> f.counts.any { it.compareTo(c.value) == 0 }
        Kind.Percent -> f.percents.any { (it - c.value.abs()).abs() <= c.slack }
        Kind.Date -> when {
            c.date != null -> c.date in f.dates || f.ranges.any { c.date in it }
            c.monthDay != null -> f.dates.any { MonthDay.from(it) == c.monthDay } || f.ranges.any { r -> (r.start.year..r.endInclusive.year).any { y -> runCatching { c.monthDay.atYear(y) }.getOrNull()?.let { it in r } == true } }
            else -> true
        }
    }

    /** Whether [text] states [f] itself: the figure an answer puts up must be one its words say. */
    fun states(text: String, f: Figure): Boolean = when (f) {
        is Figure.Money -> Facts().also { it.money += BigDecimal(f.minor).movePointLeft(2).abs().stripTrailingZeros() }.let { one -> claims(text).any { it.kind == Kind.Money && grounded(it, one) } }
        is Figure.Count -> claims(text).any { it.kind == Kind.Count && it.value.compareTo(BigDecimal(f.n)) == 0 }
        is Figure.Words -> text.contains(f.text, ignoreCase = true)
    }

    /** The figures in [text] that nothing the app worked out supports, as they were written. Empty: the text may be shown. */
    fun ungrounded(text: String, facts: Facts): List<String> = figures(text, facts).filterNot { grounded(it, facts) }.map { it.said }
}

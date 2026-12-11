package app.passbook.ask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Reads the commonest questions with no model at all, on every phone and offline. Hand-written patterns for English as it is used
 * in India (₹, Rs, lakh, k, "in Nov", "on Swiggy") and a little Hinglish ("kitna kharch", "pichle mahine"). Every word of the
 * question must be accounted for: a word the patterns do not know means "not understood", never a partial guess, because a question
 * with one word ignored is a different question.
 */
object Rules {
    sealed interface Parsed
    data class Understood(val query: AskQuery) : Parsed
    /** A request for advice or a prediction; [topic] says which facts might bear on it. */
    data class Advice(val topic: AdviceTopic) : Parsed
    data object NotUnderstood : Parsed
    /**
     * The question leaves something out but names nothing to leave out ("except for that, …", "excluding" at the end, an amount with no
     * payee): asked back, never answered as though nothing had been said. [without] is the rest of the question when it is understood,
     * and [plain] its words, offered as the way to ask it leaving nothing out.
     */
    data class AskBack(val message: String, val without: AskQuery?, val plain: String?) : Parsed

    enum class AdviceTopic { Investing, Tax, Other }

    /** Names on the phone the patterns may recognise without a preposition: account names and digits, tag names, routines. Never sent anywhere. */
    data class Known(val accountWords: Set<String> = emptySet(), val tags: List<String> = emptyList(), val payeeWords: Set<String> = emptySet(), val routines: List<String> = emptyList(), val titles: List<String> = emptyList(),
        /** The owner's own category and subcategory names ([app.passbook.data.Categories]): read here, on the phone, and never sent to a model. */
        val categories: List<String> = emptyList(),
        /** The shape of the records, with no name or amount in it: what the on-device model may be told ([Prompt]). */
        val hints: Hints = Hints()) {
        companion object {
            private val generic = setOf("bank", "card", "cards", "savings", "salary", "account", "credit", "debit", "current", "wallet", "the", "and")
            /** The names on this phone the parser may know without a preposition. Used on the phone only. */
            fun of(ledger: Ledger): Known {
                fun words(s: String) = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
                val categoryish = categoryWords.flatMap { (re, _) -> re.split('|') }.toSet()
                return Known(
                    accountWords = ledger.accounts.flatMap { words(it.name) }.filter { it.length >= 3 && it !in generic && it.all(Char::isLetter) }.toSet(),
                    tags = ledger.tags.values.flatten().distinctBy { it.lowercase() },
                    payeeWords = Resolver.payees(ledger.rows).flatMap { it.key.split(' ') }
                        .filter { it.length >= 4 && it.all(Char::isLetter) && it !in filler && it !in stops && it !in generic && it !in categoryish && months.none { m -> it.startsWith(m) } }.toSet(),
                    routines = ledger.routines.keys.toList(),
                    titles = ledger.titles.values.distinctBy { it.lowercase() },
                    categories = ledger.categories.own.map { it.name }.distinctBy { it.lowercase() },
                    hints = Hints.of(ledger),
                )
            }
        }
    }

    /**
     * What a model reading a question in private mode may know about the records without learning anything in them: which days they
     * cover, how many accounts of each kind, and for each of the owner's names (which it only ever sees as a placeholder) how many
     * payments carry it. Never a name, an amount or an account number.
     */
    data class Hints(val firstDay: java.time.LocalDate? = null, val lastDay: java.time.LocalDate? = null, val accountKinds: Map<String, Int> = emptyMap(),
        /** Payments per tag, title, routine or own category, by its name in lower case. */
        val counts: Map<String, Int> = emptyMap()) {
        val empty: Boolean get() = firstDay == null && accountKinds.isEmpty()
        companion object {
            fun of(ledger: Ledger): Hints {
                val ids = ledger.rows.map { it.id }.toSet()
                val counts = HashMap<String, Int>()
                ledger.tags.filterKeys { it in ids }.values.flatten().forEach { counts.merge(it.lowercase(), 1, Int::plus) }
                ledger.titles.filterKeys { it in ids }.values.forEach { counts.merge(it.lowercase(), 1, Int::plus) }
                ledger.routines.forEach { (n, s) -> counts[n.lowercase()] = s.count { it in ids } }
                ledger.categories.own.forEach { c -> counts[c.name.lowercase()] = ledger.rows.count { ledger.inCategory(it, c.name) } }
                return Hints(ledger.firstDay, ledger.rows.maxOfOrNull { it.postedAt }?.let { java.time.Instant.ofEpochMilli(it).atZone(ledger.zone).toLocalDate() },
                    ledger.accounts.groupingBy { it.kind }.eachCount(), counts)
            }
        }
    }

    // ---- normalising ----

    private val hinglish = listOf(
        "kitna kharcha hua" to "how much spent", "kitna kharch hua" to "how much spent", "kitna kharch kiya" to "how much spent", "kitna kharcha kiya" to "how much spent",
        "kitna gaya" to "how much spent", "kitne gaye" to "how much spent", "kitna laga" to "how much spent", "kitna diya" to "how much paid", "kitne diye" to "how much paid",
        "kitna kharch" to "how much spent", "kitna kharcha" to "how much spent", "kitna" to "how much", "kitne" to "how many",
        "kharcha" to "spent", "kharch" to "spent", "kharche" to "spent",
        "pichle mahine" to "last month", "pichhle mahine" to "last month", "is mahine" to "this month", "iss mahine" to "this month",
        "pichle hafte" to "last week", "is hafte" to "this week", "pichle saal" to "last year", "is saal" to "this year",
        "aaj" to "today", "kal" to "yesterday", "pe" to "on", "par" to "on", "mein" to "in",
    )
    private val hinglishFiller = setOf("kiya", "hua", "hai", "tha", "maine", "mera", "meri", "mere", "ka", "ki", "ke", "kya", "ko", "se")

    private val phrases = listOf(
        "family and friends" to "family_and_friends", "fees and charges" to "fees_and_charges", "eating out" to "eating_out",
        "own transfers" to "own_transfer", "own transfer" to "own_transfer", "card payments" to "card_payment", "card payment" to "card_payment",
        "cash withdrawals" to "cash_withdrawal", "cash withdrawal" to "cash_withdrawal", "cash did i withdraw" to "cash_withdrawal", "cash i withdrew" to "cash_withdrawal",
        "withdrew cash" to "cash_withdrawal", "withdraw cash" to "cash_withdrawal", "cash withdrawn" to "cash_withdrawal", "atm withdrawals" to "cash_withdrawal", "atm withdrawal" to "cash_withdrawal",
        "where did my money go" to "where did i spend", "where has my money gone" to "where did i spend", "where does my money go" to "where did i spend", "where did all my money go" to "where did i spend", "other income" to "other_income", "net worth" to "net_worth",
        "networth" to "net_worth", "cash flow" to "cash_flow", "money back" to "refunds", "credit cards" to "cards", "credit card" to "card",
        "mutual funds" to "funds", "mutual fund" to "fund", "dining out" to "eating_out", "eat out" to "eating_out", "ate out" to "eating_out",
    )

    fun normalise(text: String): String {
        var s = " " + text.lowercase().replace('’', '\'').replace('‘', '\'').replace("₹", " rs ") + " "
        s = s.replace(Regex("(\\d),(\\d)"), "$1$2").replace(Regex("(\\d),(\\d)"), "$1$2")
        s = s.replace(Regex("[?!,;\"“”]"), " ").replace(Regex("\\.(\\s|$)"), " ")
        // "This month's spend" is this month's.
        s = s.replace(Regex("\\b(month|week|year|today|yesterday)'s\\b"), "$1")
        s = s.replace("what's", "what is").replace("whats", "what is").replace("how's", "how is").replace("where's", "where is").replace("i've", "i have").replace("didn't", "did not")
        s = s.replace(Regex("\\brs\\.\\s*"), "rs ").replace(Regex("\\binr\\b"), "rs").replace(Regex("\\b(rs)(\\d)"), "$1 $2")
        for ((a, b) in hinglish) s = s.replace(Regex("\\b$a\\b"), b)
        s = s.split(Regex("\\s+")).filter { it !in hinglishFiller }.joinToString(" ", " ", " ")
        for ((a, b) in phrases) s = s.replace(Regex("\\b$a\\b"), b)
        return s.replace(Regex("\\s+"), " ")
    }

    // ---- the pieces of a question ----

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private const val DATE = "(\\d{1,2})(?:st|nd|rd|th)? $MONTH(?: (\\d{4}))?"
    private const val AMT = "(?:rs ?)?(\\d+(?:\\.\\d+)?) ?(k|thousand|lakhs?|lacs?|crores?|cr)?(?: ?(?:rs|rupees|/-))?"
    private const val TIME = "(\\d{1,2})(?:[:.](\\d{2}))? ?(am|pm|a\\.m|p\\.m)?"

    private class Scan(var s: String, val today: LocalDate, val known: Known) {
        val periods = mutableListOf<Pair<Int, Period>>()
        val times = mutableListOf<TimeWindow>()
        var min: Long? = null; var max: Long? = null
        var n: Int? = null; var limit: Int? = null; var sort: Sort? = null
        val weekdays = mutableSetOf<DayOfWeek>()
        var inStatement: Boolean? = null
        val modes = mutableListOf<String>()
        var account: String? = null
        val categories = mutableListOf<String>()
        val payees = mutableListOf<String>()
        val tags = mutableListOf<String>()
        var routine: String? = null
        /** Money both ways with the payee named ("between me and Ravi", "exchanged with Ravi", "Ravi ke saath"). */
        var exchange = false
        /** One of the owner's titles the question names: matched as search words, so "hair oil" finds the payments titled so. */
        var text: String? = null
        var bad = false

        /** Finds [re], hands each match to [f], and blanks what was used so it is not read twice. */
        fun take(re: String, f: (MatchResult) -> Boolean) {
            val r = Regex(re)
            var from = 0
            while (true) {
                val m = r.find(s, from) ?: break
                if (f(m)) { s = s.substring(0, m.range.first) + " ".repeat(m.value.length) + s.substring(m.range.last + 1); from = m.range.last + 1 } else from = m.range.first + 1
                if (from >= s.length) break
            }
        }
        fun has(re: String) = Regex(re).containsMatchIn(s)
        fun drop(re: String) = take(re) { true }
        val words: List<String> get() = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }

    private fun month(word: String): Int = months.indexOf(word.take(3)) + 1

    /** The most recent [m] not after this month, or in [year] when given. */
    private fun monthOf(m: Int, year: String?, today: LocalDate): YearMonth {
        if (year != null) return YearMonth.of(year.toInt(), m)
        val ym = YearMonth.of(today.year, m)
        return if (ym.isAfter(YearMonth.from(today))) ym.minusYears(1) else ym
    }

    private fun date(d: String, m: String, y: String?, today: LocalDate): LocalDate? = runCatching {
        val ym = monthOf(month(m), y, today); ym.atDay(d.toInt())
    }.getOrNull()

    private fun amount(num: String, unit: String?): Long? {
        val base = num.toBigDecimalOrNull() ?: return null
        val times = when (unit?.trimEnd('s')) { null, "" -> 1; "k", "thousand" -> 1_000; "lakh", "lac" -> 1_00_000; "crore", "cr" -> 1_00_00_000; else -> return null }
        return base.multiply(java.math.BigDecimal(times)).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    private fun time(h: String, m: String?, ap: String?): LocalTime? {
        var hour = h.toIntOrNull() ?: return null
        val min = m?.toIntOrNull() ?: 0
        val p = ap?.replace(".", "")
        if (p != null) { if (hour !in 1..12) return null; if (p == "pm" && hour != 12) hour += 12; if (p == "am" && hour == 12) hour = 0 }
        return runCatching { LocalTime.of(hour, min) }.getOrNull()
    }

    private fun periods(x: Scan) {
        val t = x.today
        fun add(m: MatchResult, p: Period?): Boolean { if (p == null) return false; x.periods += m.range.first to p; return true }
        x.take("\\b(?:between|from) $DATE (?:and|to|till|until|-) $DATE\\b") { m ->
            val g = m.groupValues; val a = date(g[1], g[2], g[3].ifEmpty { null }, t); val b = date(g[4], g[5], g[6].ifEmpty { null }, t)
            add(m, if (a != null && b != null && !b.isBefore(a)) Period.Range(a, b) else null)
        }
        x.take("\\b(?:between|from) (\\d{4}-\\d{2}-\\d{2}) (?:and|to|till|until) (\\d{4}-\\d{2}-\\d{2})\\b") { m ->
            val a = runCatching { LocalDate.parse(m.groupValues[1]) }.getOrNull(); val b = runCatching { LocalDate.parse(m.groupValues[2]) }.getOrNull()
            add(m, if (a != null && b != null && !b.isBefore(a)) Period.Range(a, b) else null)
        }
        x.take("\\bsince $DATE\\b") { m -> add(m, date(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }, t)?.takeIf { !it.isAfter(t) }?.let { Period.Range(it, t) }) }
        x.take("\\bsince $MONTH(?: (\\d{4}))?\\b") { m -> add(m, monthOf(month(m.groupValues[1]), m.groupValues[2].ifEmpty { null }, t).let { Period.Range(it.atDay(1), t) }) }
        x.take("\\bon $DATE\\b") { m -> add(m, date(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }, t)?.let { Period.Range(it, it) }) }
        x.take("\\b(?:in |for |during |of )?(?:the )?(?:(this|current|last|previous) )(?:financial year|fy|tax year)\\b") { m -> add(m, Period.Named(if (m.groupValues[1] in setOf("this", "current")) NamedPeriod.ThisFy else NamedPeriod.LastFy)) }
        x.take("\\b(?:in |for |during )?(?:fy|financial year|tax year) ?'?(\\d{2}|\\d{4})(?: ?[-/] ?(\\d{2}|\\d{4}))?\\b") { m ->
            val a = m.groupValues[1].toInt().let { if (it < 100) 2000 + it else it }
            val b = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()
            val ok = b == null || b == (a + 1) % 100 || b == a + 1
            add(m, if (ok && a in 1990..2100) Period.FinancialYear(a) else null)
        }
        x.take("\\b(?:in |over |for |during )?(?:the )?(?:last|past|previous) (\\d{1,3}) days?\\b") { m -> add(m, m.groupValues[1].toInt().takeIf { it in 1..3660 }?.let { Period.LastDays(it) }) }
        x.take("\\b(?:in |over |for |during )?(?:the )?(?:last|past|previous) (\\d{1,2}) weeks?\\b") { m -> add(m, m.groupValues[1].toInt().takeIf { it in 1..520 }?.let { Period.LastDays(it * 7) }) }
        x.take("\\b(?:in |over |for |during )?(?:the )?(?:last|past|previous) (\\d{1,3}) months?\\b") { m -> add(m, m.groupValues[1].toInt().takeIf { it in 1..120 }?.let { Period.LastMonths(it) }) }
        x.take("\\b(?:in |over |for |during )?(?:the )?(?:last|past|previous) (\\d{1,2}) years?\\b") { m -> add(m, m.groupValues[1].toInt().takeIf { it in 1..10 }?.let { Period.LastMonths(it * 12) }) }
        val named = listOf(
            "today|so far today" to NamedPeriod.Today, "yesterday" to NamedPeriod.Yesterday,
            "this week|so far this week|current week" to NamedPeriod.ThisWeek, "last week|previous week" to NamedPeriod.LastWeek,
            "this month|so far this month|current month|this month so far|month to date" to NamedPeriod.ThisMonth, "last month|previous month" to NamedPeriod.LastMonth,
            "this year|current year|so far this year|year to date|this calendar year" to NamedPeriod.ThisYear, "last year|previous year|last calendar year" to NamedPeriod.LastYear,
            "all time|ever|till date|till now|overall|in total|so far" to NamedPeriod.All,
        )
        for ((re, p) in named) x.take("\\b(?:in |for |during |of |over )?(?:the )?(?:$re)\\b") { m -> add(m, Period.Named(p)) }
        x.take("\\b(?:in |for |during |of |over )?(?:the )?(?:month of )?$MONTH(?: (\\d{4}))?\\b") { m ->
            // "may" is also a verb; as a month it needs a preposition or a year.
            val word = m.groupValues[1]
            if (word == "may" && !Regex("^ ?(in|for|during|of|over)").containsMatchIn(m.value) && m.groupValues[2].isEmpty()) false
            else add(m, monthOf(month(word), m.groupValues[2].ifEmpty { null }, t).let { Period.Month(it) })
        }
        x.take("\\b(?:in|for|during) (20\\d{2}|19\\d{2})\\b") { m -> add(m, Period.Year(m.groupValues[1].toInt())) }
        x.periods.sortBy { it.first }
    }

    private fun times(x: Scan) {
        val parts = mapOf("in the morning|morning" to (LocalTime.of(5, 0) to LocalTime.of(11, 59)), "in the afternoon|afternoon" to (LocalTime.of(12, 0) to LocalTime.of(16, 59)),
            "in the evening|evening" to (LocalTime.of(17, 0) to LocalTime.of(20, 59)), "at night|late night|night" to (LocalTime.of(21, 0) to LocalTime.of(4, 59)))
        x.take("\\b(?:between|from) $TIME (?:and|to|till|-) $TIME\\b") { m ->
            val g = m.groupValues
            // Times need a colon or am/pm somewhere, so "between 100 and 150" stays an amount.
            if (g[2].isEmpty() && g[3].isEmpty() && g[5].isEmpty() && g[6].isEmpty()) return@take false
            val ap1 = g[3].ifEmpty { if (g[6].isNotEmpty() && (g[1].toIntOrNull() ?: 99) <= (g[4].toIntOrNull() ?: 0)) g[6] else null }
            val a = time(g[1], g[2].ifEmpty { null }, ap1); val b = time(g[4], g[5].ifEmpty { null }, g[6].ifEmpty { null })
            if (a == null || b == null || a == b) false else { x.times += TimeWindow(a, b); true }
        }
        x.take("\\b(?:around|about|at about|at around|at|near|approx(?:imately)?|roughly) $TIME((?: (?:and|or|&) (?:around |about |at )?$TIME)*)") { m ->
            val all = Regex(TIME).findAll(m.value).toList().filter { it.groupValues[2].isNotEmpty() || it.groupValues[3].isNotEmpty() }
            if (all.isEmpty() || all.size != Regex("\\d{1,2}(?:[:.]\\d{2})?").findAll(m.value).count()) return@take false
            val ws = all.mapNotNull { t -> time(t.groupValues[1], t.groupValues[2].ifEmpty { null }, t.groupValues[3].ifEmpty { null })?.let { TimeWindow(it.minusMinutes(30), it.plusMinutes(30)) } }
            if (ws.size != all.size) false else { x.times += ws; true }
        }
        x.take("\\bafter $TIME\\b") { m -> val g = m.groupValues; if (g[2].isEmpty() && g[3].isEmpty()) false else time(g[1], g[2].ifEmpty { null }, g[3].ifEmpty { null })?.let { x.times += TimeWindow(it, LocalTime.of(23, 59)); true } ?: false }
        x.take("\\bbefore $TIME\\b") { m -> val g = m.groupValues; if (g[2].isEmpty() && g[3].isEmpty()) false else time(g[1], g[2].ifEmpty { null }, g[3].ifEmpty { null })?.let { x.times += TimeWindow(LocalTime.MIDNIGHT, it); true } ?: false }
        for ((re, w) in parts) x.take("\\b(?:$re)s?\\b") { x.times += TimeWindow(w.first, w.second); true }
    }

    private fun counts(x: Scan) {
        x.take("\\btop (\\d{1,2})\\b") { m -> x.n = m.groupValues[1].toInt(); x.s = x.s.replaceRange(m.range, "top".padEnd(m.value.length)); false }
        x.take("\\b(\\d{1,2}) (biggest|largest|smallest|highest|lowest|top)\\b") { m -> x.n = m.groupValues[1].toInt(); x.s = x.s.replaceRange(m.range, " " + m.groupValues[2].padEnd(m.value.length - 1)); false }
        x.take("\\b(biggest|largest|smallest|highest|lowest) (\\d{1,2})\\b") { m -> x.n = m.groupValues[2].toInt(); x.s = x.s.replaceRange(m.range, m.groupValues[1].padEnd(m.value.length)); false }
        x.take("\\b(?:last|latest|recent|newest) (\\d{1,3}) (payments|transactions|txns|expenses|purchases|debits|credits)\\b") { m -> x.limit = m.groupValues[1].toInt(); x.sort = Sort.Newest; x.s = x.s.replaceRange(m.range, " ".repeat(m.value.length - m.groupValues[2].length) + m.groupValues[2]); false }
        x.take("\\b(?:first|oldest|earliest) (\\d{1,3}) (payments|transactions|txns|expenses|purchases)\\b") { m -> x.limit = m.groupValues[1].toInt(); x.sort = Sort.Oldest; x.s = x.s.replaceRange(m.range, " ".repeat(m.value.length - m.groupValues[2].length) + m.groupValues[2]); false }
    }

    private fun amounts(x: Scan) {
        fun a(m: MatchResult, i: Int) = amount(m.groupValues[i], m.groupValues[i + 1].ifEmpty { null })
        x.take("\\b(?:between|from) $AMT (?:and|to|-) $AMT") { m -> val lo = a(m, 1); val hi = a(m, 3); if (lo == null || hi == null || hi < lo) false else { x.min = lo; x.max = hi; true } }
        x.take("\\brs ?(\\d+(?:\\.\\d+)?) ?(k|lakhs?|lacs?|crores?|cr)? ?(?:-|to) ?(?:rs ?)?(\\d+(?:\\.\\d+)?) ?(k|lakhs?|lacs?|crores?|cr)?\\b") { m -> val lo = a(m, 1); val hi = a(m, 3); if (lo == null || hi == null || hi < lo) false else { x.min = lo; x.max = hi; true } }
        x.take("(?:\\b(?:more than|over|above|greater than|at least|min(?:imum)?|bigger than|larger than|exceeding|upwards of)|>=?) $AMT") { m -> a(m, 1)?.let { x.min = it; true } ?: false }
        x.take("(?:\\b(?:less than|under|below|at most|max(?:imum)?|upto|up to|smaller than|cheaper than|within)|<=?) $AMT") { m -> a(m, 1)?.let { x.max = it; true } ?: false }
        x.take("\\b(?:of|for) (?:exactly )?rs ?(\\d+(?:\\.\\d+)?) ?(k|lakhs?|lacs?|crores?|cr)?\\b") { m -> a(m, 1)?.let { x.min = it; x.max = it; true } ?: false }
        x.take("\\b(?:of|for) (?:exactly )?(\\d+(?:\\.\\d+)?) ?(k|lakhs?|lacs?|crores?|cr)? ?(?:rs|rupees)\\b") { m -> a(m, 1)?.let { x.min = it; x.max = it; true } ?: false }
    }

    private val dayNames = mapOf("mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY)

    private fun days(x: Scan) {
        x.take("\\b(?:on |during )?(?:the )?weekends?\\b") { x.weekdays += setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY); true }
        x.take("\\b(?:on |during )?(?:the )?(?:weekdays|working days|workdays)\\b") { x.weekdays += DayOfWeek.entries.take(5); true }
        x.take("\\b(?:on )?(mon|tues?|wed(?:nes)?|thu(?:rs)?|fri|sat(?:ur)?|sun)days?\\b") { m -> x.weekdays += dayNames.getValue(m.groupValues[1].take(3)); true }
    }

    private fun statement(x: Scan) {
        x.take("\\b(?:not (?:yet )?in (?:a |the |any )?(?:bank )?statements?|missing from (?:the |my )?statements?|without (?:a )?statement)\\b") { x.inStatement = false; true }
        if (!x.has("\\b(?:add up|missing|cover|coverage)\\b")) x.take("\\b(?:in|on) (?:a |the |my )?(?:bank )?statements?\\b") { x.inStatement = true; true }
    }

    private fun modes(x: Scan) {
        x.take("\\b(?:by |via |using |through |with |over |on |paid by |paid with |paid via )?(upi|neft|imps|rtgs|atm|cheque|cheques|mandate|autopay|auto pay|auto-debit|auto debit|standing instructions?)\\b") { m ->
            x.modes += when (val k = m.groupValues[1]) { "cheques" -> "CHEQUE"; "autopay", "auto pay", "auto-debit", "auto debit" -> "MANDATE"; else -> if (k.startsWith("standing")) "MANDATE" else k.uppercase() }; true
        }
        x.take("\\b(?:(?:paid |paying )?(?:by|with|using) (?:a |my )?(?:debit )?card|card (?:payments|transactions|spends?|purchases))\\b") { x.modes += "CARD"; true }
        x.take("\\b(?:in |with |by )?cash\\b(?! ?_?withdrawal)") { x.modes += "CASH"; true }
    }

    private fun accounts(x: Scan) {
        // One account by its last digits first ("on my card ending 8043"), so "on my card" is not taken for every card and the digits left over.
        x.take("\\b(?:on|from|in|using|with|via|through|of) (?:my |the )?(?:account |card )?(?:ending (?:in |with )?)?(?:xx|\\*+)?(\\d{4})\\b") { m -> x.account = m.groupValues[1]; true }
        x.take("\\b(?:only |just )?(?:on|from|in|using|with|via|through) (?:my |the )?cards?\\b(?: only)?") { x.account = "card"; true }
        x.take("\\b(?:only |just )?(?:on|from|in|using|with|via|through) (?:my |the )?(?:bank|banks|bank accounts?|savings(?: accounts?)?)\\b(?: only)?") { x.account = "bank"; true }
        if (x.known.accountWords.isNotEmpty()) x.take("\\b(?:on|from|in|using|with|via|through|of) (?:my |the )?([a-z]+)(?: (?:bank|card|account|savings|salary))*\\b") { m ->
            if (m.groupValues[1] in x.known.accountWords) { x.account = m.groupValues[1]; true } else false
        }
        x.take("\\b(?:my )?cards only\\b") { x.account = "card"; true }
    }

    private val categoryWords: List<Pair<String, String>> = listOf(
        "eating_out|food|restaurants?|dining|takeaways?|food delivery" to "Eating out", "groceries|grocery|vegetables|kirana" to "Groceries",
        "transport|transportation|commute|commuting|cabs?|taxis?|autos?|rides?|metro|fuel|petrol" to "Transport", "rent" to "Rent", "shopping|clothes" to "Shopping",
        "health|medical|medicines?|doctors?|pharmacy|hospital" to "Health", "subscriptions?" to "Subscriptions", "bills|utilities|utility bills|electricity|internet|broadband" to "Bills",
        "travel|trips?|flights?|hotels?" to "Travel", "entertainment|movies?" to "Entertainment", "salary|salaries" to "Salary",
        "family_and_friends|family|friends" to "Family and friends", "people" to "People", "fees_and_charges|fees|charges|bank charges" to "Fees and charges",
        "card_payment" to "Card payment", "own_transfer|transfers" to "Own transfer", "cash_withdrawal" to "Cash withdrawal", "other_income" to "Other income",
        "uncategori[sz]ed|without (?:a )?category|no category" to "Uncategorised",
    )

    private fun categoryOf(phrase: String): String? = categoryWords.firstOrNull { (re, _) -> Regex("^(?:$re)$").matches(phrase.trim()) }?.second

    /** Words that may sit in a question without changing it. */
    private val filler = setOf(
        "i", "me", "my", "mine", "we", "our", "did", "do", "does", "done", "have", "has", "had", "was", "were", "is", "are", "am", "be", "been", "the", "a", "an",
        "so", "far", "in", "on", "at", "to", "from", "for", "of", "with", "by", "and", "or", "how", "much", "many", "what", "which", "please", "pls", "tell", "show",
        "give", "list", "about", "there", "it", "that", "those", "these", "them", "any", "all", "money", "rs", "rupees", "amount", "can", "you", "could", "would", "will",
        "just", "only", "up", "out", "total", "overall", "get", "got", "this", "on", "till", "now", "until", "whole", "entire", "period", "time", "times", "made",
        "spent", "spend", "spending", "spends", "paid", "pay", "payment", "payments", "transactions", "transaction", "txns", "txn", "expenses", "expense", "expenditure",
        "went", "go", "goes", "gone", "into", "towards", "toward", "used", "use", "some", "kind", "sort", "every", "each", "per", "all-time", "let", "know", "see", "check",
        "find", "want", "need", "looking", "look", "detail", "details", "breakdown", "summary", "where", "when", "who", "whom", "than", "as", "if", "else", "much", "lot", "¤",
    )

    /** Words that end a payee's name in "on X", "to X". */
    private val stops = filler - setOf("pay", "paid", "money") + setOf("only", "just", "via", "using", "during", "since", "between", "more", "less", "over", "under", "above",
        "below", "per", "average", "compare", "compared", "vs", "versus", "trend", "most", "top", "biggest", "largest", "smallest", "this", "last",
        "month", "months", "week", "weeks", "year", "years", "day", "days", "daily", "weekly", "monthly", "category", "categories", "subcategory", "subcategories", "payee", "payees", "number", "count", "amount")

    /** Stands where a payee's name was taken out of the question. */
    private const val MARK = "¤"

    private fun capturePayees(x: Scan) {
        // "when is FibreNet Broadband due" names a bill.
        x.take("\\bwhen is (?:my |the )?(.+?) (?:bill )?due\\b") { m -> x.payees += m.groupValues[1].trim(); x.s = x.s.replaceRange(m.range, "due".padStart(m.value.length)); false }
        x.take("\\b(?:on|at|to|from|paid|pay|paying|towards|for|with|by) ([a-z0-9][a-z0-9.&'_-]*(?: [a-z0-9][a-z0-9.&'_-]*){0,4})") { m ->
            val words = m.groupValues[1].split(' ')
            val kept = words.takeWhile { it !in stops && it != "due" }
            if (kept.isEmpty()) return@take false
            val phrase = kept.joinToString(" ")
            val cat = categoryOf(phrase)
            val tag = x.known.tags.firstOrNull { it.equals(phrase.replace('_', ' '), ignoreCase = true) }
            val title = x.known.titles.firstOrNull { it.equals(phrase.replace('_', ' '), ignoreCase = true) }
            when {
                cat != null -> x.categories += cat
                tag != null -> x.tags += tag
                title != null && x.text == null -> x.text = title
                Regex("^\\d+(\\.\\d+)?$").matches(phrase) -> return@take false
                else -> x.payees += phrase.replace('_', ' ')
            }
            // The name is replaced by a mark and the word before it kept, so "when did I last pay X" still reads as a question about paying.
            val start = m.range.first + m.value.indexOf(m.groupValues[1])
            x.s = x.s.replaceRange(start, start + phrase.length, MARK.padEnd(phrase.length))
            false
        }
    }

    /**
     * Money both ways with someone: "between me and Ravi", "exchanged with Ravi", "transactions with Ravi", "Ravi ke saath". The name is
     * taken as a payee and the question becomes money sent and received with them.
     */
    private fun exchange(x: Scan) {
        val name = "([a-z][a-z0-9.&'_-]*(?: [a-z][a-z0-9.&'_-]*){0,3})"
        fun named(raw: String): String? = raw.split(' ').takeWhile { it !in stops }.joinToString(" ").takeIf { it.isNotEmpty() && categoryOf(it) == null }
        fun hit(m: MatchResult, phrase: String): Boolean {
            x.exchange = true; x.payees += phrase.replace('_', ' ')
            return true
        }
        val ways = "(?:(?:money )?(?:exchanges?|exchanged|transactions?|dealings?|lena dena|len den|lenden|transfers?)(?: of money)? )?(?:(?:took|take|takes|taking) place |happened |happen |went |go |moved |was there |were there |have i had |did i have |do i have )?"
        x.take("\\b(?:how much )?(?:money )?$ways(?:between|b/w|btw) (?:me|us|myself) and $name") { m -> val p = named(m.groupValues[1]) ?: return@take false
            x.s = x.s.replaceRange(m.range.first, m.range.first + m.value.indexOf(m.groupValues[1]) + p.length, " ".repeat(m.value.indexOf(m.groupValues[1]) + p.length)); hit(m, p); false }
        x.take("\\b(?:money )?(?:exchanges?|exchanged|transactions?|dealings?|lena dena|len den|lenden) (?:i (?:had |have |did )?)?with $name") { m -> val p = named(m.groupValues[1]) ?: return@take false
            x.s = x.s.replaceRange(m.range.first, m.range.first + m.value.indexOf(m.groupValues[1]) + p.length, " ".repeat(m.value.indexOf(m.groupValues[1]) + p.length)); hit(m, p); false }
        x.take("\\b$name saath\\b") { m -> val p = m.groupValues[1].split(' ').dropWhile { it in filler || it in stops }.joinToString(" ").takeIf { it.isNotEmpty() } ?: return@take false
            val at = m.range.first + m.value.lastIndexOf(p)
            x.s = x.s.substring(0, at) + " ".repeat(m.range.last + 1 - at) + x.s.substring(m.range.last + 1); hit(m, p); false }
    }

    /**
     * One of the owner's routines named in the question ("office travel", "my tea routine"). Read before anything else, because its
     * words are the owner's own: "office travel" is the routine, not the category Travel. The longest name wins; one routine a question.
     */
    private fun routines(x: Scan) {
        for (name in x.known.routines.sortedByDescending { it.length }) {
            val n = normalise(name).trim()
            if (n.isEmpty() || x.routine != null) continue
            x.take("\\b(?:(?:on|for|to|in|by|under|with) )?(?:(?:my|the|our) )?(?:routine (?:called |named )?)?${Regex.escape(n)}(?: routines?)?\\b") { x.routine = name; true }
        }
    }

    /**
     * The owner's own categories and subcategories named in the question ("office travel", "home office"), read right after routines and
     * before the built-in category words, so "office travel" is the subcategory and not Travel with "office" left over. Longest first.
     */
    private fun ownCategories(x: Scan) {
        for (name in x.known.categories.sortedByDescending { it.length }) {
            val n = normalise(name).trim()
            if (n.isEmpty()) continue
            x.take("\\b(?:(?:on|for|in|under|towards) )?(?:(?:my|the|our) )?${Regex.escape(n)}(?: (?:sub)?categor(?:y|ies))?\\b") { if (x.categories.none { it.equals(name, true) }) x.categories += name; true }
        }
    }

    private fun categories(x: Scan) {
        for ((re, cat) in categoryWords) x.take("\\b(?:$re)\\b") { if (cat !in x.categories) x.categories += cat; true }
    }

    private fun bareNames(x: Scan) {
        for (t in x.known.tags) x.take("\\b${Regex.escape(t.lowercase())}\\b") { x.tags += t; true }
        if (x.known.payeeWords.isNotEmpty()) for (w in x.words.filter { it !in filler && it in x.known.payeeWords }) x.take("\\b${Regex.escape(w)}\\b") { x.payees += w; true }
    }

    // ---- advice ----

    private val advice = Regex("\\b(should i|shall i|is it (?:a )?good (?:time|idea)|worth (?:buying|investing|it)|recommend|suggest (?:a |some |any )?(?:fund|stock|share|investment|plan)|which (?:fund|stock|share|scheme)s? (?:should|to|is best)|where (?:should|to) (?:i )?invest|best (?:fund|stock|share|investment|sip)s?|predict|forecast|will (?:the |my )?(?:market|stocks?|nifty|sensex|funds?|price|nav|gold|it|rates?)\\b.*\\b(?:go|rise|fall|crash|grow|be|increase|drop)|(?:buy|sell) (?:or (?:sell|buy|hold) )?(?:more )?(?:stocks?|shares?|funds?|gold|crypto|bitcoin|units)|how (?:can|do|should) i (?:save|reduce|cut) (?:on )?tax|tax (?:saving )?(?:advice|tips|planning)|save (?:more )?tax|tax regime|old or new regime|how much tax (?:will|should|do) i)\\b")

    fun adviceTopic(norm: String): AdviceTopic? {
        if (!advice.containsMatchIn(norm)) return null
        return when {
            Regex("\\btax|regime\\b").containsMatchIn(norm) -> AdviceTopic.Tax
            Regex("\\b(invest|fund|stock|share|sip|market|nifty|sensex|gold|crypto|bitcoin|nav|units|portfolio)").containsMatchIn(norm) -> AdviceTopic.Investing
            else -> AdviceTopic.Other
        }
    }

    // ---- the question as a whole ----

    // ---- leaving things out ----

    /** Where the owner put a comma, question mark or semicolon: what a question leaves out ends there. */
    private const val BREAK = "¦"
    /** Punctuation kept as [BREAK] for reading what is left out; a comma inside a number ("30,000") is not one. */
    private fun breaks(text: String): String = text.replace(Regex(",(?!\\d)|[?;!]+"), " $BREAK ")

    /** Words before what is left out. "Without a statement" and "without a category" are filters, not this. */
    private val leaveOut = Regex("\\b(except for|except|excluding|exclude|without|apart from|other than|leaving out|leave out|not counting|not including|minus)\\b(?! (?:a |any |the |my )?(?:bank )?(?:statements?|category|categories)\\b)")
    /** Hinglish words after it: "Mammy ko 30000 chhod ke", "rent ke alawa" (ko and ke are already dropped). */
    private val leaveOutAfter = Regex("\\b(chhod(?:ke|kar|kr)?|chod(?:ke|kar|kr)?|alawa|alava|ilawa|elawa)\\b")
    /** Where what is left out stops and the question goes on: a break, a question word, a period, or spending said on its own. */
    private val goesOn = Regex("$BREAK|\\b(?:how|much|many|what|which|show|list|tell|give|total|did|do|does|was|were|this|last|previous|past|current|today|yesterday|since|during|so far|till|until|overall|top|compare|by month|month by month|each month)\\b|\\b(?:spend|spent|spending|expenses?|expenditure)\\b(?! (?:to|on|at|for)\\b)|\\b(?:in|for|during) $MONTH\\b")

    /** A question split into the rest of it ([main]) and what it leaves out ([left]). */
    private data class Split(val main: String, val left: String)

    private fun split(s: String): Split? {
        leaveOut.find(s)?.let { m ->
            val after = s.substring(m.range.last + 1)
            val stop = goesOn.find(after)?.range?.first ?: after.length
            return Split(s.substring(0, m.range.first) + " " + after.substring(stop), after.substring(0, stop))
        }
        leaveOutAfter.find(s)?.let { m ->
            val before = s.substring(0, m.range.first)
            val from = goesOn.findAll(before).lastOrNull()?.range?.last?.plus(1) ?: 0
            return Split(before.substring(0, from) + " " + s.substring(m.range.last + 1), before.substring(from))
        }
        return null
    }

    private sealed interface Left
    private data class Named(val x: Exclude) : Left
    private data class Unnamed(val message: String) : Left

    const val LEAVE_OUT_WHAT = "Leave out what? Name a payee, a category, a tag or a payment, as in “excluding rent”."

    /** Words a part of what is left out may carry without naming anything: "the 30k sent to", "jo bheje". */
    private val leftFiller = setOf("sent", "send", "given", "gave", "give", "transferred", "transfer", "bheje", "bheja", "bheji", "diye", "diya", "jo", "wala", "wale", "waale", "one", "ones", "plus", "also", "too")

    /** What [text] names to leave out: payees (an amount narrowing them), categories, tags, titles. Each part is read as a whole. */
    private fun leftOut(text: String, known: Known): Left {
        var t = " " + text.replace(BREAK, " ") + " "
        val amounts = Regex("(?<![a-z0-9.])(?:rs ?)?(\\d+(?:\\.\\d+)?) ?(k|thousand|lakhs?|lacs?|crores?|cr)?(?: ?(?:rs|rupees|/-))?(?![a-z0-9])").findAll(t).toList()
        if (amounts.size > 1) return Unnamed("Leave out which payment? Name one amount at a time, with whom it went to.")
        val amount = amounts.firstOrNull()?.let { m -> amount(m.groupValues[1], m.groupValues[2].ifEmpty { null }) }
        amounts.firstOrNull()?.let { m -> t = t.replaceRange(m.range, " ".repeat(m.value.length)) }
        val payees = mutableListOf<String>(); val categories = mutableListOf<String>(); val tags = mutableListOf<String>(); val titles = mutableListOf<String>()
        for (piece in t.split(Regex("\\b(?:and|or|&)\\b"))) {
            val words = piece.trim().split(Regex("\\s+")).filter { it.isNotEmpty() && it !in filler && it !in leftFiller && it != MARK }
            if (words.isEmpty()) continue
            val phrase = words.joinToString(" ")
            fun same(name: String) = normalise(name).trim() == phrase || normalise(name).trim() == piece.trim()
            known.categories.firstOrNull(::same)?.let { categories += it; continue }
            categoryOf(phrase)?.let { categories += it; continue }
            known.tags.firstOrNull(::same)?.let { tags += it; continue }
            known.titles.firstOrNull(::same)?.let { titles += it; continue }
            payees += phrase.replace('_', ' ')
        }
        if (amount != null && payees.isEmpty()) return Unnamed("Leave out ${Executor.rs(amount)} paid to whom? Add the payee's name after the amount.")
        if (payees.isEmpty() && categories.isEmpty() && tags.isEmpty() && titles.isEmpty()) return Unnamed(LEAVE_OUT_WHAT)
        return Named(Exclude(payees = payees.distinct(), categories = categories.distinct(), tags = tags.distinct(), tagExact = tags.isNotEmpty(), titles = titles.distinct(), minMinor = amount, maxMinor = amount))
    }

    /** A question that leaves something out, or null when it says no such thing. */
    private fun excluding(text: String, today: LocalDate, known: Known): Parsed? {
        val sp = split(normalise(breaks(text))) ?: return null
        val main = sp.main.replace(BREAK, " ").replace(Regex("\\s+"), " ").let { " ${it.trim()} " }
        val rest = if (main.isBlank()) null else build(Scan(main, today, known))
        return when (val l = leftOut(sp.left, known)) {
            is Unnamed -> AskBack(l.message, rest, main.trim().takeIf { rest != null }?.replaceFirstChar { it.uppercase() }?.let { "$it?" })
            is Named -> {
                val q = rest ?: return NotUnderstood
                (QueryJson.decode(QueryJson.encode(q.copy(exclude = l.x)), known.categories) as? QueryJson.Ok)?.query?.let { Understood(it) } ?: NotUnderstood
            }
        }
    }

    fun parse(text: String, today: LocalDate, known: Known = Known()): Parsed {
        val norm = normalise(text)
        if (norm.isBlank()) return NotUnderstood
        adviceTopic(norm)?.let { return Advice(it) }
        excluding(text, today, known)?.let { return it }
        val x = Scan(norm, today, known)
        val q = build(x) ?: return NotUnderstood
        return Understood(q)
    }

    /** The ways a question says "money out", Home's label: "money out", "money that went out", "money is going out", "outflow". */
    private const val MONEY_OUT = "money (?:that |which )?(?:is |has |have )?(?:went |going |goes |gone )?out|outflows?"

    private fun build(x: Scan): AskQuery? {
        // The filters first, on the whole question, so a word that also names a kind of question ("by", "with", "max") is read in place.
        routines(x); ownCategories(x); periods(x); times(x); counts(x); amounts(x); days(x); statement(x); modes(x); accounts(x); exchange(x); capturePayees(x)
        // Then what kind of question it is.
        val s0 = x.s
        fun has(re: String) = Regex(re).containsMatchIn(s0)
        var intent: Intent? = null
        var balance: BalanceOf? = null; var bills: BillsShow? = null; var holdings: HoldingsShow? = null; var flow: Flow? = null
        var by: GroupBy? = null; var rank: Rank? = null; var per: Per? = null; var which: Which? = null
        val income = has("\\b(earn|earned|earnings|income|received|receive|credited|salary|salaries|came in|come in|money in|inflow|got paid|get paid|getting paid)\\b")
        val gotPaid = has("\\b(got|get|getting) paid\\b")
        val spendSaid = has("\\b(spend|spent|spending|spends|expenses?|expenditure|paid|pay|payments?|bought|buy|cost|debits?|sent|send|transferred|gave)\\b")
        // "Money out" is Home's own label for a figure of its own, cash flow's, which is not always what was spent: asked for by that
        // name it is that figure ([Measure.MoneyOut]). A word for spending beside it keeps the question about spending.
        val moneyOut = has("\\b($MONEY_OUT)\\b")
        val spendWord = spendSaid || moneyOut
        val invested = has("\\b(invest|invested|investing|sips?|investments)\\b")
        val refunds = has("\\b(refunds?|refunded)\\b")
        val net = has("\\b(saved|save|savings|net|cash_flow|surplus)\\b")
        when {
            has("\\bnet_worth\\b") -> { intent = Intent.Balance; balance = BalanceOf.NetWorth }
            has("\\b((?:how much|what) (?:do |did )?i owe|owed? on (?:my |the )?cards?|card (?:dues|outstanding|owed|debt)|outstanding on (?:my )?cards?|cards? owe)") -> { intent = Intent.Balance; balance = BalanceOf.CardOwed }
            has("\\b(balances?|how much (?:money )?(?:do |is )?(?:i have|there) in|how much is in)\\b") || (has("\\bhow much (?:money )?(?:do )?i have\\b") && x.account != null) -> { intent = Intent.Balance }
            has("\\b(overdue|due|upcoming bills?|bills? (?:due|paid|coming)|unpaid bills?|next bill|bills? this cycle)\\b") -> { intent = Intent.Bills; bills = if (has("\\b(overdue|late)\\b")) BillsShow.Overdue else if (has("\\bpaid\\b")) BillsShow.Paid else BillsShow.Next }
            has("\\b(holdings?|portfolio|my funds|funds? (?:worth|value)|investments? (?:worth|value)|value of (?:my )?investments|worth of (?:my )?investments|returns? on|gains? on|profit on|(?:how|what) (?:much )?(?:are|is) my (?:investments|funds|portfolio))") ->
                { intent = Intent.Holdings; holdings = if (has("\\b(gains?|returns?|profit)\\b")) HoldingsShow.Gain else if (has("\\b(by fund|each fund|per fund|which funds)\\b")) HoldingsShow.ByFund else HoldingsShow.Value }
            has("\\b(needs? (?:a )?(?:category|review|attention|sorting|look)|uncategori[sz]ed|without (?:a )?category|to review|to sort|need categori[sz]ing)\\b") && !has("\\b(spend|spent|how much)\\b") -> intent = Intent.Review
            has("\\bstatements?\\b") && has("\\b(add up|adds up|missing|cover|covered|coverage|gaps?)\\b") || has("\\bmissing statements?\\b") -> intent = Intent.Coverage
            has("\\b(recurring|regular (?:payments?|income|money|bills|expenses)|repeat(?:ing)? payments|what subscriptions|subscriptions do i have|standing instructions|autopays)\\b") ||
                (has("\\b(?:what|which) (?:are )?(?:all )?my subscriptions\\b|^ ?(?:list |show )?(?:all )?(?:of )?my subscriptions ?$") && !has("\\b(how much|spent|spend|total)\\b")) -> { intent = Intent.Recurring; flow = if (income) Flow.In else Flow.Out }
            has("\\b(when (?:did|was|do) i (?:last |first )?(?:pay|paid|spend|spent|buy|bought|get|receive|go|order)|last time i|first time i|when was (?:my |the )?(?:last|first) (?:payment|time)|(?:last|first) (?:payment|paid) to)") -> { intent = Intent.When; which = if (has("\\bfirst\\b")) Which.First else Which.Last }
            has("\\b(compare|compared|comparison|vs|versus)\\b") -> intent = Intent.Compare
            // "Did I spend more this month than last month": two periods set against each other.
            x.periods.size == 2 && has("\\b(more|less|higher|lower)\\s+than\\b") -> intent = Intent.Compare
            has("\\b(average|avg|on average|daily|per day|a day|per week|weekly|a week|per month|a month)\\b") && !has("\\b(trend|by month|month by month|each month|every month|monthly)\\b") -> {
                intent = Intent.Average; per = if (has("\\b(week|weekly)\\b")) Per.Week else if (has("\\b(month|monthly)\\b")) Per.Month else Per.Day }
            has("\\b(trend|month by month|by month|each month|every month|monthly|month-wise|month wise|over time|over the months)\\b") -> intent = Intent.Trend
            // "Transport by subcategory", "split Transport into its subcategories": each subcategory of the category named, and its own payments.
            has("\\b(?:by |into |per |each )?(?:its )?sub-?categor(?:y|ies)\\b") -> { intent = Intent.Top; by = GroupBy.Subcategory; rank = Rank.Total }
            has("\\b(top|most|highest (?:category|payee)|where (?:do|did) i spend|who (?:do|did) i pay)\\b") && !has("\\b(most expensive|biggest (?:single )?(?:payment|expense|purchase|transaction))") -> {
                intent = Intent.Top
                by = if (has("\\b(categor|where)")) GroupBy.Category else if (has("\\btags?\\b")) GroupBy.Tag else GroupBy.Payee
                rank = if (has("\\b(most often|most times|how often|frequently|most frequent|number of)\\b")) Rank.Count else Rank.Total
            }
            has("\\b(biggest|largest|highest|most expensive|costliest|maximum|max|smallest|lowest|cheapest|minimum)\\b") -> intent = if (has("\\b(smallest|lowest|cheapest|minimum)\\b")) Intent.Smallest else Intent.Largest
            has("\\b(how many|number of|count)\\b") -> intent = Intent.Count
            has("\\b(show|list|see|display|which (?:payments|transactions)|what (?:payments|transactions|did i buy)|all (?:my )?(?:payments|transactions))\\b") -> intent = Intent.List
            has("\\b(how much|total|sum|amount)\\b") || spendWord || income || invested || refunds || net -> intent = Intent.Total
            // A routine named with a period and nothing else ("office travel last month") asks what it came to.
            x.routine != null -> intent = Intent.Total
            // So is one of the owner's tags named alone ("office travel", "hill trip last month").
            x.known.tags.any { t -> s0.trim() == t.lowercase().trim() } -> intent = Intent.Total
        }
        // "With Ravi", asked about no particular way, is money both ways with Ravi.
        if (!x.exchange && x.payees.size == 1 && has("\\bwith $MARK") && !spendWord && !income && !invested && !refunds && !net && intent in setOf(null, Intent.Total, Intent.List)) x.exchange = true
        if (x.exchange && intent == null) intent = Intent.Total
        if (intent == null) return null

        // Remove the words that said what kind of question it was.
        x.drop("\\b(net_worth|how much (?:do |did )?i owe|owed?|owe|dues|outstanding|debt|balances?|i have|is in|there)\\b")
        if (intent == Intent.Bills) x.drop("\\b(overdue|due|upcoming|unpaid|next|coming|this cycle|bills?|what|is|are|paid|late|cycle)\\b")
        x.drop("\\b(holdings?|portfolio|worth|value|returns?|gains?|profit|by fund|each fund|per fund|which funds)\\b")
        if (intent == Intent.Holdings) x.drop("\\b(funds?|investments?|up|down)\\b")
        x.drop("\\b(needs?|review|attention|sorting|look|to sort|categori[sz]ing)\\b")
        if (intent == Intent.Review) x.drop("\\b(category|uncategori[sz]ed|without (?:a )?category)\\b")
        if (intent == Intent.Coverage) x.drop("\\b(statements?|add up|adds up|missing|cover|covered|coverage|gaps?|which)\\b")
        if (intent == Intent.Recurring) x.drop("\\b(recurring|regular|repeat(?:ing)?|subscriptions|standing instructions|autopays|income)\\b")
        if (intent == Intent.When) x.drop("\\b(when|last time|first time|last|first|did|was|i|go|order|buy|bought|get|receive)\\b")
        x.drop("\\b(compare|compared|comparison|vs|versus|with|against)\\b")
        if (intent == Intent.Compare) x.drop("\\b(more|less|higher|lower)\\s+than\\b")
        x.drop("\\b(sent|send|transferred|gave)\\b")
        x.drop("\\b(average|avg|on average|daily|per day|a day|per week|weekly|a week|per month|a month)\\b")
        x.drop("\\b(trend|month by month|by month|each month|every month|monthly|month-wise|month wise|over time|over the months)\\b")
        x.drop("\\b(top|most often|most times|how often|frequently|most frequent|most|highest|by number|by count|by amount|by total|categories|category-wise|category|payees|payee|merchants|shops|tags|tag|whom|where)\\b")
        x.drop("\\b(biggest|largest|most expensive|costliest|maximum|max|smallest|lowest|cheapest|minimum|single|one|ones)\\b")
        x.drop("\\b(how many|number of|count|show|list|see|display)\\b")
        if (by == GroupBy.Subcategory) x.drop("\\b(?:split|broken down|break down|within|by|into|per|each|its|sub-?categor(?:y|ies))\\b")

        // The owner's own tags before category words, longest first, so "office travel" is the tag and not the Travel category with
        // "office" left over. A tag spelled exactly like a category is left to the category, as before.
        for (t in x.known.tags.filter { Vocab.category(it) == null }.sortedByDescending { it.length }) x.take("\\b${Regex.escape(t.lowercase())}\\b") { x.tags += t; true }
        // Then the owner's titles, which are neither: the first one named narrows by its words.
        for (t in x.known.titles.filter { t -> Vocab.category(t) == null && x.known.tags.none { it.equals(t, true) } }.sortedByDescending { it.length })
            x.take("\\b${Regex.escape(t.lowercase())}\\b") { if (x.text == null) { x.text = t; true } else false }
        categories(x); bareNames(x)
        // Measure words, then anything left must be filler.
        x.drop("\\b($MONEY_OUT)\\b")
        x.drop("\\b(earn|earned|earnings|income|received|receive|credited|came in|come in|money in|inflow|got paid|get paid|getting paid|invest|invested|investing|sips?|investments?|refunds?|refunded|saved|save|savings|net|cash_flow|surplus|bought|buy|cost|debits?|credits?)\\b")
        if (x.words.any { it !in filler }) return null

        val period = x.periods.getOrNull(0)?.second
        val second = x.periods.getOrNull(1)?.second
        if (x.periods.size > 2) return null
        if (second != null && intent != Intent.Compare) return null
        val measure = when {
            intent !in QueryJson.measured -> null
            x.exchange -> Measure.Exchange
            refunds -> Measure.Refunds
            invested -> Measure.Invested
            income && (!spendWord || gotPaid) -> Measure.Income
            net && !spendWord -> Measure.Net
            moneyOut && !spendSaid -> Measure.MoneyOut
            intent in setOf(Intent.List, Intent.Count, Intent.Largest, Intent.Smallest, Intent.When) && !spendWord -> null
            else -> Measure.Spending
        }
        val filters = Filters(categories = x.categories.distinct(), payees = x.payees.distinct(), tags = x.tags.distinct(), tagExact = x.tags.isNotEmpty(),
            account = x.account, modes = x.modes.distinct(), minMinor = x.min, maxMinor = x.max, text = x.text, inStatement = x.inStatement, times = x.times.distinct(), weekdays = x.weekdays.toSet(),
            routine = x.routine)
        val i: Intent = intent
        val q = when (i) {
            // "What do I owe on my cards" names cards twice; it is the cards' debt either way. One card named ("on my Larch card", "on 8043") is that card's debt.
            Intent.Balance -> if (balance == BalanceOf.CardOwed) AskQuery(i, balance = balance, filters = Filters(account = filters.account?.takeIf { it != "card" }))
                .takeIf { filters.copy(account = null).empty && filters.account != "bank" && period == null }
                else AskQuery(i, balance = balance ?: if (filters.account != null) BalanceOf.Account else BalanceOf.All, filters = Filters(account = filters.account))
                .takeIf { filters.copy(account = null).empty && period == null }
            Intent.Bills -> AskQuery(i, bills = bills, filters = Filters(payees = filters.payees)).takeIf { filters.copy(payees = emptyList(), categories = emptyList()).empty && period == null }
            Intent.Holdings -> AskQuery(i, holdings = holdings).takeIf { filters.copy(categories = emptyList()).empty && period == null }
            Intent.Coverage -> AskQuery(i).takeIf { filters.empty && period == null }
            Intent.Recurring -> AskQuery(i, flow = flow).takeIf { filters.copy(categories = filters.categories - "Salary" - "Subscriptions").empty && period == null }
            Intent.Review -> AskQuery(i, period = period, filters = filters.copy(categories = filters.categories - "Uncategorised"))
            Intent.Compare -> AskQuery(i, measure, period ?: Period.Named(NamedPeriod.ThisMonth), second ?: previousOf(period ?: Period.Named(NamedPeriod.ThisMonth), x.today) ?: return null, filters)
            Intent.Top -> AskQuery(i, measure, period, filters = filters, by = by, rank = rank, n = x.n)
            Intent.Average -> AskQuery(i, measure, period, filters = filters, per = per)
            Intent.Largest, Intent.Smallest -> AskQuery(i, measure, period, filters = filters, n = x.n)
            Intent.List -> AskQuery(i, measure, period, filters = filters, sort = x.sort, limit = x.limit)
            Intent.When -> AskQuery(i, measure, null, filters = filters, which = which).takeIf { filters.payees.isNotEmpty() || filters.tags.isNotEmpty() || filters.categories.isNotEmpty() || filters.routine != null }
            else -> AskQuery(i, measure, period, filters = filters, limit = null)
        } ?: return null
        if (x.limit != null && q.intent != Intent.List) return null
        // Two payees or two categories compared with each other is not something the schema says; it is not guessed at.
        if (q.intent == Intent.Compare && (filters.payees.size > 1 || filters.categories.size > 1 || filters.tags.size > 1)) return null
        if (x.n != null && q.intent !in setOf(Intent.Top, Intent.Largest, Intent.Smallest)) return null
        // A query the codec would refuse is not understood either.
        return (QueryJson.decode(QueryJson.encode(q), x.known.categories) as? QueryJson.Ok)?.query
    }

    /** The period before [p] of the same length: last month for this month, last year for this year. */
    fun previousOf(p: Period, today: LocalDate): Period? = when (p) {
        is Period.Named -> when (p.name) {
            NamedPeriod.ThisMonth -> Period.Named(NamedPeriod.LastMonth); NamedPeriod.LastMonth -> Period.Month(YearMonth.from(today).minusMonths(2))
            NamedPeriod.ThisWeek -> Period.Named(NamedPeriod.LastWeek); NamedPeriod.Today -> Period.Named(NamedPeriod.Yesterday)
            NamedPeriod.ThisYear -> Period.Named(NamedPeriod.LastYear); NamedPeriod.ThisFy -> Period.Named(NamedPeriod.LastFy)
            else -> null
        }
        is Period.Month -> Period.Month(p.month.minusMonths(1))
        is Period.Year -> Period.Year(p.year - 1)
        is Period.FinancialYear -> Period.FinancialYear(p.startYear - 1)
        else -> null
    }

    // ---- follow-ups ----

    /**
     * A short question that leans on the one before ("and last month?", "only on cards", "show them", "what about Swiggy?"): the
     * previous query with what the new words change. Null when the words say something else or nothing.
     */
    fun followUp(text: String, previous: AskQuery, today: LocalDate, known: Known = Known()): AskQuery? {
        var norm = normalise(text)
        if (adviceTopic(norm) != null) return null
        val lead = Regex("^ (?:and|what about|how about|same for|same but|but|now|also|then|ok|okay|just|only|and for|what about for|and what about|and how about) ")
        val marked = lead.containsMatchIn(norm)
        norm = norm.replace(lead, " ")
        val words = norm.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        // "Include it": the question before, leaving nothing out.
        if (Regex("^ (?:include|including|count|add|add back) (?:it|that|them|those|this|that one|what was left out|everything)(?: (?:back|too|in|again|as well))* ?$").matches(norm))
            return if (!previous.exclude.empty) previous.copy(exclude = Exclude()) else null
        if (Regex("^ (?:show|list|see|which are|what are) (?:me )?(?:them|those|these|the transactions|the payments|the rows|which ones)? ?$").matches(norm) || norm.trim() in setOf("which ones", "show them", "list them"))
            return if (previous.intent in QueryJson.rowIntents) AskQuery(Intent.List, previous.measure, previous.period, filters = previous.filters) else null
        if (norm.trim() in setOf("how many", "how many of them", "how many times", "count them")) return if (previous.intent in QueryJson.rowIntents) AskQuery(Intent.Count, previous.measure, previous.period, filters = previous.filters) else null
        // A full question of its own is not a follow-up.
        if (!marked && parse(text, today, known) is Understood) return null
        // "And without rent?", "except the 30k to Mammy", "last month excluding Swiggy": the question before, leaving that out too.
        split(norm)?.let { sp ->
            if (previous.intent !in QueryJson.rowIntents) return null
            val l = leftOut(sp.left, known) as? Named ?: return null
            val y = Scan(sp.main, today, known); periods(y)
            if (y.words.any { it !in filler } || y.periods.size > 1) return null
            val p = y.periods.firstOrNull()?.second
            val e = previous.exclude; val n = l.x
            val merged = if (e.empty) n else Exclude(
                payees = n.payees.ifEmpty { e.payees }, payeeExact = if (n.payees.isNotEmpty()) false else e.payeeExact, ids = e.ids,
                categories = (e.categories + n.categories).distinct(), tags = (e.tags + n.tags).distinct(), tagExact = e.tagExact || n.tagExact,
                titles = (e.titles + n.titles).distinct(), minMinor = if (n.payees.isNotEmpty()) n.minMinor else e.minMinor, maxMinor = if (n.payees.isNotEmpty()) n.maxMinor else e.maxMinor)
            val q = if (previous.intent == Intent.Compare && p != null) previous.copy(period = p, compareTo = previousOf(p, today) ?: previous.compareTo, exclude = merged)
                else previous.copy(period = p ?: previous.period, exclude = merged)
            return (QueryJson.decode(QueryJson.encode(q), known.categories) as? QueryJson.Ok)?.query
        }
        if (!marked && words.size > 5) return null
        if (previous.intent !in QueryJson.rowIntents && previous.intent != Intent.Balance) return null
        val x = Scan(norm, today, known)
        routines(x); ownCategories(x); periods(x); times(x); amounts(x); days(x); statement(x); modes(x); accounts(x); capturePayees(x); categories(x); bareNames(x)
        // Bare words left over may be a payee named without a preposition: "and Swiggy?"
        val left = x.words.filter { it !in filler }
        if (left.isNotEmpty()) { if (left.size <= 3 && marked && x.payees.isEmpty() && x.words.size == left.size) x.payees += left.joinToString(" ") else return null }
        val f = previous.filters
        val period = x.periods.getOrNull(0)?.second
        if (x.periods.size > 1) return null
        val changed = period != null || x.times.isNotEmpty() || x.min != null || x.max != null || x.weekdays.isNotEmpty() || x.inStatement != null || x.modes.isNotEmpty() ||
            x.account != null || x.categories.isNotEmpty() || x.payees.isNotEmpty() || x.tags.isNotEmpty() || x.routine != null
        if (!changed) return null
        if (previous.intent == Intent.Balance) return x.account?.let { previous.copy(balance = BalanceOf.Account, filters = Filters(account = it)) }
        // A new who (category, payee, tag or routine) replaces the old one; a new when or how narrows what was asked.
        val who = x.categories.isNotEmpty() || x.payees.isNotEmpty() || x.tags.isNotEmpty() || x.routine != null
        val nf = f.copy(
            categories = if (x.categories.isNotEmpty()) x.categories else if (who) emptyList() else f.categories,
            payees = if (x.payees.isNotEmpty()) x.payees else if (who) emptyList() else f.payees,
            payeeExact = if (who) false else f.payeeExact,
            tags = if (x.tags.isNotEmpty()) x.tags else if (who) emptyList() else f.tags,
            routine = x.routine ?: if (who) null else f.routine, routineExact = if (who) false else f.routineExact,
            tagExact = if (x.tags.isNotEmpty()) true else f.tagExact,
            account = x.account ?: f.account, modes = x.modes.ifEmpty { f.modes },
            minMinor = x.min ?: f.minMinor, maxMinor = x.max ?: f.maxMinor, inStatement = x.inStatement ?: f.inStatement,
            times = x.times.ifEmpty { f.times }, weekdays = x.weekdays.ifEmpty { f.weekdays },
        )
        val q = if (previous.intent == Intent.Compare && period != null) previous.copy(period = period, compareTo = previousOf(period, today) ?: previous.compareTo, filters = nf)
            else previous.copy(period = period ?: previous.period, filters = nf)
        return (QueryJson.decode(QueryJson.encode(q), x.known.categories) as? QueryJson.Ok)?.query
    }
}

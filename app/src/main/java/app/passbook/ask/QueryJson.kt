package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * [AskQuery] to and from JSON, by hand with org.json as the rest of the app does: no reflection, so the shrunk release build keeps
 * everything it needs. Decoding is strict: an unknown field, a value outside the schema or a field that means nothing for the intent
 * is an error with a plain reason, never quietly dropped, because a dropped filter is a different question with a wrong answer.
 */
object QueryJson {
    const val VERSION = 1

    sealed interface Decoded
    data class Ok(val query: AskQuery) : Decoded
    /** The model said the schema cannot express the question. */
    data class Unsupported(val reason: String) : Decoded
    data class Invalid(val errors: List<String>) : Decoded

    private val topKeys = setOf("v", "intent", "measure", "period", "compare_to", "filters", "by", "rank", "n", "sort", "limit", "per", "which", "balance", "bills", "holdings", "flow", "exclude", "unsupported")
    private val filterKeys = setOf("category", "payee", "payee_exact", "tag", "tag_exact", "account", "mode", "direction", "min", "max", "text", "statement", "time", "weekdays", "routine", "routine_exact")
    private val excludeKeys = setOf("payee", "payee_exact", "id", "category", "tag", "tag_exact", "title", "amount", "min", "max")
    private val periodKeys = setOf("named", "last_days", "last_months", "month", "fy", "year", "from", "to")
    private val days = mapOf("mon" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY)
    private fun dayKey(d: DayOfWeek) = days.entries.first { it.value == d }.key

    /** Intents that add something up, and so take a measure. */
    val measured = setOf(Intent.Total, Intent.List, Intent.Count, Intent.Top, Intent.Compare, Intent.Average, Intent.Largest, Intent.Smallest, Intent.Trend, Intent.When)
    /** Intents that work on rows, and so take a period and row filters. */
    val rowIntents = measured + Intent.Review

    // ---- encode ----

    fun encode(q: AskQuery): JSONObject {
        val o = JSONObject().put("v", VERSION).put("intent", q.intent.key)
        q.measure?.let { o.put("measure", it.key) }
        q.period?.let { o.put("period", period(it)) }
        q.compareTo?.let { o.put("compare_to", period(it)) }
        if (!q.filters.empty) o.put("filters", filters(q.filters))
        q.by?.let { o.put("by", it.key) }; q.rank?.let { o.put("rank", it.key) }; q.n?.let { o.put("n", it) }
        q.sort?.let { o.put("sort", it.key) }; q.limit?.let { o.put("limit", it) }
        q.per?.let { o.put("per", it.key) }; q.which?.let { o.put("which", it.key) }
        q.balance?.let { o.put("balance", it.key) }; q.bills?.let { o.put("bills", it.key) }
        q.holdings?.let { o.put("holdings", it.key) }; q.flow?.let { o.put("flow", it.key) }
        if (!q.exclude.empty) o.put("exclude", exclude(q.exclude))
        return o
    }

    fun period(p: Period): JSONObject = when (p) {
        is Period.Named -> JSONObject().put("named", p.name.key)
        is Period.LastDays -> JSONObject().put("last_days", p.n)
        is Period.LastMonths -> JSONObject().put("last_months", p.n)
        is Period.Month -> JSONObject().put("month", p.month.toString())
        is Period.FinancialYear -> JSONObject().put("fy", "${p.startYear}-%02d".format((p.startYear + 1) % 100))
        is Period.Year -> JSONObject().put("year", p.year)
        is Period.Range -> JSONObject().put("from", p.from.toString()).put("to", p.to.toString())
    }

    private fun filters(f: Filters): JSONObject {
        val o = JSONObject()
        if (f.categories.isNotEmpty()) o.put("category", JSONArray(f.categories))
        if (f.payees.isNotEmpty()) o.put("payee", if (f.payees.size == 1) f.payees[0] else JSONArray(f.payees))
        if (f.payeeExact) o.put("payee_exact", true)
        if (f.tags.isNotEmpty()) o.put("tag", if (f.tags.size == 1) f.tags[0] else JSONArray(f.tags))
        if (f.tagExact) o.put("tag_exact", true)
        f.account?.let { o.put("account", it) }
        if (f.modes.isNotEmpty()) o.put("mode", JSONArray(f.modes))
        f.direction?.let { o.put("direction", it.key) }
        f.minMinor?.let { o.put("min", rupees(it)) }
        f.maxMinor?.let { o.put("max", rupees(it)) }
        f.text?.let { o.put("text", it) }
        f.inStatement?.let { o.put("statement", if (it) "in" else "not_in") }
        if (f.times.isNotEmpty()) o.put("time", JSONArray(f.times.map { it.key }))
        if (f.weekdays.isNotEmpty()) o.put("weekdays", JSONArray(DayOfWeek.entries.filter { it in f.weekdays }.map(::dayKey)))
        f.routine?.let { o.put("routine", it) }
        if (f.routineExact) o.put("routine_exact", true)
        return o
    }

    private fun exclude(x: Exclude): JSONObject {
        val o = JSONObject()
        if (x.payees.isNotEmpty()) o.put("payee", if (x.payees.size == 1) x.payees[0] else JSONArray(x.payees))
        if (x.payeeExact) o.put("payee_exact", true)
        if (x.ids.isNotEmpty()) o.put("id", JSONArray(x.ids))
        if (x.categories.isNotEmpty()) o.put("category", JSONArray(x.categories))
        if (x.tags.isNotEmpty()) o.put("tag", if (x.tags.size == 1) x.tags[0] else JSONArray(x.tags))
        if (x.tagExact) o.put("tag_exact", true)
        if (x.titles.isNotEmpty()) o.put("title", if (x.titles.size == 1) x.titles[0] else JSONArray(x.titles))
        if (x.minMinor != null && x.minMinor == x.maxMinor) o.put("amount", rupees(x.minMinor))
        else { x.minMinor?.let { o.put("min", rupees(it)) }; x.maxMinor?.let { o.put("max", rupees(it)) } }
        return o
    }

    /** Paise as rupees for JSON: whole rupees as a whole number, otherwise with its paise. */
    private fun rupees(minor: Long): Any = if (minor % 100 == 0L) minor / 100 else BigDecimal(minor).movePointLeft(2)

    // ---- decode ----

    /** Decodes text that should be one JSON object; anything else is [Invalid]. */
    /**
     * [own]: category names allowed beside the built-in ones: the owner's own, when the rules parser read them on the phone, or the
     * CATEGORY_n placeholders a model was given for them. A model is never told the owner's names, so it can only ever return a placeholder.
     */
    fun decode(text: String, own: Collection<String> = emptyList()): Decoded {
        val o = try { JSONObject(text) } catch (e: Exception) { return Invalid(listOf("not a JSON object")) }
        return decode(o, own)
    }

    fun decode(o: JSONObject, own: Collection<String> = emptyList()): Decoded {
        val e = mutableListOf<String>()
        for (k in o.keys()) if (k !in topKeys) e += "unknown field \"$k\""
        when {
            !o.has("v") -> e += "v: missing (must be $VERSION)"
            o.opt("v") != VERSION && o.optString("v") != "$VERSION" -> e += "v: must be $VERSION"
        }
        if (o.has("unsupported")) {
            val why = o.optString("unsupported").trim()
            return if (e.isEmpty()) Unsupported(why.ifEmpty { "not something the schema can express" }.take(200)) else Invalid(e)
        }
        val intent = o.optString("intent").let { Intent.of(it) }
        if (intent == null) { e += if (o.has("intent")) "intent: \"${o.optString("intent")}\" is not one of ${Intent.entries.joinToString { it.key }}" else "intent: missing"; return Invalid(e) }

        fun <T> enumField(key: String, parse: (String) -> T?, allowed: Collection<String>, okFor: Set<Intent>): T? {
            if (!o.has(key) || o.isNull(key)) return null
            val raw = o.optString(key)
            val v = parse(raw)
            if (v == null) { e += "$key: \"$raw\" is not one of ${allowed.joinToString()}"; return null }
            if (intent !in okFor) e += "$key: not used with intent ${intent.key}"
            return v
        }
        fun intField(key: String, range: IntRange, okFor: Set<Intent>): Int? {
            if (!o.has(key) || o.isNull(key)) return null
            val v = o.opt(key)
            val n = (v as? Number)?.takeIf { it.toDouble() == it.toInt().toDouble() }?.toInt() ?: (v as? String)?.toIntOrNull()
            if (n == null || n !in range) { e += "$key: must be a whole number from ${range.first} to ${range.last}"; return null }
            if (intent !in okFor) e += "$key: not used with intent ${intent.key}"
            return n
        }

        val measure = enumField("measure", Measure::of, Measure.entries.map { it.key }, measured)
        val by = enumField("by", GroupBy::of, GroupBy.entries.map { it.key }, setOf(Intent.Top))
        val rank = enumField("rank", Rank::of, Rank.entries.map { it.key }, setOf(Intent.Top))
        val n = intField("n", 1..50, setOf(Intent.Top, Intent.Largest, Intent.Smallest))
        val sort = enumField("sort", Sort::of, Sort.entries.map { it.key }, setOf(Intent.List))
        val limit = intField("limit", 1..500, setOf(Intent.List))
        val per = enumField("per", Per::of, Per.entries.map { it.key }, setOf(Intent.Average))
        val which = enumField("which", Which::of, Which.entries.map { it.key }, setOf(Intent.When))
        val balance = enumField("balance", BalanceOf::of, BalanceOf.entries.map { it.key }, setOf(Intent.Balance))
        val bills = enumField("bills", BillsShow::of, BillsShow.entries.map { it.key }, setOf(Intent.Bills))
        val holdings = enumField("holdings", HoldingsShow::of, HoldingsShow.entries.map { it.key }, setOf(Intent.Holdings))
        val flow = enumField("flow", Flow::of, Flow.entries.map { it.key }, setOf(Intent.Recurring))

        val period = if (o.has("period") && !o.isNull("period")) parsePeriod(o.opt("period"), "period", e) else null
        if (period != null && intent !in rowIntents) e += "period: not used with intent ${intent.key}"
        val compareTo = if (o.has("compare_to") && !o.isNull("compare_to")) parsePeriod(o.opt("compare_to"), "compare_to", e) else null
        if (intent == Intent.Compare && !o.has("compare_to")) e += "compare_to: needed to compare"
        if (o.has("compare_to") && intent != Intent.Compare) e += "compare_to: only used with intent compare"
        if (intent == Intent.Top && by == null && !o.has("by")) e += "by: needed for top (payees, categories or tags)"

        val filters = if (o.has("filters") && !o.isNull("filters")) parseFilters(o.opt("filters"), e, own) else Filters()
        if (!filters.empty && intent !in rowIntents && !(intent == Intent.Balance && filters.copy(account = null).empty) &&
            !(intent == Intent.Bills && filters.copy(payees = emptyList(), payeeExact = false).empty)) e += "filters: not used with intent ${intent.key}"
        if (intent == Intent.When && filters.payees.isEmpty() && filters.tags.isEmpty() && filters.categories.isEmpty() && filters.text == null && filters.routine == null) e += "filters: when needs a payee, tag, category, routine or text"
        if (balance == BalanceOf.Account && filters.account == null) e += "filters.account: needed for balance of an account"
        if (measure == Measure.Exchange && (filters.payees.isEmpty() || intent !in setOf(Intent.Total, Intent.List))) e += "measure exchange: only with intent total or list, and needs filters.payee"

        val exclude = if (o.has("exclude") && !o.isNull("exclude")) parseExclude(o.opt("exclude"), e, own) else Exclude()
        if (!exclude.empty && intent !in rowIntents) e += "exclude: not used with intent ${intent.key}"

        if (e.isNotEmpty()) return Invalid(e)
        return Ok(AskQuery(intent, measure, period, compareTo, filters, by, rank, n, sort, limit, per, which, balance, bills, holdings, flow, exclude))
    }

    private fun parsePeriod(v: Any?, field: String, e: MutableList<String>): Period? {
        val o = v as? JSONObject ?: run { e += "$field: must be an object such as {\"named\":\"this_month\"}"; return null }
        val keys = o.keys().asSequence().toList()
        keys.filter { it !in periodKeys }.forEach { e += "$field: unknown field \"$it\"" }
        val known = keys.filter { it in periodKeys }
        val range = "from" in known || "to" in known
        val kinds = known.filter { it != "from" && it != "to" }.size + (if (range) 1 else 0)
        if (kinds != 1) { e += "$field: give exactly one of named, last_days, last_months, month, fy, year, or from and to"; return null }
        return try {
            when {
                o.has("named") -> NamedPeriod.of(o.getString("named")).let { if (it == null) { e += "$field.named: \"${o.getString("named")}\" is not one of ${NamedPeriod.entries.joinToString { n -> n.key }}"; null } else Period.Named(it) }
                o.has("last_days") -> whole(o.get("last_days"))?.takeIf { it in 1..3660 }?.let { Period.LastDays(it) } ?: run { e += "$field.last_days: must be 1 to 3660"; null }
                o.has("last_months") -> whole(o.get("last_months"))?.takeIf { it in 1..120 }?.let { Period.LastMonths(it) } ?: run { e += "$field.last_months: must be 1 to 120"; null }
                o.has("month") -> runCatching { YearMonth.parse(o.getString("month")) }.getOrNull()?.takeIf { it.year in 1990..2100 }?.let { Period.Month(it) } ?: run { e += "$field.month: must be YYYY-MM"; null }
                o.has("fy") -> fy(o.get("fy"))?.let { Period.FinancialYear(it) } ?: run { e += "$field.fy: must be like \"2025-26\""; null }
                o.has("year") -> whole(o.get("year"))?.takeIf { it in 1990..2100 }?.let { Period.Year(it) } ?: run { e += "$field.year: must be a year such as 2026"; null }
                else -> {
                    val from = runCatching { LocalDate.parse(o.getString("from")) }.getOrNull()
                    val to = runCatching { LocalDate.parse(o.getString("to")) }.getOrNull()
                    if (from == null || to == null) { e += "$field: from and to must both be dates, YYYY-MM-DD"; null }
                    else if (to.isBefore(from)) { e += "$field: to is before from"; null }
                    else Period.Range(from, to)
                }
            }
        } catch (x: Exception) { e += "$field: unreadable"; null }
    }

    private fun whole(v: Any?): Int? = (v as? Number)?.takeIf { it.toDouble() == it.toInt().toDouble() }?.toInt() ?: (v as? String)?.toIntOrNull()

    /** "2025-26", "2025-2026" or 2025: the year that starts on 1 April 2025. */
    private fun fy(v: Any?): Int? {
        if (v is Number) return whole(v)?.takeIf { it in 1990..2100 }
        val m = Regex("^(\\d{4})\\s*[-/]\\s*(\\d{2}|\\d{4})$").find(v.toString().trim()) ?: return null
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
        val ok = if (b < 100) b == (a + 1) % 100 else b == a + 1
        return a.takeIf { ok && it in 1990..2100 }
    }

    private fun strings(v: Any?): List<String>? = when (v) {
        is String -> listOf(v)
        is JSONArray -> (0 until v.length()).map { v.opt(it) as? String ?: return null }
        else -> null
    }

    private fun parseFilters(v: Any?, e: MutableList<String>, own: Collection<String> = emptyList()): Filters {
        val o = v as? JSONObject ?: run { e += "filters: must be an object"; return Filters() }
        for (k in o.keys()) if (k !in filterKeys) e += "filters: unknown field \"$k\""
        fun list(key: String): List<String> {
            if (!o.has(key) || o.isNull(key)) return emptyList()
            val s = strings(o.opt(key)) ?: run { e += "filters.$key: must be text or a list of text"; return emptyList() }
            val clean = s.map { it.trim() }.filter { it.isNotEmpty() }
            if (clean.any { it.length > 60 }) e += "filters.$key: too long"
            if (clean.size > 8) e += "filters.$key: at most 8"
            return clean
        }
        fun bool(key: String): Boolean = if (!o.has(key) || o.isNull(key)) false else (o.opt(key) as? Boolean ?: run { e += "filters.$key: must be true or false"; false })
        fun amount(key: String): Long? {
            if (!o.has(key) || o.isNull(key)) return null
            val raw = o.opt(key)
            val d = when (raw) { is Number -> BigDecimal(raw.toString()); is String -> raw.replace(",", "").trim().toBigDecimalOrNull(); else -> null }
            if (d == null || d.signum() < 0 || d.scale() > 2 && d.stripTrailingZeros().scale() > 2 || d > BigDecimal(1_000_000_000)) { e += "filters.$key: must be rupees, 0 or more"; return null }
            return d.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        }

        val categories = list("category").mapNotNull { c -> Vocab.category(c) ?: own.firstOrNull { it.equals(c.trim(), ignoreCase = true) } ?: run { e += "filters.category: \"$c\" is not one of ${Vocab.categories.joinToString()}"; null } }
        val modes = list("mode").mapNotNull { m -> Vocab.mode(m) ?: run { e += "filters.mode: \"$m\" is not one of ${Vocab.modes.joinToString()}"; null } }
        val direction = if (o.has("direction") && !o.isNull("direction")) Direction.of(o.optString("direction")) ?: run { e += "filters.direction: must be in or out"; null } else null
        val min = amount("min"); val max = amount("max")
        if (min != null && max != null && max < min) e += "filters: max is below min"
        val text = if (o.has("text") && !o.isNull("text")) o.optString("text").trim().takeIf { it.isNotEmpty() }?.also { if (it.length > 60) e += "filters.text: too long" } else null
        val account = if (o.has("account") && !o.isNull("account")) o.optString("account").trim().takeIf { it.isNotEmpty() }?.also { if (it.length > 40) e += "filters.account: too long" } else null
        val statement = if (o.has("statement") && !o.isNull("statement")) when (o.optString("statement")) { "in" -> true; "not_in" -> false; else -> { e += "filters.statement: must be in or not_in"; null } } else null
        val routine = if (o.has("routine") && !o.isNull("routine")) (o.opt("routine") as? String)?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 60) e += "filters.routine: too long" }
            ?: run { e += "filters.routine: must be one routine's name as text"; null } else null
        val times = list("time").mapNotNull { t -> window(t) ?: run { e += "filters.time: \"$t\" must be HH:MM-HH:MM"; null } }
        val weekdays = list("weekdays").flatMap { d ->
            when (val k = d.lowercase().take(3)) {
                "wee" -> if (d.lowercase().startsWith("weekend")) listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) else DayOfWeek.entries.take(5)
                else -> days[k]?.let { listOf(it) } ?: run { e += "filters.weekdays: \"$d\" is not a day (mon to sun)"; emptyList() }
            }
        }.toSet()
        return Filters(categories.distinct(), list("payee"), bool("payee_exact"), list("tag"), bool("tag_exact"), account, modes.distinct(), direction, min, max, text, statement, times, weekdays,
            routine, bool("routine_exact"))
    }

    /** Paise from rupees written as a number or text ("1,000"); null and an error when it is not rupees, 0 or more. */
    private fun money(raw: Any?, field: String, e: MutableList<String>): Long? {
        val d = when (raw) { is Number -> BigDecimal(raw.toString()); is String -> raw.replace(",", "").trim().toBigDecimalOrNull(); else -> null }
        if (d == null || d.signum() < 0 || d.scale() > 2 && d.stripTrailingZeros().scale() > 2 || d > BigDecimal(1_000_000_000)) { e += "$field: must be rupees, 0 or more"; return null }
        return d.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    /** `exclude`: what is left out ([Exclude]). Strict as the filters are: an unknown part, a name outside the schema or an amount with no payee is an error. */
    private fun parseExclude(v: Any?, e: MutableList<String>, own: Collection<String>): Exclude {
        val o = v as? JSONObject ?: run { e += "exclude: must be an object such as {\"payee\":\"Ravi\",\"amount\":5000}"; return Exclude() }
        for (k in o.keys()) if (k !in excludeKeys) e += "exclude: unknown field \"$k\""
        fun list(key: String): List<String> {
            if (!o.has(key) || o.isNull(key)) return emptyList()
            val s = strings(o.opt(key)) ?: run { e += "exclude.$key: must be text or a list of text"; return emptyList() }
            val clean = s.map { it.trim() }.filter { it.isNotEmpty() }
            if (clean.any { it.length > 60 }) e += "exclude.$key: too long"
            if (clean.size > 8) e += "exclude.$key: at most 8"
            return clean
        }
        fun bool(key: String): Boolean = if (!o.has(key) || o.isNull(key)) false else (o.opt(key) as? Boolean ?: run { e += "exclude.$key: must be true or false"; false })
        val ids = if (!o.has("id") || o.isNull("id")) emptyList() else {
            val raw = o.opt("id").let { if (it is JSONArray) (0 until it.length()).map { i -> it.opt(i) } else listOf(it) }
            val parsed = raw.map { x -> (x as? Number)?.takeIf { it.toDouble() == it.toLong().toDouble() }?.toLong() ?: (x as? String)?.trim()?.toLongOrNull() }
            if (parsed.any { it == null || it <= 0 }) { e += "exclude.id: must be transaction ids from a result, whole numbers"; emptyList() }
            else if (parsed.size > 50) { e += "exclude.id: at most 50"; emptyList() } else parsed.filterNotNull().distinct()
        }
        val categories = list("category").mapNotNull { c -> Vocab.category(c) ?: own.firstOrNull { it.equals(c.trim(), ignoreCase = true) } ?: run { e += "exclude.category: \"$c\" is not one of ${Vocab.categories.joinToString()}"; null } }
        val payees = list("payee")
        val amount = if (o.has("amount") && !o.isNull("amount")) money(o.opt("amount"), "exclude.amount", e) else null
        val min = if (o.has("min") && !o.isNull("min")) money(o.opt("min"), "exclude.min", e) else null
        val max = if (o.has("max") && !o.isNull("max")) money(o.opt("max"), "exclude.max", e) else null
        if (o.has("amount") && (o.has("min") || o.has("max"))) e += "exclude: give amount or min and max, not both"
        if (min != null && max != null && max < min) e += "exclude: max is below min"
        val sized = o.has("amount") || o.has("min") || o.has("max")
        if (sized && payees.isEmpty()) e += "exclude: an amount narrows a payee, so it needs exclude.payee"
        val x = Exclude(payees, bool("payee_exact"), ids, categories.distinct(), list("tag"), bool("tag_exact"), list("title"), amount ?: min, amount ?: max)
        if (x.payees.isEmpty() && x.ids.isEmpty() && x.categories.isEmpty() && x.tags.isEmpty() && x.titles.isEmpty() && !sized && e.none { it.startsWith("exclude") })
            e += "exclude: name at least one payee, id, category, tag or title to leave out"
        return x
    }

    private val hhmm = Regex("^(\\d{1,2}):(\\d{2})\\s*-\\s*(\\d{1,2}):(\\d{2})$")
    fun window(s: String): TimeWindow? {
        val m = hhmm.find(s.trim()) ?: return null
        val (a, b, c, d) = m.destructured
        return runCatching { TimeWindow(LocalTime.of(a.toInt(), b.toInt()), LocalTime.of(c.toInt(), d.toInt())) }.getOrNull()?.takeIf { it.from != it.to }
    }
}

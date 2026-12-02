package app.passbook.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs

/**
 * Routines: rules the owner writes for payments that share a pattern but not a payee. "I pay a different driver every weekday
 * around 11 and around 7:30, ₹100–150 each": no payee rule can catch those, a routine can. Everything here is pure, so each rule
 * is tested on its own; [RoutineBook] reads and writes the ledger and the owner's settings.
 *
 * Precedence, from the strongest: the owner's own choice (a one-off or a payee rule, `categorySource = "you"`); then a routine;
 * then everything automatic (the merchant table, the readers' votes, the payee judge). A routine never touches what the money
 * itself settled (own transfers, card payments, fund purchases, cash from a machine, refunds), a row kept for the owner to check,
 * a row typed in by hand, or a row the statements prove never moved money.
 */
object Routines {
    /** Where a routine files a payment: kept as the row's category source, and said as "By your routine: <name>". */
    const val SOURCE = "routine"
    val WEEKDAYS: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    /** How far outside a window a payment can fall and still be shown as a near miss. */
    const val NEAR_MINUTES = 15
    /** Category sources a routine never overrides: the owner's word, the money's own word, refunds, and doubts left for the owner. */
    val UNTOUCHABLE = setOf("you", "transfer", "match", "rule", "refund", "check")

    /** A time of day, [from] to [to] in minutes after midnight, both ends inclusive. [from] after [to] runs across midnight. */
    data class Window(val from: Int, val to: Int) {
        fun has(minute: Int): Boolean = if (from <= to) minute in from..to else minute >= from || minute <= to
        /** How many whole minutes it covers. */
        val minutes: Int get() = (if (from <= to) to - from else 1440 - from + to) + 1
        val range: String get() = "${hhmm(from)}–${hhmm(to)}"
        val label: String get() = "${partOfDay(from)} $range"
        companion object {
            fun of(h1: Int, m1: Int, h2: Int, m2: Int) = Window(h1 * 60 + m1, h2 * 60 + m2)
        }
    }

    /**
     * [account] is "name|masked", or null for any account. [mode] is the bank's word (UPI, CARD, IMPS…), or null for any.
     * Amounts are paise, compared without their sign. [createdAt] breaks a tie between two equally specific routines: the older wins.
     */
    data class Routine(
        val id: Long, val name: String, val categoryId: Long, val minMinor: Long, val maxMinor: Long, val windows: List<Window>,
        val days: Set<DayOfWeek> = WEEKDAYS, val outgoing: Boolean = true, val mode: String? = "UPI", val account: String? = null,
        val peopleOnly: Boolean = true, val createdAt: Long = 0,
    )

    /**
     * What a routine is matched against, for one transaction. [shop]: the merchant table or its chains know the payee, or it is a
     * payment app, fund house or card bill. [ownerRule]: the owner has a rule for this payee. [timeKnown]: see [timeKnown].
     */
    data class Facts(
        val id: Long, val amountMinor: Long, val postedAt: Long, val timeKnown: Boolean, val mode: String, val account: String, val payee: String?,
        val shop: Boolean, val ownerRule: Boolean, val categoryId: Long?, val categorySource: String?, val categoryKind: String?, val excluded: Boolean,
    )

    /** Why a routine does not take a payment. */
    enum class Miss { Untouchable, Direction, Amount, Mode, Account, Day, Shop, TimeUnknown, Time }

    /** What a payment was before a routine filed it, and which routine did: kept so deleting the routine puts it back. */
    data class Prior(val routineId: Long, val categoryId: Long?, val source: String?)

    /** Everything that stops [r] taking [f]; empty means it matches. An untouchable row reports nothing else. */
    fun check(r: Routine, f: Facts, zone: ZoneId = MoneyTime.zone): List<Miss> {
        if (untouchable(f)) return listOf(Miss.Untouchable)
        val out = ArrayList<Miss>(2)
        if ((f.amountMinor < 0) != r.outgoing || f.amountMinor == 0L) out += Miss.Direction
        if (abs(f.amountMinor) !in r.minMinor..r.maxMinor) out += Miss.Amount
        if (r.mode != null && !r.mode.equals(f.mode, ignoreCase = true)) out += Miss.Mode
        if (r.account != null && r.account != f.account) out += Miss.Account
        val local = Instant.ofEpochMilli(f.postedAt).atZone(zone)
        if (local.dayOfWeek !in r.days) out += Miss.Day
        if (r.peopleOnly && (f.shop || f.ownerRule)) out += Miss.Shop
        if (r.windows.isNotEmpty()) {
            if (!f.timeKnown) out += Miss.TimeUnknown
            else if (r.windows.none { it.has(local.hour * 60 + local.minute) }) out += Miss.Time
        }
        return out
    }

    fun matches(r: Routine, f: Facts, zone: ZoneId = MoneyTime.zone): Boolean = check(r, f, zone).isEmpty()

    /** A row no routine may change, whatever it says. */
    fun untouchable(f: Facts): Boolean = f.excluded || f.categorySource in UNTOUCHABLE || f.categoryKind == "transfer" || f.mode.equals("ATM", true) || Manual.isManual(f.id)

    /** The narrower amount range first, then the narrower total time, then the older routine. */
    val specificity: Comparator<Routine> = compareBy<Routine>({ it.maxMinor - it.minMinor }, { r -> if (r.windows.isEmpty()) 1441 * 8 else r.windows.sumOf { it.minutes } }, { it.createdAt }, { it.id })

    /** The routine that files [f], or null. */
    fun winner(routines: List<Routine>, f: Facts, zone: ZoneId = MoneyTime.zone): Routine? = routines.filter { matches(it, f, zone) }.minWithOrNull(specificity)

    /** Which routine files each transaction: transaction id to routine id. */
    fun plan(routines: List<Routine>, rows: List<Facts>, zone: ZoneId = MoneyTime.zone): Map<Long, Long> =
        if (routines.isEmpty()) emptyMap() else rows.mapNotNull { f -> winner(routines, f, zone)?.let { f.id to it.id } }.toMap()

    /** The minutes from [minute] to the nearest edge of any window, going round midnight; 0 inside one. */
    fun minutesOutside(windows: List<Window>, minute: Int): Int = windows.minOfOrNull { w ->
        if (w.has(minute)) 0 else minOf(circular(minute, w.from), circular(minute, w.to))
    } ?: 0

    private fun circular(a: Int, b: Int) = abs(a - b).let { minOf(it, 1440 - it) }

    /**
     * Whether a transaction's moment is the real time of the payment. An alert that prints its time gives it; an alert that prints
     * only the day is filed at the moment its email arrived when that was the same Indian day (seconds after paying, as a rule), and
     * at 12:00 noon otherwise. A row only a statement holds is always filed at noon. So: with no alert email behind it the time is
     * not known; filed at the very moment an email of its arrived it is; and the noon placeholder exactly (to the millisecond) is
     * not, since nothing stored tells it from a payment really made at 12:00:00.000.
     */
    fun timeKnown(postedAt: Long, emailArrivals: List<Long>, zone: ZoneId = MoneyTime.zone): Boolean {
        if (emailArrivals.isEmpty()) return false
        if (postedAt in emailArrivals) return true
        val t = Instant.ofEpochMilli(postedAt).atZone(zone)
        return !(t.hour == 12 && t.minute == 0 && t.second == 0 && t.nano == 0)
    }

    // ---- the preview ----

    /** What saving [r] would do: [rows] it would file, what they add up to, when, and the payments it narrowly misses and why. */
    data class Preview(val rows: List<Facts>, val totalMinor: Long, val first: Long?, val last: Long?, val nearShop: Int, val nearTime: Int, val timeUnknown: Int, val takenByOther: Int)

    /**
     * [rows] must be the ledger as the automatic categoriser left it (a row filed by a routine shown with what it had before).
     * [others] are the owner's other routines: a payment a more specific one wins is counted in [Preview.takenByOther], not filed.
     * A near miss is a payment that fails on exactly one thing: a known shop, the time unknown, or the time out by up to 15 minutes.
     */
    fun preview(r: Routine, rows: List<Facts>, others: List<Routine>, zone: ZoneId = MoneyTime.zone): Preview {
        val all = others.filter { it.id != r.id } + r
        val taken = ArrayList<Facts>(); var byOther = 0; var shop = 0; var near = 0; var unknown = 0
        for (f in rows) {
            val misses = check(r, f, zone)
            if (misses.isEmpty()) { if (winner(all, f, zone)?.id == r.id) taken += f else byOther++; continue }
            when (misses.singleOrNull()) {
                Miss.Shop -> shop++
                Miss.TimeUnknown -> unknown++
                Miss.Time -> { val t = Instant.ofEpochMilli(f.postedAt).atZone(zone); if (minutesOutside(r.windows, t.hour * 60 + t.minute) <= NEAR_MINUTES) near++ }
                else -> {}
            }
        }
        val sorted = taken.sortedByDescending { it.postedAt }
        return Preview(sorted, sorted.sumOf { abs(it.amountMinor) }, sorted.minOfOrNull { it.postedAt }, sorted.maxOfOrNull { it.postedAt }, shop, near, unknown, byOther)
    }

    // ---- totals, for the list of routines and for questions about them ----

    data class Total(val minor: Long, val count: Int)

    /**
     * What the routine called [name] (any case) filed in [month], by the ledger's cash-flow month, as a positive amount: rows it
     * filed ([filed]) that still say so, and that count. A row the owner has since filed themselves is theirs, not the routine's.
     */
    fun totalFor(name: String, routines: List<Routine>, filed: Map<Long, Prior>, rows: List<TxnRow>, month: YearMonth): Total {
        val ids = routines.filter { it.name.trim().equals(name.trim(), ignoreCase = true) }.map { it.id }.toSet()
        if (ids.isEmpty()) return Total(0, 0)
        val key = month.toString()
        val mine = rows.filter { !it.excluded && it.categorySource == SOURCE && it.cashflowMonth == key && filed[it.id]?.routineId in ids }
        return Total(abs(mine.sumOf { it.amountMinor }), mine.size)
    }

    /**
     * The rows each routine filed that still say so, by the routine's name as the owner wrote it (two routines of the same name, in any
     * case, are one): what a question naming a routine counts, the same rows [totalFor] adds up.
     */
    fun filedIds(routines: List<Routine>, filed: Map<Long, Prior>, rows: List<TxnRow>): Map<String, Set<Long>> {
        val names = LinkedHashMap<String, String>()
        routines.forEach { r -> names.getOrPut(r.name.trim().lowercase()) { r.name.trim() } }
        val nameOf = routines.associate { it.id to names.getValue(it.name.trim().lowercase()) }
        val out = names.values.associateWith { mutableSetOf<Long>() }
        rows.forEach { t -> if (!t.excluded && t.categorySource == SOURCE) filed[t.id]?.routineId?.let(nameOf::get)?.let { out.getValue(it) += t.id } }
        return out.filterKeys { it.isNotEmpty() }
    }

    // ---- making one ----

    /**
     * A routine started from one payment: its amount less and more a fifth, out to whole ₹10s; an hour around its time (the middle
     * to the nearest five minutes); Monday to Friday; its mode; any account. The owner names it and can change all of it.
     */
    fun fromPayment(amountMinor: Long, postedAt: Long, mode: String, categoryId: Long, now: Long, name: String = "", zone: ZoneId = MoneyTime.zone): Routine {
        val a = abs(amountMinor)
        val min = a * 8 / 10_000 * 1000            // four fifths, down to whole ₹10
        val max = (a * 12 + 9_999) / 10_000 * 1000   // six fifths, up to whole ₹10
        val t = Instant.ofEpochMilli(postedAt).atZone(zone)
        val mid = ((t.hour * 60 + t.minute + 2) / 5 * 5) % 1440
        val w = Window(Math.floorMod(mid - 30, 1440), Math.floorMod(mid + 30, 1440))
        return Routine(0, name, categoryId, min, maxOf(max, min), listOf(w), WEEKDAYS, amountMinor < 0, mode.takeIf { it.isNotBlank() && it != "OTHER" }, null, true, now)
    }

    /** A time of day as typed: "10:30", "1930", "7:30 pm", "7pm", "12 am". Minutes after midnight, or null. */
    fun parseTime(text: String): Int? {
        val m = Regex("^\\s*(\\d{1,2})(?::?(\\d{2}))?\\s*([ap]\\.?m\\.?)?\\s*$", RegexOption.IGNORE_CASE).find(text) ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        val half = m.groupValues[3].lowercase().replace(".", "")
        if (min > 59) return null
        if (half.isNotEmpty()) { if (h !in 1..12) return null; h = (h % 12) + if (half == "pm") 12 else 0 }
        if (h > 23) return null
        return h * 60 + min
    }

    // ---- in words ----

    /** The Profile row's value: "No routines", "1 routine · ₹370 this month". */
    fun summary(count: Int, thisMonthMinor: Long): String = when (count) {
        0 -> "None yet"
        else -> "$count routine${if (count == 1) "" else "s"}" + if (thisMonthMinor > 0) " · " + app.passbook.ui.Money.plain(thisMonthMinor) + " this month" else ""
    }

    /** "Mon–Fri", "Every day", "Weekends", "Mon, Wed, Fri". */
    fun daysText(days: Set<DayOfWeek>): String = when {
        days.size == 7 -> "Every day"
        days == WEEKDAYS -> "Mon–Fri"
        days == setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "Weekends"
        days.isEmpty() -> "No days"
        else -> days.sorted().joinToString(", ") { it.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH) }
    }

    /** What a routine catches, in one line: "₹100–₹150 · 10:30–11:30, 19:00–20:00 · Mon–Fri · UPI · people only". */
    fun describe(r: Routine): String = listOfNotNull(
        app.passbook.ui.Money.plain(r.minMinor, r.minMinor % 100 != 0L) + "–" + app.passbook.ui.Money.plain(r.maxMinor, r.maxMinor % 100 != 0L),
        if (r.windows.isEmpty()) "any time" else r.windows.joinToString(", ") { it.range },
        daysText(r.days), r.mode ?: "any way", r.account?.let { a -> a.substringBefore('|') + " ··" + a.substringAfter('|').takeLast(4) },
        if (r.peopleOnly) "people only" else null, if (r.outgoing) null else "money in",
    ).joinToString(" · ")

    fun hhmm(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)
    fun partOfDay(minute: Int): String = when (minute) { in 240 until 720 -> "Morning"; in 720 until 1020 -> "Afternoon"; in 1020 until 1260 -> "Evening"; else -> "Night" }

    // ---- kept as text ----

    fun encode(r: Routine): String = org.json.JSONObject().apply {
        put("id", r.id); put("name", r.name); put("category", r.categoryId); put("min", r.minMinor); put("max", r.maxMinor)
        put("windows", org.json.JSONArray().apply { r.windows.forEach { put(org.json.JSONArray().put(it.from).put(it.to)) } })
        put("days", org.json.JSONArray().apply { r.days.sorted().forEach { put(it.value) } })
        put("out", r.outgoing); put("mode", r.mode ?: ""); put("account", r.account ?: ""); put("people", r.peopleOnly); put("created", r.createdAt)
    }.toString()

    fun decode(text: String): Routine? = runCatching {
        val o = org.json.JSONObject(text)
        val ws = o.getJSONArray("windows"); val ds = o.getJSONArray("days")
        Routine(o.getLong("id"), o.getString("name"), o.getLong("category"), o.getLong("min"), o.getLong("max"),
            (0 until ws.length()).map { ws.getJSONArray(it).let { p -> Window(p.getInt(0), p.getInt(1)) } },
            (0 until ds.length()).map { DayOfWeek.of(ds.getInt(it)) }.toSet(), o.getBoolean("out"), o.getString("mode").ifEmpty { null },
            o.getString("account").ifEmpty { null }, o.getBoolean("people"), o.getLong("created"))
    }.getOrNull()

    fun encodeFiled(filed: Map<Long, Prior>): String = org.json.JSONObject().apply {
        filed.forEach { (id, p) -> put(id.toString(), org.json.JSONArray().put(p.routineId).put(p.categoryId ?: org.json.JSONObject.NULL).put(p.source ?: org.json.JSONObject.NULL)) }
    }.toString()

    fun decodeFiled(text: String?): Map<Long, Prior> = runCatching {
        val o = org.json.JSONObject(text ?: return emptyMap())
        o.keys().asSequence().associate { k -> val a = o.getJSONArray(k); k.toLong() to Prior(a.getLong(0), if (a.isNull(1)) null else a.getLong(1), if (a.isNull(2)) null else a.getString(2)) }
    }.getOrDefault(emptyMap())
}

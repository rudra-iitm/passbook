package app.passbook.ask

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * The one thing a question about the owner's money becomes before anything is counted: a structured query from a fixed schema.
 * A model's only job is to produce one of these (as JSON, [QueryJson]); the rules parser builds them directly. The app then runs it
 * on the phone ([Executor]) with the same definitions the screens use. Nothing here holds or names a figure from the ledger.
 *
 * Version 1. A field that changes meaning raises [QueryJson.VERSION]; an old version is refused, never guessed at. A field added
 * beside the others (routine, subcategories, exclude) leaves every query written before it meaning what it did, so it stays version 1;
 * a reader that does not know the field refuses it as unknown rather than dropping it.
 */
enum class Intent(val key: String) {
    Total("total"), List("list"), Count("count"), Top("top"), Compare("compare"), Average("average"), Largest("largest"), Smallest("smallest"),
    Trend("trend"), Balance("balance"), Bills("bills"), Holdings("holdings"), Review("review"), Coverage("coverage"), When("when"), Recurring("recurring");
    companion object { fun of(key: String): Intent? = entries.firstOrNull { it.key == key } }
}

/** What is added up. Each has exactly one definition, shared with the screens ([Measures]). */
enum class Measure(val key: String) {
    Spending("spending"), Income("income"), Invested("invested"), Refunds("refunds"), Net("net"),
    /**
     * Money out as Home and the cash-flow page have it ([app.passbook.data.CashFlow.outMinor]): every payment that counts towards
     * cash flow, less the refunds matched to them, never below nothing. Usually the same figure as [Spending], but not the same
     * rule: spending is netted category by category and leaves out a payment filed under an income category; money out does neither.
     */
    MoneyOut("money_out"),
    /** Money both ways with one payee: what went to them and what came from them, and the difference. Needs a payee. */
    Exchange("exchange");
    companion object { fun of(key: String): Measure? = entries.firstOrNull { it.key == key } }
}

/** [Subcategory]: the subcategories of the category the filters name, and that category's own payments, as its page splits it. */
enum class GroupBy(val key: String) { Payee("payees"), Category("categories"), Tag("tags"), Subcategory("subcategories"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Rank(val key: String) { Total("total"), Count("count"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Per(val key: String) { Day("day"), Week("week"), Month("month"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Sort(val key: String) { Newest("newest"), Oldest("oldest"), Largest("largest"), Smallest("smallest"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Which(val key: String) { First("first"), Last("last"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class BalanceOf(val key: String) { All("all"), NetWorth("net_worth"), CardOwed("card_owed"), Account("account"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class BillsShow(val key: String) { Next("next"), Paid("paid"), Overdue("overdue"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class HoldingsShow(val key: String) { Value("value"), ByFund("by_fund"), Gain("gain"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Flow(val key: String) { Out("out"), In("in"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }
enum class Direction(val key: String) { In("in"), Out("out"); companion object { fun of(k: String) = entries.firstOrNull { it.key == k } } }

/** Named stretches of time, all in Indian time ([app.passbook.data.MoneyTime]). A week starts on Monday; a financial year on 1 April. */
enum class NamedPeriod(val key: String) {
    Today("today"), Yesterday("yesterday"), ThisWeek("this_week"), LastWeek("last_week"), ThisMonth("this_month"), LastMonth("last_month"),
    ThisYear("this_year"), LastYear("last_year"), ThisFy("this_fy"), LastFy("last_fy"), All("all");
    companion object { fun of(k: String) = entries.firstOrNull { it.key == k } }
}

sealed interface Period {
    data class Named(val name: NamedPeriod) : Period
    /** The last [n] days, today included. */
    data class LastDays(val n: Int) : Period
    /** This month and the [n] − 1 before it, as the Transactions filter's "3 months" counts. */
    data class LastMonths(val n: Int) : Period
    data class Month(val month: YearMonth) : Period
    /** The Indian financial year that starts on 1 April [startYear]: "FY 2025-26" is 2025. */
    data class FinancialYear(val startYear: Int) : Period
    data class Year(val year: Int) : Period
    data class Range(val from: LocalDate, val to: LocalDate) : Period
}

/** A stretch of the day, in Indian time. [from] after [to] runs over midnight. Both ends are included. */
data class TimeWindow(val from: LocalTime, val to: LocalTime) {
    fun holds(t: LocalTime): Boolean = if (!from.isAfter(to)) !t.isBefore(from) && !t.isAfter(to) else !t.isBefore(from) || !t.isAfter(to)
    val key: String get() = "%02d:%02d-%02d:%02d".format(from.hour, from.minute, to.hour, to.minute)
}

/**
 * What narrows the rows. Payees, tags and accounts are words from the question, matched on the phone against the ledger
 * ([Resolver]); [payeeExact] / [tagExact] mean each word is already one exact payee key or tag, as picked from a clarifying chip.
 * Amounts are positive paise and compare with the size of a row, either way.
 */
data class Filters(
    val categories: List<String> = emptyList(),
    val payees: List<String> = emptyList(), val payeeExact: Boolean = false,
    val tags: List<String> = emptyList(), val tagExact: Boolean = false,
    /** "bank", "card", or a fragment of an account's name or its last digits. */
    val account: String? = null,
    val modes: List<String> = emptyList(),
    val direction: Direction? = null,
    val minMinor: Long? = null, val maxMinor: Long? = null,
    val text: String? = null,
    /** True: only rows a bank statement holds; false: only rows no statement holds yet. */
    val inStatement: Boolean? = null,
    val times: List<TimeWindow> = emptyList(),
    val weekdays: Set<DayOfWeek> = emptySet(),
    /**
     * One of the owner's routines ([app.passbook.data.Routines]), by the name they gave it: only the rows it filed. Matched on the
     * phone; [routineExact] means it was picked from a clarifying chip and is not to be asked about again. A model only ever sees a
     * placeholder for it ([Prompt]).
     */
    val routine: String? = null, val routineExact: Boolean = false,
) {
    val empty: Boolean get() = this == Filters()
}

/**
 * What a question leaves out ("except the ₹30,000 to Mammy", "excluding rent", "without Swiggy and Zomato"): taken away after the
 * period and the filters pick the rows and before anything is added up or netted, so a figure never needs a subtraction anywhere else.
 * A row is left out when it fits any part: one of [payees] (words matched on the phone, one person's spellings together; [payeeExact]
 * as for [Filters]), one of [ids], in one of [categories] (a category with its subcategories), carrying one of [tags], or titled with
 * one of [titles]. [minMinor] and [maxMinor] narrow the payees only: "30000 sent to Mammy" is Mammy's payments of exactly ₹30,000.
 * Rows marked "Not counted" stay out as always.
 */
data class Exclude(
    val payees: List<String> = emptyList(), val payeeExact: Boolean = false,
    val ids: List<Long> = emptyList(),
    val categories: List<String> = emptyList(),
    val tags: List<String> = emptyList(), val tagExact: Boolean = false,
    val titles: List<String> = emptyList(),
    val minMinor: Long? = null, val maxMinor: Long? = null,
) {
    val empty: Boolean get() = this == Exclude()
    /** An amount that narrows [payees]. */
    val sized: Boolean get() = minMinor != null || maxMinor != null
}

data class AskQuery(
    val intent: Intent,
    val measure: Measure? = null,
    val period: Period? = null,
    /** The second period of a [Intent.Compare]. */
    val compareTo: Period? = null,
    val filters: Filters = Filters(),
    val by: GroupBy? = null, val rank: Rank? = null, val n: Int? = null,
    val sort: Sort? = null, val limit: Int? = null,
    val per: Per? = null, val which: Which? = null,
    val balance: BalanceOf? = null, val bills: BillsShow? = null, val holdings: HoldingsShow? = null, val flow: Flow? = null,
    /** What is left out of the rows ([Exclude]); empty leaves nothing out. */
    val exclude: Exclude = Exclude(),
)

/** The fixed vocabulary a model may be told: category names and account kinds. Never a payee, an amount or an account number. */
object Vocab {
    /** Every category name the app files under, as [app.passbook.data.Seed] has them, plus the name for none. */
    val categories: List<String> = app.passbook.data.Seed.categories.map { it.name } + "Uncategorised"
    val accountKinds = listOf("bank", "card")
    /** How a payment was made, as the readers record it on a transaction. */
    val modes = listOf("UPI", "CARD", "ATM", "NEFT", "IMPS", "RTGS", "MANDATE", "CHEQUE", "CASH", "OTHER")

    fun category(name: String): String? = categories.firstOrNull { it.equals(name.trim(), ignoreCase = true) }
    fun mode(name: String): String? = modes.firstOrNull { it.equals(name.trim(), ignoreCase = true) }
}

package app.passbook.prices

import app.passbook.data.FundBuy
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Turns purchases and prices into values.
 *
 * Currency assumption: purchase amounts are Indian rupees stored as paise, and AMFI NAVs are Indian rupees
 * per unit, so units × NAV is rupees. Nothing is converted. Units and NAV stay exact decimals; the only
 * rounding is the final value to the nearest paisa (half up).
 *
 * Scope: units are only those bought in the emails that were read. This is not the whole holding.
 */
object Valuation {
    /**
     * A NAV dated more than this many days before today is an older price ([State.STALE]). The fund is still counted, at that price,
     * and every figure that includes it says so with the price's date: leaving it out would understate what the owner has (F13).
     */
    const val STALE_AFTER_DAYS = 4L

    enum class State { PRICED, STALE, NO_PRICE }

    data class Holding(
        val scheme: String,
        val buys: Int,
        val firstAt: Long,
        val lastAt: Long,
        val units: BigDecimal?,          // null when a purchase's units could not be read
        val investedMinor: Long,
        val state: State,
        val nav: BigDecimal?,
        val navDate: LocalDate?,
        val navAgeDays: Long?,
        val valueMinor: Long?,           // computed whenever units and a NAV exist, even if stale
        val gainMinor: Long?,
        val gainPct: BigDecimal?,        // percent, two decimals
        val reason: String?,             // why there is no usable price, in plain words
        val price: FundPrice?,
    ) {
        /** In every total: valued at today's price or at an older one. The one rule for the Investments page, Home and net worth. */
        val counted: Boolean get() = valueMinor != null && state != State.NO_PRICE
    }

    data class Portfolio(
        val holdings: List<Holding>,
        val counted: Int,
        val excluded: Int,
        val valueMinor: Long?,           // counted funds only, those at an older price included; null when none can be valued
        val investedCountedMinor: Long,  // what was paid for the counted funds, so gain compares like with like
        val investedExcludedMinor: Long,
        val gainMinor: Long?,
        val gainPct: BigDecimal?,
        val navFrom: LocalDate?,         // oldest and newest NAV date among counted funds
        val navTo: LocalDate?,
        val checkedAt: Long?,            // oldest successful fetch among counted funds
        val lastAttemptAt: Long?,
        val lastError: String?,
    ) {
        /** Counted funds valued at a price older than [STALE_AFTER_DAYS]. */
        val older: List<Holding> get() = holdings.filter { it.counted && it.state == State.STALE }
        /** The date of the oldest price in [valueMinor], when any is older than [STALE_AFTER_DAYS]. */
        val olderAsOf: LocalDate? get() = older.mapNotNull { it.navDate }.minOrNull()
    }

    /** units × NAV in paise, rounded half up once. */
    fun valueMinor(units: BigDecimal, nav: BigDecimal): Long =
        units.multiply(nav).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()

    /** Gain as a percentage of what was paid, two decimals; null when nothing was paid. */
    fun pct(gainMinor: Long, investedMinor: Long): BigDecimal? =
        if (investedMinor <= 0) null
        else BigDecimal(gainMinor).multiply(BigDecimal(100)).divide(BigDecimal(investedMinor), 2, RoundingMode.HALF_UP)

    fun holding(scheme: String, buys: List<FundBuy>, price: FundPrice?, today: LocalDate): Holding {
        val parsed = buys.map { it.units.replace(",", "").trim().toBigDecimalOrNull() }
        val units = if (parsed.any { it == null }) null else parsed.fold(BigDecimal.ZERO) { a, b -> a + b!! }
        val invested = buys.sumOf { it.amountMinor }
        val nav = price?.navText?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
        val navDate = price?.navDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val age = navDate?.let { ChronoUnit.DAYS.between(it, today) }
        val value = if (units != null && nav != null) valueMinor(units, nav) else null
        val gain = value?.let { it - invested }
        val reason = when {
            units == null -> "Units could not be read from a purchase email"
            nav != null && navDate != null -> null
            price == null -> "Prices have not been checked yet"
            price.status == FundPrice.AMBIGUOUS -> "No price source matched: more than one AMFI scheme fits this name"
            price.status == FundPrice.UNMATCHED -> "No price source matched this fund name in the AMFI list"
            price.lastError != null -> price.lastError
            else -> "Prices have not been checked yet"
        }
        val state = when {
            reason != null || age == null -> State.NO_PRICE
            age > STALE_AFTER_DAYS -> State.STALE
            else -> State.PRICED
        }
        return Holding(
            scheme, buys.size, buys.minOf { it.at }, buys.maxOf { it.at }, units, invested, state, nav, navDate, age,
            value, gain, gain?.let { pct(it, invested) }, reason, price,
        )
    }

    fun portfolio(buys: List<FundBuy>, prices: List<FundPrice>, today: LocalDate): Portfolio {
        val byScheme = prices.associateBy { it.scheme }
        val holdings = buys.groupBy { it.scheme }.map { (s, list) -> holding(s, list, byScheme[s], today) }
            .sortedWith(compareByDescending<Holding> { it.investedMinor }.thenBy { it.scheme })
        val counted = holdings.filter { it.counted }
        val value = if (counted.isEmpty()) null else counted.sumOf { it.valueMinor!! }
        val investedCounted = counted.sumOf { it.investedMinor }
        val gain = value?.let { it - investedCounted }
        val known = holdings.mapNotNull { it.price }
        val latestAttempt = known.maxByOrNull { it.lastAttemptAt ?: 0L }
        return Portfolio(
            holdings, counted.size, holdings.size - counted.size, value, investedCounted,
            holdings.filterNot { it.counted }.sumOf { it.investedMinor },
            gain, gain?.let { pct(it, investedCounted) },
            counted.mapNotNull { it.navDate }.minOrNull(), counted.mapNotNull { it.navDate }.maxOrNull(),
            counted.mapNotNull { it.price?.fetchedAt }.minOrNull(),
            latestAttempt?.lastAttemptAt, known.firstNotNullOfOrNull { it.lastError?.takeIf { e -> e != Prices.NOT_FOUND } },
        )
    }
}

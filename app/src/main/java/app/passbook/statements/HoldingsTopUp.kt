package app.passbook.statements

import app.passbook.data.FundBuy
import app.passbook.prices.Matcher
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Which fund purchases read from email are added on top of a holdings statement. A statement is a picture of the holdings on its
 * as-of day: a purchase allotted on or before that day is already inside the line for its scheme, whenever its email arrived.
 * Pure, so the decision is tested on its own.
 */
object HoldingsTopUp {
    /** When a purchase happened: the allotment day the email gives (yyyy-MM-dd, taken as midday in India), else when the email arrived. */
    fun at(day: String?, receivedAt: Long, zone: ZoneId): Long =
        day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.atTime(12, 0)?.atZone(zone)?.toInstant()?.toEpochMilli() ?: receivedAt

    /**
     * Whether two names are the same fund ([Matcher.score]). A plan or option only one name states is taken to agree, since
     * statements and emails often leave them out; where both state one, they must be the same.
     */
    fun sameFund(a: String, b: String): Boolean {
        val x = Matcher.describe(a); val y = Matcher.describe(b)
        val plan = x.plan ?: y.plan ?: Matcher.Plan.DIRECT
        val option = x.option ?: y.option ?: Matcher.Option.GROWTH
        return Matcher.score(x.copy(plan = x.plan ?: plan, option = x.option ?: option), y.copy(plan = y.plan ?: plan, option = y.option ?: option)) > 0.0
    }

    /**
     * The purchases to add on top of a statement dated [asOn] whose lines are named [held]: each order once (by its order id),
     * and only one dated after [asOn]. An earlier purchase in a scheme the statement does not hold is not added either: the
     * statement is the broker's own list on that day, and a fund missing from it was most likely sold. With no statement there
     * is nothing to add on top of. [FundBuy.at] is the purchase's day ([at]).
     */
    fun pick(buys: List<FundBuy>, asOn: LocalDate?, held: List<String>, zone: ZoneId): List<FundBuy> {
        if (asOn == null) return emptyList()
        return buys.sortedBy { it.at }.distinctBy { it.orderId }.filter { b ->
            Instant.ofEpochMilli(b.at).atZone(zone).toLocalDate().isAfter(asOn)
        }
    }
}

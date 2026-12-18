package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * A monthly instalment plan is still found when a lump sum of another amount is bought between its instalments. Before the fix the
 * lump sum broke the month-apart rhythm (gaps of 15 and 17 days) and the plan disappeared from Investments. Funds are invented.
 */
class FundKindsSipsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val flexi = "Zenith Flexi Cap Fund Direct Growth"
    private var n = 0
    private fun buy(day: String, rupees: Long) = FundBuy("G${++n}", flexi, rupees * 100, "10", "500", LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), "")

    private val plan = listOf("2026-08-05", "2026-09-07", "2026-10-05", "2026-11-05", "2026-12-07").map { buy(it, 5_000) }

    @Test fun aPlanIsFoundFromItsMonthlyPurchases() {
        assertEquals(mapOf(flexi to 5_000_00L), FundKinds.sips(plan, zone))
    }

    @Test fun aLumpSumBetweenInstalmentsDoesNotHideThePlan() {
        assertEquals(mapOf(flexi to 5_000_00L), FundKinds.sips(plan + buy("2026-11-20", 50_000), zone))
    }

    @Test fun twoPurchasesOfTheAmountAreNotYetAPlan() {
        assertEquals(emptyMap<String, Long>(), FundKinds.sips(plan.take(2) + buy("2026-10-20", 50_000), zone))
    }
}

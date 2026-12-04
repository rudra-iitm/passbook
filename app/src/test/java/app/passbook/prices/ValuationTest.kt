package app.passbook.prices

import app.passbook.data.FundBuy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

/** All names, units, NAVs and amounts are made up. */
class ValuationTest {
    private val today = LocalDate.of(2026, 11, 14)
    private fun buy(id: String, scheme: String, rupees: Long, units: String, at: Long = 1_000L) = FundBuy(id, scheme, rupees * 100, units, "0", at, "")
    private fun price(scheme: String, nav: String?, date: String?, status: String = FundPrice.OK, error: String? = null) =
        FundPrice(scheme, "1001", "x", nav, date, if (nav != null) 5_000L else null, status, 6_000L, error)

    @Test fun oneHoldingEndToEndToThePaisa() {
        // 12.345 + 7.891 = 20.236 units; 20.236 × 94.8149 = 1918.6743164 -> ₹1,918.67
        val buys = listOf(buy("a", "Zenith Flexi Cap Fund Direct Growth", 1000, "12.345", 1_000L), buy("b", "Zenith Flexi Cap Fund Direct Growth", 700, "7.891", 2_000L))
        val p = Valuation.portfolio(buys, listOf(price("Zenith Flexi Cap Fund Direct Growth", "94.8149", "2026-11-13")), today)
        val h = p.holdings.single()
        assertEquals(BigDecimal("20.236"), h.units)
        assertEquals(191_867L, h.valueMinor)
        assertEquals(170_000L, h.investedMinor)
        assertEquals(21_867L, h.gainMinor)
        assertEquals(BigDecimal("12.86"), h.gainPct)          // 21867 / 170000 = 12.8629…%
        assertEquals(Valuation.State.PRICED, h.state)
        assertEquals(191_867L, p.valueMinor); assertEquals(21_867L, p.gainMinor); assertEquals(BigDecimal("12.86"), p.gainPct)
        assertEquals(0, p.excluded); assertEquals(LocalDate.of(2026, 11, 13), p.navTo); assertEquals(5_000L, p.checkedAt)
    }

    @Test fun roundingHappensOnceAtTheEnd() {
        // Three buys of 0.333 units at NAV 10.005: per-buy rounding would give 3 × 3.33 = 9.99; the sum gives 0.999 × 10.005 = 9.994995 -> 9.99.
        // And 0.5 × 0.01 = 0.005 -> rounds half up to 0.01.
        assertEquals(999L, Valuation.valueMinor(BigDecimal("0.999"), BigDecimal("10.005")))
        assertEquals(1L, Valuation.valueMinor(BigDecimal("0.5"), BigDecimal("0.01")))
        // 1.0005 units at 3.33 bought three times: summed first = 3.0015 × 3.33 = 9.994995 -> 999 paise.
        val buys = (1..3).map { buy("o$it", "S Direct Growth", 3, "1.0005") }
        assertEquals(999L, Valuation.portfolio(buys, listOf(price("S Direct Growth", "3.33", "2026-11-13")), today).valueMinor)
    }

    @Test fun lossIsNegativeWithItsPercentage() {
        val p = Valuation.portfolio(listOf(buy("a", "S Direct Growth", 1000, "100")), listOf(price("S Direct Growth", "9.5", "2026-11-13")), today)
        assertEquals(-5_000L, p.gainMinor); assertEquals(BigDecimal("-5.00"), p.gainPct)
    }

    @Test fun staleFundsAreCountedAtTheirOldPriceAndUnpricedOnesLeftOut() {
        val buys = listOf(buy("a", "Fresh Direct Growth", 1000, "10"), buy("b", "Old Direct Growth", 500, "10"), buy("c", "Unknown Direct Growth", 300, "10"), buy("d", "Never Direct Growth", 200, "1"))
        val prices = listOf(
            price("Fresh Direct Growth", "120", "2026-11-10"),      // 4 days old: still current
            price("Old Direct Growth", "60", "2026-11-09"),         // 5 days old: stale
            price("Unknown Direct Growth", null, null, FundPrice.UNMATCHED),
        )
        val p = Valuation.portfolio(buys, prices, today)
        // The old price is counted, at that price, and said to be (F13): leaving it out would understate what is held.
        assertEquals(180_000L, p.valueMinor); assertEquals(150_000L, p.investedCountedMinor); assertEquals(30_000L, p.gainMinor)
        assertEquals(2, p.counted); assertEquals(2, p.excluded); assertEquals(50_000L, p.investedExcludedMinor)
        assertEquals(listOf("Old Direct Growth"), p.older.map { it.scheme }); assertEquals(LocalDate.of(2026, 11, 9), p.olderAsOf)
        val by = p.holdings.associateBy { it.scheme }
        assertEquals(Valuation.State.STALE, by.getValue("Old Direct Growth").state)
        assertEquals(5L, by.getValue("Old Direct Growth").navAgeDays)
        assertEquals(60_000L, by.getValue("Old Direct Growth").valueMinor)
        assertEquals(Valuation.State.NO_PRICE, by.getValue("Unknown Direct Growth").state)
        assertEquals("No price source matched this fund name in the AMFI list", by.getValue("Unknown Direct Growth").reason)
        assertEquals("Prices have not been checked yet", by.getValue("Never Direct Growth").reason)
    }

    @Test fun nothingPricedMeansNoTotalRatherThanZero() {
        val p = Valuation.portfolio(listOf(buy("a", "S Direct Growth", 1000, "10")), emptyList(), today)
        assertNull(p.valueMinor); assertNull(p.gainMinor); assertNull(p.gainPct); assertEquals(1, p.excluded)
    }

    @Test fun failedCheckKeepsTheOldPriceAndCarriesTheError() {
        val p = Valuation.portfolio(listOf(buy("a", "S Direct Growth", 1000, "10")), listOf(price("S Direct Growth", "120", "2026-11-12", error = "No connection to AMFI")), today)
        assertEquals(120_000L, p.valueMinor); assertEquals("No connection to AMFI", p.lastError); assertEquals(6_000L, p.lastAttemptAt)
    }

    @Test fun unreadableUnitsGiveNoValue() {
        val p = Valuation.portfolio(listOf(buy("a", "S Direct Growth", 1000, "ten")), listOf(price("S Direct Growth", "120", "2026-11-13")), today)
        assertNull(p.valueMinor); assertEquals(Valuation.State.NO_PRICE, p.holdings.single().state)
    }
}

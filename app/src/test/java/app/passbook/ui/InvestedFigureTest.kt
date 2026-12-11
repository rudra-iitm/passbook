package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Home's Invested tile while funds are held and their prices are not in: on a first start the purchases are read before any price
 * has been fetched, and the tile read ₹0 until one was. Every name and amount is invented.
 */
class InvestedFigureTest {
    private val today = LocalDate.of(2026, 11, 14)
    private val bank = listOf(Account(1, "Kaveri Bank", "bank", "4001", 52_300_00L, null, null, null))
    private fun buy(id: String, scheme: String, rupees: Long, units: String) = FundBuy(id, scheme, rupees * 100, units, "0", 1_000L, "")
    private val zenith = "Zenith Flexi Cap Fund Direct Growth"
    private val orbit = "Orbit Small Cap Fund Direct Growth"
    private val buys = listOf(buy("a", zenith, 1_000, "10"), buy("b", orbit, 2_000, "20"))
    private fun priced(scheme: String, nav: String) = FundPrice(scheme, "1001", "x", nav, "2026-11-13", 5_000L, FundPrice.OK, 6_000L, null)
    /** A check that was made and got nothing: the row is there, with the reason and no price. */
    private fun failed(scheme: String) = FundPrice(scheme, null, null, null, null, null, FundPrice.OK, 6_000L, "The price list could not be reached")
    private fun worth(prices: List<FundPrice>, buys: List<FundBuy> = this.buys) =
        NetWorth.of(bank, InvestedValue.of(Valuation.portfolio(buys, prices, today)), "purchases read from email", emptyList())

    @Test fun fundsWhosePricesHaveNeverBeenCheckedAreAFigureOnItsWayNotZero() {
        val n = worth(emptyList())
        assertNull(n.investedFigureMinor)
        assertTrue(n.investedPending)
        assertEquals(listOf(52_300_00L, null, 0L), n.tiles().map { it.second })
    }

    @Test fun fundsThatWereCheckedAndCouldNotBePricedAreNotKnownAndStillNotZero() {
        val n = worth(buys.map { failed(it.scheme) })
        assertNull(n.investedFigureMinor)
        assertFalse("no figure is coming, so the tile does not wait for one", n.investedPending)
    }

    @Test fun onceAnyFundIsPricedTheFigureIsWhatIsValuedAndTheRestIsSaid() {
        val n = worth(listOf(priced(zenith, "110")))          // Orbit's price has not been checked yet
        assertEquals(1_100_00L, n.investedFigureMinor)
        assertFalse(n.investedPending)
        assertEquals(" · 1 holding not valued", n.priceNote())
    }

    @Test fun nothingHeldIsATrueZero() {
        val n = worth(emptyList(), buys = emptyList())
        assertEquals(0L, n.investedFigureMinor)
        assertFalse(n.investedPending)
    }
}

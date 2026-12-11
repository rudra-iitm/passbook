package app.passbook.ui

import app.passbook.statements.Holding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HeldValuesTest {
    private val statement = LocalDate.of(2026, 3, 31)
    private fun held(nav: String? = null, navDate: String? = null) = Holding("doc", 0, "INE000A00001", "Harbour Exchange", "8.00", "1750.00", 1_400_000, nav, navDate)

    @Test fun aValueEnteredAfterTheStatementIsUsed() {
        val v = HoldingValue(held(), statement, HeldValues.Entered(1_840_000, LocalDate.of(2026, 4, 12)))
        assertTrue(v.yours); assertEquals(1_840_000L, v.valueMinor); assertTrue(v.priceLine.startsWith("Value you entered"))
    }

    @Test fun aNewerStatementTakesOverFromAnOlderEntry() {
        val v = HoldingValue(held(), LocalDate.of(2026, 4, 30), HeldValues.Entered(1_840_000, LocalDate.of(2026, 4, 12)))
        assertFalse(v.yours); assertEquals(1_400_000L, v.valueMinor)
    }

    @Test fun aHoldingWithALivePriceIgnoresAnEntry() {
        val v = HoldingValue(held("1800.00", "2026-04-10"), statement, HeldValues.Entered(1, LocalDate.of(2026, 4, 12)))
        assertTrue(v.live); assertFalse(v.yours); assertEquals(1_440_000L, v.valueMinor)
    }

    @Test fun withNoEntryTheStatementsValueStands() {
        val v = HoldingValue(held(), statement, null)
        assertEquals(1_400_000L, v.valueMinor); assertTrue(v.priceLine.contains("on statement"))
    }

    /** A share priced by the daily job: BSE's closing price, said as that and with its day, never as a fund's NAV. */
    @Test fun aSharePricedFromBsesFileIsValuedAtItsCloseAndSaysSo() {
        val v = HoldingValue(held("1800.00", "2026-04-10").copy(navSource = app.passbook.prices.Quote.BSE), statement, null)
        assertTrue(v.live); assertTrue(v.close); assertEquals(1_440_000L, v.valueMinor); assertEquals("BSE close ₹1800.00 · 10 Apr", v.priceLine)
    }

    @Test fun aFundsPriceIsStillCalledItsNav() {
        val v = HoldingValue(held("1800.00", "2026-04-10").copy(navSource = app.passbook.prices.Quote.AMFI), statement, null)
        assertFalse(v.close); assertEquals("NAV ₹1800.00 · 10 Apr", v.priceLine)
        // A price stored before sources were recorded can only have been AMFI's.
        assertFalse(HoldingValue(held("1800.00", "2026-04-10"), statement, null).close)
    }
}

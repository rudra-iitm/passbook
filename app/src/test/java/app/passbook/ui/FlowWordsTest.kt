package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is said under a net cash flow figure about money put into investments. Every amount is invented. */
class FlowWordsTest {
    @Test fun moneyPutIntoInvestmentsIsSaidUnderTheNetFigure() {
        assertEquals("₹12,000 moved into investments is not in this.", FlowWords.investedNote(12_000_00L))
    }

    @Test fun theAmountReadsAsEveryOtherFigureOnThePageDoes() {
        // Whole rupees, rounded and grouped the Indian way: ₹1,10,499.50 reads ₹1,10,500.
        assertEquals("₹1,10,500 moved into investments is not in this.", FlowWords.investedNote(1_10_499_50L))
    }

    @Test fun nothingInvestedSaysNothing() {
        assertNull(FlowWords.investedNote(0L))
        // Not read yet: no line, rather than one that appears and then changes.
        assertNull(FlowWords.investedNote(null))
        // Under half a rupee would read "₹0 moved into investments", which says nothing true.
        assertNull(FlowWords.investedNote(49L))
        assertEquals("₹1 moved into investments is not in this.", FlowWords.investedNote(50L))
    }

    @Test fun homesChartEndsAtTheFigureDrawnBesideItToTheRupee() {
        // In ₹1,000.50 and out ₹400.49 read ₹1,001 and ₹400, so the net drawn is ₹601. The exact net, ₹600.01, said on its own is
        // "600 rupees": a rupee from the figure on screen.
        val shown = Rounded.total(1_000_50L, -400_49L)
        assertEquals(601_00L, shown)
        assertEquals("Net cash flow chart, 1 Dec to 9 Dec, one point for each of 4 days with transactions, ending at 601 rupees", FlowWords.homeChart("December", "1 Dec", "9 Dec", 4, shown))
        assertEquals("Net cash flow chart, 4 Dec, the one day with transactions, ending at minus 250 rupees", FlowWords.homeChart("December", "4 Dec", "4 Dec", 1, -250_00L))
        assertEquals("Net cash flow chart, no transactions in December", FlowWords.homeChart("December", null, null, 0, 0L))
    }

    @Test fun moneyOutOfInvestmentsIsNotThisLinesBusiness() {
        // The figure counts only what went in; if it ever came out below nothing there would be nothing sensible to say.
        assertNull(FlowWords.investedNote(-5_000_00L))
    }
}

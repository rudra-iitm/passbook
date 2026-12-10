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

    @Test fun moneyOutOfInvestmentsIsNotThisLinesBusiness() {
        // The figure counts only what went in; if it ever came out below nothing there would be nothing sensible to say.
        assertNull(FlowWords.investedNote(-5_000_00L))
    }
}

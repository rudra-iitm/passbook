package app.passbook.ui

import app.passbook.data.CashFlow
import app.passbook.data.FlowRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** What is said under a net cash flow figure, and the figure itself as both pages draw it. Every amount is invented. */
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

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: String) = LocalDateTime.parse("${day}T12:00").atZone(zone).toInstant().toEpochMilli()

    @Test fun aRefundLargerThanThePeriodsPaymentsIsInTheNetThatIsDrawn() {
        // December holds ₹200 paid, and ₹1,500 back for something paid for in December and matched to it. Money out reads ₹0, never
        // less than nothing; the ₹1,300 left over did arrive. Salary of ₹40,000 came in.
        val flow = CashFlow.of(listOf(FlowRow(at("2026-12-01"), 40_000_00), FlowRow(at("2026-12-03"), -200_00), FlowRow(at("2026-12-05"), 1_500_00, refund = true, month = "2026-12")), zone)
        assertEquals(0L, flow.outMinor); assertEquals(1_300_00L, flow.refundedBeyondMinor)
        assertEquals(41_300_00L, flow.netMinor)
        // The figure drawn is the whole of it. Left out, the hero read ₹40,000 while the chart under it ended at ₹41,300.
        assertEquals(41_300_00L, FlowWords.shownNet(flow))
        assertEquals(flow.days.last().runningMinor, FlowWords.shownNet(flow))
        // No figure under the net shows the rest, so the words do.
        assertEquals("₹1,300 refunded beyond this period's payments is in this.", FlowWords.beyondNote(flow.refundedBeyondMinor))
    }

    @Test fun aPeriodThatHoldsOnlyARefundDoesNotReadAsNothing() {
        val flow = CashFlow.of(listOf(FlowRow(at("2026-12-02"), 500_00, refund = true, month = "2026-12")), zone)
        assertEquals(500_00L, FlowWords.shownNet(flow))
        // What is heard for the chart is the figure drawn beside it.
        assertEquals("Net cash flow chart, 2 Dec, the one day with transactions, ending at 500 rupees", FlowWords.homeChart("December", "2 Dec", "2 Dec", 1, FlowWords.shownNet(flow)))
    }

    @Test fun theNetIsStillItsPartsAsTheyRead() {
        // In ₹1,000.50, back with no payment matched ₹10.50, out ₹400.49: ₹1,001 and ₹11 less ₹400.
        val flow = CashFlow(1_000_50, 400_49, 1, 1, emptyList(), refundsMinor = 10_50, refundCount = 1)
        assertEquals(612_00L, FlowWords.shownNet(flow))
        assertEquals(Rounded.total(flow.inMinor, flow.refundsMinor, -flow.outMinor), FlowWords.shownNet(flow))
    }

    @Test fun nothingRefundedBeyondThePaymentsSaysNothing() {
        assertNull(FlowWords.beyondNote(0L))
        // Under half a rupee would read "₹0 refunded beyond", which says nothing true.
        assertNull(FlowWords.beyondNote(49L))
        assertNull(FlowWords.beyondNote(-200_00L))
    }

    /** Both pages draw the one figure and say the rest under it; neither adds the parts up itself. */
    @Test fun homeAndTheCashFlowPageDrawTheOneFigure() {
        fun src(page: String) = File("src/main/java/app/passbook/ui/$page").readText()
        for (page in listOf("HomeScreen.kt", "FlowScreen.kt")) {
            assertTrue("$page does not draw FlowWords.shownNet", src(page).contains("FlowWords.shownNet(flow)"))
            assertTrue("$page does not say what was refunded beyond the payments", src(page).contains("FlowWords.beyondNote(flow.refundedBeyondMinor)"))
        }
        // The parts are added up in one place, FlowWords itself.
        assertFalse(src("HomeScreen.kt").contains("Rounded.total(flow.inMinor"))
        assertEquals(1, src("FlowScreen.kt").split("Rounded.total(flow.inMinor").size - 1)
    }

    @Test fun moneyOutOfInvestmentsIsNotThisLinesBusiness() {
        // The figure counts only what went in; if it ever came out below nothing there would be nothing sensible to say.
        assertNull(FlowWords.investedNote(-5_000_00L))
    }
}

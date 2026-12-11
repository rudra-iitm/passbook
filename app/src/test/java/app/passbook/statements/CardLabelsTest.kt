package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** A card statement's dues, due date and limit read by the words printed beside them, whichever bank issued it. Figures are invented. */
class CardLabelsTest {
    @Test fun aLabelWithItsFigureOnTheSameLineIsRead() {
        val f = CardFacts.parse("""
            Sahyadri Bank Credit Card Statement
            Statement Date : 13 Oct 2026
            Total Amount Due : Rs. 11,563.00      Minimum Amount Due : Rs. 580.00
            Payment Due Date : 02 Nov 2026
            Credit Limit Rs. 1,50,000.00    Available Credit Limit Rs. 1,38,437.00   Cash Limit Rs. 15,000.00
        """.trimIndent(), "Your Sahyadri Bank Credit Card Statement")
        assertEquals(listOf<Any?>(11_563_00L, 580_00L, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 10, 13), 1_50_000_00L, 1_38_437_00L),
            listOf(f.totalDueMinor, f.minDueMinor, f.dueDate, f.generated, f.limitMinor, f.availableMinor))
    }

    @Test fun aRowOfLabelsWithTheFiguresOnTheRowBeneathIsRead() {
        val f = CardFacts.parse("""
            Payment Due Date     Total Dues        Minimum Amount Due
            November 02, 2026    11,563.00         580.00
            Credit Limit         Available Credit Limit      Available Cash Limit
            1,50,000.00          1,38,437.00                 15,000.00
        """.trimIndent(), "Statement")
        assertEquals(listOf<Any?>(11_563_00L, 580_00L, LocalDate.of(2026, 11, 2), 1_50_000_00L, 1_38_437_00L), listOf(f.totalDueMinor, f.minDueMinor, f.dueDate, f.limitMinor, f.availableMinor))
    }

    /** Three labels over two figures: which figure is whose cannot be known, so none is taken. */
    @Test fun aRowWhoseFiguresDoNotMatchItsLabelsOneForOneIsLeftAlone() {
        val f = CardFacts.parse("Total Amount Due    Minimum Amount Due    Payment Due Date\n11,563.00    02/11/2026\n", "Statement")
        assertNull(f.totalDueMinor); assertNull(f.minDueMinor); assertNull(f.dueDate)
    }

    @Test fun minimumDueIsNeverReadAsTheTotal() {
        val f = CardFacts.parse("Minimum Amount Due 580.00\nTotal Amount Due 11,563.00\n", "Statement")
        assertEquals(11_563_00L to 580_00L, f.totalDueMinor to f.minDueMinor)
    }

    @Test fun aMinimumLargerThanTheTotalIsAMisreadingAndIsDropped() {
        val f = CardFacts.parse("Total Amount Due 580.00\nMinimum Amount Due 11,563.00\n", "Statement")
        assertEquals(580_00L, f.totalDueMinor); assertNull(f.minDueMinor)
    }

    @Test fun theLayoutKnownExactlyIsStillReadByItsOwnPattern() {
        val text = "11,563.00 Dr 580.00 Dr 15/09/2026 - 13/10/2026 02/11/2026 13/10/2026\n533467******1973 1,50,000.00 1,38,437.00 15,000.00\nTotal Amount Due 99.00\n"
        val f = CardFacts.parse(text, "Flipkart Axis Bank Credit Card Statement")
        assertEquals(listOf<Any?>(11_563_00L, LocalDate.of(2026, 9, 15), LocalDate.of(2026, 10, 13), 1_50_000_00L), listOf(f.totalDueMinor, f.from, f.to, f.limitMinor))
    }

    @Test fun datesAreReadInTheWaysStatementsPrintThem() {
        listOf("02/11/2026", "2-11-2026", "02 Nov 2026", "02-Nov-2026", "02 November 2026", "Nov 02, 2026", "November 2, 2026", "02 Nov 26", "02/11/26").forEach {
            assertEquals(it, LocalDate.of(2026, 11, 2), CardLabels.day(it))
        }
        assertNull(CardLabels.day("31/02/2026")); assertNull(CardLabels.day("soon"))
    }

    @Test fun aStatementWithNoneOfTheseWordsGivesNothing() {
        val f = CardFacts.parse("Dear customer, thank you for banking with us.\n02/11/2026 CORNER DEPOT 250.00\n", "Statement")
        assertEquals(listOf<Any?>(null, null, null, null), listOf(f.totalDueMinor, f.dueDate, f.limitMinor, f.availableMinor))
    }
}

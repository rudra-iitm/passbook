package app.passbook.statements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CardFactsTest {
    private val text = """
        PAYMENT SUMMARY
        Total Payment Due Minimum Payment Due Statement Period Payment Due Date Statement Generation Date
        11,563.00 Dr 580.00 Dr 15/09/2026 - 13/10/2026 02/11/2026 13/10/2026
        Credit Card Number Credit Limit Available Credit Limit Available Cash Limit
        533467******7716 1,50,000.00 1,38,437.00 15,000.00 Auto-Debit facility
    """.trimIndent()

    @Test fun readsTheSummaryAndLimits() {
        val f = CardFacts.parse(text, "Brightline Kaveri Bank Credit Card Statement ending XX16 - October 2026")
        assertEquals("Brightline Kaveri Bank", f.product)
        assertEquals(1156300L, f.totalDueMinor); assertEquals(58000L, f.minDueMinor)
        assertEquals(LocalDate.of(2026, 9, 15), f.from); assertEquals(LocalDate.of(2026, 10, 13), f.to)
        assertEquals(LocalDate.of(2026, 11, 2), f.dueDate); assertEquals(LocalDate.of(2026, 10, 13), f.generated)
        assertEquals(15000000L, f.limitMinor); assertEquals(13843700L, f.availableMinor)
    }

    @Test fun leavesUnknownFieldsEmpty() {
        val f = CardFacts.parse("A statement in some other layout, with no word for what is due. 500.00", "Statement")
        assertNull(f.totalDueMinor); assertNull(f.dueDate); assertNull(f.limitMinor); assertNull(f.product)
    }

    /** Another issuer's layout used to give nothing. A figure printed beside the words for it is now read ([CardLabels]); the rest stays empty. */
    @Test fun aFigureInAnotherLayoutIsReadByTheWordsBesideIt() {
        val f = CardFacts.parse("A statement in some other layout. Total due 500.00", "Statement")
        assertEquals(500_00L, f.totalDueMinor); assertNull(f.dueDate); assertNull(f.limitMinor); assertNull(f.product)
    }
}

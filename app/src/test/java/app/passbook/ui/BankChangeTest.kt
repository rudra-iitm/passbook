package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How the change in the bank balance is drawn in the pill on the net worth page. Every amount is invented. */
class BankChangeTest {
    @Test fun moreInTheBankIsAGain() {
        assertEquals(true, BankChange.up(4_300_00L))
        assertEquals("▲ ₹4,300", BankChange.words(4_300_00L))
    }

    @Test fun lessInTheBankIsSpendingAndIsNeverDrawnAsALoss() {
        // Null is the pill's plain ink; false would be the loss colour, which spending never gets.
        assertNull(BankChange.up(-1_250_00L))
        assertEquals("▼ ₹1,250", BankChange.words(-1_250_00L))
    }

    @Test fun noChangeIsNeitherAndHasNoArrow() {
        assertNull(BankChange.up(0L))
        assertEquals("No change", BankChange.words(0L))
    }

    @Test fun aChangeThatReadsAsNoRupeesIsNoChange() {
        // 30 paise up or down would read "▲ ₹0" or "▼ ₹0".
        assertNull(BankChange.up(30L)); assertEquals("No change", BankChange.words(30L))
        assertNull(BankChange.up(-30L)); assertEquals("No change", BankChange.words(-30L))
        assertEquals(true, BankChange.up(50L)); assertEquals("▲ ₹1", BankChange.words(50L))
    }
}

package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Whole rupees are rounded, never cut short; paise, where shown, are exact. */
class MoneyFormatTest {
    @Test fun wholeRupeesAreRoundedHalfUp() {
        assertEquals("₹1,235", Money.plain(123_499))         // ₹1,234.99
        assertEquals("₹1,235", Money.plain(123_450))         // ₹1,234.50
        assertEquals("₹1,234", Money.plain(123_449))
        assertEquals("₹1,00,000", Money.plain(9_999_999))    // ₹99,999.99
        assertEquals("₹1", Money.plain(50)); assertEquals("₹0", Money.plain(49))
    }

    @Test fun negativeAmountsRoundTheSameWay() {
        assertEquals("−₹1,235", Money.plain(-123_499)); assertEquals("−₹1,235", Money.plain(-123_450)); assertEquals("−₹1,234", Money.plain(-123_449))
    }

    @Test fun paiseShownAreExact() {
        assertEquals("₹1,234.99", Money.plain(123_499, true)); assertEquals("−₹1,234.05", Money.plain(-123_405, true))
    }

    @Test fun screenReadersHearTheSameRoundedFigure() {
        assertEquals("1,235 rupees", Money.spoken(123_499)); assertEquals("minus 1,235 rupees", Money.spoken(-123_450))
        assertEquals("1,234 rupees and 99 paise", Money.spoken(123_499, paise = true))
        assertEquals(1_235L, Money.rupees(-123_450))
    }
}

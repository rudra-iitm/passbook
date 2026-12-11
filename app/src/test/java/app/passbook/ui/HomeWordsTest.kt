package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeWordsTest {
    /** Regression: the page said "1 accounts", and said the same three things again in pills that looked chosen and could not be pressed. */
    @Test fun aCategoryPageSaysWhatItsFigureCoversInOneLine() {
        assertEquals("1–11 Dec · 3 accounts", HomeWords.covers("1–11 Dec", 3, null))
        assertEquals("1–11 Dec · 1 account", HomeWords.covers("1–11 Dec", 1, null))
        assertEquals("November 2026 · 2 accounts · in Food", HomeWords.covers("November 2026", 2, "Food"))
    }
}

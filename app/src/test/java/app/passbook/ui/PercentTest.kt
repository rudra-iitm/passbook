package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** A share said as a percentage is rounded half up wherever it is written, never cut down. Every figure is invented. */
class PercentTest {
    @Test fun aWholePercentIsHalfUp() {
        // ₹4,999 of ₹10,000 is 49.99 percent: 50, where cutting it said 49.
        assertEquals(50, percentHalfUp(4_999_00, 10_000_00))
        assertEquals(16, percentHalfUp(1_576, 10_000)); assertEquals(15, percentHalfUp(1_549, 10_000))
        assertEquals(1, percentHalfUp(1, 200)); assertEquals(0, percentHalfUp(1, 201))
        assertEquals(100, percentHalfUp(7, 7)); assertEquals(0, percentHalfUp(5, 0))
    }

    @Test fun aShareWrittenToOneDecimalIsHalfUpAtThatDecimal() {
        // One holding of three equal ones is 33.33 percent; two of them are 66.67, which cutting wrote as 66.6.
        assertEquals("33.3", percentTenthHalfUp(1, 3))
        assertEquals("66.7", percentTenthHalfUp(2, 3))
        assertEquals("41.7", percentTenthHalfUp(4_166, 10_000))
        // Written as it was before where nothing is lost: one decimal, always.
        assertEquals("100.0", percentTenthHalfUp(9, 9)); assertEquals("5.0", percentTenthHalfUp(1, 20)); assertEquals("0.0", percentTenthHalfUp(0, 20))
        assertEquals("0.0", percentTenthHalfUp(5, 0))
    }

    @Test fun howMuchIsDoneIsHalfUpAndReadsAHundredOnlyWhenNothingIsLeft() {
        // 996 of 1,000 rows categorised is 99.6 percent. Half up alone would say 100 with four rows still waiting.
        assertEquals(99, percentDone(996, 1_000))
        assertEquals(100, percentDone(1_000, 1_000))
        // Below that it is the plain rule: 876 of 1,000 is 88, where cutting 87.6 said 87.
        assertEquals(88, percentDone(876, 1_000)); assertEquals(87, percentDone(874, 1_000))
        assertEquals(0, percentDone(0, 12)); assertEquals(0, percentDone(0, 0))
    }

    /** The places that cut a share down in the page's own code: each now goes through the one rule. */
    @Test fun noPageCutsAShareDownItself() {
        fun src(path: String) = File("src/main/java/app/passbook/ui/$path").readText()
        assertFalse(src("InvestmentsScreen.kt").contains("value * 100 / total"))
        assertFalse(src("HoldingsSection.kt").contains("v * 1000 / total"))
        assertFalse(src("ProfileScreen.kt").contains("(n / total * 100).toInt()"))
        assertFalse(src("TagScreens.kt").contains("(share * 100).toInt()"))
    }
}

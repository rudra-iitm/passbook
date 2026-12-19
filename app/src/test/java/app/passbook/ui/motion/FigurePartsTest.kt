package app.passbook.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Test

/** A rolling figure says what a still one says, and rolls only the places that changed. */
class FigurePartsTest {
    @Test fun partsAreWrittenAsTheStillFigureWritesThem() {
        assertEquals(FigureParts("", "4,29,850", null), FigureParts.of(4_29_850_00, showPaise = false, showSign = false))
        assertEquals(FigureParts("−\u200A", "1,240", ".50"), FigureParts.of(-1_240_50, showPaise = true, showSign = false))
        assertEquals(FigureParts("+\u200A", "85,000", null), FigureParts.of(85_000_00, showPaise = false, showSign = true))
    }

    @Test fun onlyChangedPlacesRollCountedFromTheUnits() {
        val before = FigureParts.of(4_29_850_00, false, false)
        // 4,29,850 → 4,31,090: units are the same (0); tens, hundreds, thousands and ten-thousands change.
        assertEquals(setOf(1, 2, 4, 5), FigureParts.of(4_31_090_00, false, false).changedFromRight(before))
        // Gaining a digit adds only the new place on the left: every other digit keeps its place and does not move.
        assertEquals(setOf(8), FigureParts.of(14_29_850_00, false, false).changedFromRight(before))
        assertEquals(emptySet<Int>(), before.changedFromRight(before))
    }
}

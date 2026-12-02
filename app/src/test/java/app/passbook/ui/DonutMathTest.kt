package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DonutMathTest {
    private val v = listOf(50L, 25L, 0L, 25L)

    @Test fun slicesRunClockwiseFromTwelveAndEmptyOnesTakeNoRoom() {
        assertEquals(listOf(0f to 180f, 180f to 90f, 270f to 0f, 270f to 90f), DonutMath.arcs(v))
        assertEquals(listOf(0f to 0f), DonutMath.arcs(listOf(0L)))
    }

    @Test fun aTapFindsItsSliceAndTheHoleFindsNone() {
        assertEquals(0, DonutMath.sliceAt(v, 50f, -10f, 40f, 60f))     // three o'clock-ish, right side: the first half
        assertEquals(1, DonutMath.sliceAt(v, -10f, 50f, 40f, 60f))     // just past six o'clock
        assertEquals(3, DonutMath.sliceAt(v, -50f, -10f, 40f, 60f))    // nine o'clock and above
        assertNull(DonutMath.sliceAt(v, 5f, 5f, 40f, 60f))             // in the hole
        assertNull(DonutMath.sliceAt(v, 80f, 0f, 40f, 60f))            // outside
    }

    @Test fun aShareIsNeverZeroForSomething() {
        assertEquals(1, DonutMath.percent(1, 1_000)); assertEquals(0, DonutMath.percent(0, 10)); assertEquals(33, DonutMath.percent(1, 3))
    }
}

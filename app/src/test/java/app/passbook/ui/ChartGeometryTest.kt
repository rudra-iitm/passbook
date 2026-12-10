package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the charts put their points, with the cases a chart meets on the 1st of a month: one reading, or none. Every amount is invented.
 */
class ChartGeometryTest {
    private val day = 86_400_000L
    private fun at(n: Int, rupees: Long) = TrendPoint(1_700_000_000_000L + n * day, rupees * 100)

    // ---- the trend, scaled between its lowest and highest reading ----

    @Test fun oneReadingIsADotMidWidthAboveItsZeroLine() {
        val plot = TrendPlot.of(listOf(at(0, 48_250)))
        assertEquals(listOf(0.5f), plot.xs)
        assertEquals(listOf(1f), plot.ys)          // as far above ₹0 as the plot is tall
        assertEquals(0f, plot.baseline)            // ₹0 along the bottom
    }

    @Test fun oneReadingBelowZeroHangsUnderTheLine() {
        val plot = TrendPlot.of(listOf(at(0, -3_100)))
        assertEquals(listOf(0.5f), plot.xs); assertEquals(listOf(0f), plot.ys); assertEquals(1f, plot.baseline)
    }

    @Test fun oneReadingOfNothingSitsOnTheLine() {
        val plot = TrendPlot.of(listOf(at(0, 0)))
        assertEquals(listOf(0.5f), plot.xs); assertEquals(listOf(0.5f), plot.ys); assertEquals(0.5f, plot.baseline)
    }

    @Test fun noReadingsLeaveOnlyTheLine() {
        val plot = TrendPlot.of(emptyList())
        assertEquals(emptyList<Float>(), plot.xs); assertEquals(emptyList<Float>(), plot.ys); assertEquals(0.5f, plot.baseline)
    }

    @Test fun severalReadingsAreSpreadByTimeAndBetweenLowestAndHighest() {
        // Day 0 ₹1,000, day 1 ₹3,000, day 4 ₹2,000: a quarter of the way along for day 1, half-way up for ₹2,000.
        val plot = TrendPlot.of(listOf(at(0, 1_000), at(1, 3_000), at(4, 2_000)))
        assertEquals(listOf(0f, 0.25f, 1f), plot.xs)
        assertEquals(listOf(0f, 1f, 0.5f), plot.ys)
        assertNull("a line is its own scale; no ₹0 line is added", plot.baseline)
    }

    @Test fun aFlatLineSitsMidHeight() {
        val plot = TrendPlot.of(listOf(at(0, 500), at(3, 500)))
        assertEquals(listOf(0f, 1f), plot.xs); assertEquals(listOf(0.5f, 0.5f), plot.ys)
    }

    @Test fun readingsAtOneInstantAreNotDividedByNoTimeAtAll() {
        val plot = TrendPlot.of(listOf(at(2, 100), at(2, 900)))
        assertEquals(listOf(0.5f, 0.5f), plot.xs); assertEquals(listOf(0f, 1f), plot.ys)
    }

    @Test fun nothingIsEverOffThePlotOrNotANumber() {
        val cases = listOf(emptyList(), listOf(at(0, 0)), listOf(at(0, 7)), listOf(at(0, -7)), listOf(at(0, 5), at(0, 5)), listOf(at(0, -90_00_000), at(9, 90_00_000)),
            listOf(TrendPoint(0L, Long.MIN_VALUE / 4), TrendPoint(Long.MAX_VALUE / 4, Long.MAX_VALUE / 4)))
        for (points in cases) {
            val plot = TrendPlot.of(points)
            assertEquals(points.size, plot.xs.size); assertEquals(points.size, plot.ys.size)
            (plot.xs + plot.ys + listOfNotNull(plot.baseline)).forEach { assertTrue("$it for $points", it in 0f..1f) }
        }
    }

    // ---- the chart measured from ₹0 ----

    @Test fun aChartFromZeroPutsOnePointAtItsValueOverTheZeroLine() {
        val up = ZeroScale(listOf(5_000_00L))
        assertEquals(1f, up.zero); assertEquals(1f, up.rise(5_000_00L))          // ₹0 along the bottom, the point the whole height above it
        val down = ZeroScale(listOf(-5_000_00L))
        assertEquals(0f, down.zero); assertEquals(-1f, down.rise(-5_000_00L))    // ₹0 along the top, the point the whole height below it
    }

    @Test fun withNothingToScaleByZeroIsCentredAndNothingRises() {
        val none = ZeroScale(emptyList())
        assertEquals(0.5f, none.zero); assertEquals(0f, none.rise(0L))
        val flat = ZeroScale(listOf(0L, 0L))
        assertEquals(0.5f, flat.zero); assertEquals(0f, flat.rise(0L))
    }

    @Test fun aRunThatCrossesZeroSharesTheHeightAboveAndBelow() {
        // From −₹100 to ₹300: ₹0 sits three quarters of the way down.
        val s = ZeroScale(listOf(-100_00L, 300_00L, 120_00L))
        assertEquals(0.75f, s.zero); assertEquals(0.75f, s.rise(300_00L)); assertEquals(-0.25f, s.rise(-100_00L)); assertEquals(0.3f, s.rise(120_00L))
    }
}

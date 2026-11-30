package app.passbook.ui

import app.passbook.ai.Spend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BudgetsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun spend(month: Int, day: Int, rupees: Long, category: String?) = Spend(LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), rupees * 100, null, category)

    @Test fun whatIsLeftIsSharedOverTheDaysLeftTodayIncluded() {
        val p = Budgets.pace(spent = 1_200_000, limit = 3_000_000, today = LocalDate.of(2026, 4, 21))   // April has 30 days: 10 left counting today
        assertEquals(1_800_000L, p.left); assertEquals(10, p.daysLeft); assertEquals(180_000L, p.perDay)
        assertEquals(1_200_000L * 30 / 21, p.projected)
    }

    @Test fun pastTheLimitThereIsNothingToSpendADay() {
        val p = Budgets.pace(spent = 3_500_000, limit = 3_000_000, today = LocalDate.of(2026, 4, 21))
        assertEquals(-500_000L, p.left); assertEquals(0L, p.perDay)
    }

    @Test fun categoriesAreComparedByTheSameDayOfLastMonth() {
        val now = listOf(spend(4, 3, 400, "Groceries"), spend(4, 9, 600, "Groceries"), spend(4, 5, 250, null))
        val last = listOf(spend(3, 2, 300, "Groceries"), spend(3, 20, 900, "Groceries"), spend(3, 28, 700, "Travel"))
        val lines = Budgets.lines(now, last, LocalDate.of(2026, 4, 10), mapOf("Groceries" to 2_000_00L), zone)
        assertEquals(listOf("Groceries", Budgets.UNSORTED, "Travel"), lines.map { it.name })
        val g = lines[0]
        assertEquals(100_000L, g.now); assertEquals(30_000L, g.byThisDayLast); assertEquals(120_000L, g.lastWhole); assertEquals(200_000L, g.limit)
        assertNull(lines[2].limit); assertEquals(0L, lines[2].now); assertEquals(0L, lines[2].byThisDayLast); assertEquals(70_000L, lines[2].lastWhole)
    }

    @Test fun theLastDayOfALongMonthIsComparedWithAllOfAShortOne() {
        val last = listOf(spend(2, 28, 500, "Rent"))
        assertEquals(50_000L, Budgets.lines(emptyList(), last, LocalDate.of(2026, 3, 31), emptyMap(), zone).single().byThisDayLast)
        assertEquals(50_000L, Budgets.lines(emptyList(), last, LocalDate.of(2026, 3, 30), emptyMap(), zone).single().byThisDayLast)
        assertEquals(0L, Budgets.lines(emptyList(), last, LocalDate.of(2026, 3, 27), emptyMap(), zone).single().byThisDayLast)
    }

    @Test fun theComparisonIsSaidInWords() {
        assertTrue(Budgets.against(150_000, 100_000).endsWith("more than by this day last month"))
        assertTrue(Budgets.against(50_000, 100_000).endsWith("less than by this day last month"))
        assertEquals("Nothing by this day last month", Budgets.against(50_000, 0))
        assertEquals("The same as by this day last month", Budgets.against(50_000, 50_000))
    }

    @Test fun anAmountBandHoldsItsLowerEdgeOnly() {
        assertTrue(Band.Medium.holds(-20_000)); assertFalse(Band.Medium.holds(-100_000)); assertTrue(Band.Large.holds(100_000))
        assertTrue(Band.Any.holds(-1)); assertTrue(Band.Huge.holds(-5_000_000)); assertFalse(Band.Small.holds(20_000))
    }
}

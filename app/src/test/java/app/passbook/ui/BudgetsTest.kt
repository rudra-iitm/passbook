package app.passbook.ui

import app.passbook.ai.Spend
import app.passbook.bills.BillsUi
import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.RegularPayments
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

    // The walkthrough's month: rent of 25,000 on the 1st and 6,000 of everything else by the 10th of December.
    private val tenth = LocalDate.of(2026, 12, 10)

    @Test fun rentPaidOnTheFirstIsNotStretchedAcrossTheDaysToCome() {
        val p = Budgets.projection(spent = 31_000_00, regularPaid = 25_000_00, regularDue = 0, today = tenth)
        assertEquals(21, p.daysToCome); assertEquals(600_00L, p.perDay)     // 6,000 over ten days
        assertEquals(31_000_00L + 21 * 600_00L, p.total)                      // 43,600
        // Scaling the whole month so far, rent and all, gave 31,000 x 31 / 10.
        assertEquals(96_100_00L, Budgets.pace(31_000_00, 50_000_00, tenth).projected)
    }

    @Test fun regularPaymentsStillDueAreAddedOnceAtTheirOwnAmounts() {
        val p = Budgets.projection(spent = 31_000_00, regularPaid = 25_000_00, regularDue = 1_198_00, today = tenth)
        assertEquals(31_000_00L + 21 * 600_00L + 1_198_00L, p.total)
        assertEquals(listOf("On course for about ₹44,798 this month.", "Spent so far, plus 21 days at ₹600 a day of day-to-day spending, plus ₹1,198 in regular payments still due."), Budgets.projectionWords(p))
    }

    @Test fun theProjectionSaysInOneLineHowItIsWorkedOut() {
        fun how(spent: Long, paid: Long, due: Long, today: LocalDate) = Budgets.projectionWords(Budgets.projection(spent, paid, due, today))
        assertEquals(listOf("On course for about ₹43,600 this month.", "Spent so far, plus 21 days at ₹600 a day of day-to-day spending. Regular payments already made are left out of that rate."), how(31_000_00, 25_000_00, 0, tenth))
        assertEquals(listOf("On course for about ₹18,600 this month.", "Spent so far, plus 21 days at ₹600 a day."), how(6_000_00, 0, 0, tenth))
        assertEquals(listOf("On course for about ₹6,800 this month.", "Spent so far, plus 1 day at ₹200 a day of day-to-day spending, plus ₹600 in regular payments still due."), how(6_000_00, 0, 600_00, LocalDate.of(2026, 12, 30)))
        // On the last day only a regular payment can still come; with none, there is nothing to project.
        assertEquals(listOf("On course for about ₹6,799 this month.", "Spent so far, plus ₹799 in regular payments still due."), how(6_000_00, 0, 799_00, LocalDate.of(2026, 12, 31)))
        assertEquals(emptyList<String>(), how(6_000_00, 0, 0, LocalDate.of(2026, 12, 31)))
    }

    @Test fun theProjectionIsWorkedOutFromTheMonthsRowsAndTheRegularPayments() {
        // Rent is a tracked bill, paid on the 1st. Streamly is a tracked bill due on the 20th. Groceries are 750 a day from the 2nd to the 9th.
        val paid = listOf("2026-10-01", "2026-11-01", "2026-12-01").map { pay("Lakeview Homes", it, 25_000, "Rent") } + listOf(pay("Streamly", "2026-10-20", 199), pay("Streamly", "2026-11-20", 199))
        val bills = BillsUi.build(listOf(bill("Lakeview Homes", 25_000, "2026-11-01", id = 1), bill("Streamly", 199, "2026-11-20", id = 2)), paid, tenth, zone).active
        val rows = listOf(spend(12, 1, 25_000, "Rent")) + (2..9).map { spend(12, it, 750, "Groceries") }
        val p = Budgets.projection(rows, RegularPayments.of(emptyList(), bills), tenth)
        assertEquals(31_000_00L, p.spent); assertEquals(25_000_00L, p.regularPaid); assertEquals(600_00L, p.perDay); assertEquals(199_00L, p.dueMinor)
        assertEquals(31_000_00L + 21 * 600_00L + 199_00L, p.total)
        // With no regular payment known, it is the month so far at its own pace.
        assertEquals(31_000_00L + 21 * 3_100_00L, Budgets.projection(rows, emptyList(), tenth).total)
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

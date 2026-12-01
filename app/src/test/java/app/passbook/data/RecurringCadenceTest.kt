package app.passbook.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * A detected gap is snapped to a named cadence, and a year of it is the amount times that cadence's count a year; a steady gap
 * that fits no named cadence is shown as irregular and never annualised. Every name and amount here is invented.
 */
class RecurringCadenceTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private var next = 0L
    private fun row(day: LocalDate, rupees: Long, payee: String, kind: String = "expense") =
        TxnRow(++next, day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(), rupees * 100, payee, 1, null, kind, "Kaveri Bank", "4821", false, day.toString().take(7), payee, "cloud")

    private fun one(days: List<LocalDate>, rupees: Long, today: LocalDate = days.last().plusDays(1), outgoing: Boolean = true): Recurring.Series =
        Recurring.find(days.map { row(it, if (outgoing) -rupees else rupees, "Example Payee", if (outgoing) "expense" else "income") }, outgoing = outgoing, today = today, zone = zone, amountSlack = 0.25).single()

    private fun every(start: LocalDate, n: Int, step: (LocalDate, Long) -> LocalDate) = (0 until n).map { step(start, it.toLong()) }

    @Test fun weekly() {
        val s = one(every(LocalDate.of(2026, 9, 1), 6) { d, i -> d.plusWeeks(i) }, 250)
        assertEquals(Recurring.Cadence.WEEKLY, s.cadence); assertEquals(250_00L * 52, s.yearlyMinor); assertEquals("every week", Recurring.rhythm(s.everyDays))
    }

    @Test fun fortnightly() {
        val s = one(every(LocalDate.of(2026, 7, 3), 5) { d, i -> d.plusWeeks(2 * i) }, 1_200)
        assertEquals(Recurring.Cadence.FORTNIGHTLY, s.cadence); assertEquals(1_200_00L * 26, s.yearlyMinor)
    }

    @Test fun aMonthlySalaryIsTwelveTimesItsAmountAYear() {
        // 1 Sep, 1 Oct, 1 Nov: gaps of 30 and 31 days. A year of it is twelve salaries, not 365/31 of one.
        val s = one(every(LocalDate.of(2026, 9, 1), 3) { d, i -> d.plusMonths(i) }, 1_05_000, outgoing = false)
        assertEquals(Recurring.Cadence.MONTHLY, s.cadence); assertEquals(12_60_000_00L, s.yearlyMinor)
        assertEquals("every month", Recurring.rhythm(s.everyDays))
        // The next one is a calendar month after the last, not the median gap in days after it.
        assertEquals(LocalDate.of(2026, 12, 1), s.nextDue)
    }

    @Test fun monthlyRentIsTwelveTimesItsAmount() {
        val s = one(every(LocalDate.of(2026, 9, 1), 3) { d, i -> d.plusMonths(i) }, 18_000)
        assertEquals(2_16_000_00L, s.yearlyMinor)
    }

    @Test fun quarterly() {
        val s = one(every(LocalDate.of(2026, 1, 5), 4) { d, i -> d.plusMonths(3 * i) }, 3_000)
        assertEquals(Recurring.Cadence.QUARTERLY, s.cadence); assertEquals(3_000_00L * 4, s.yearlyMinor); assertEquals(LocalDate.of(2027, 1, 5), s.nextDue)
    }

    @Test fun halfYearly() {
        val s = one(every(LocalDate.of(2025, 1, 10), 3) { d, i -> d.plusMonths(6 * i) }, 9_000)
        assertEquals(Recurring.Cadence.HALF_YEARLY, s.cadence); assertEquals(9_000_00L * 2, s.yearlyMinor)
    }

    @Test fun yearly() {
        val s = one(every(LocalDate.of(2023, 3, 1), 4) { d, i -> d.plusYears(i) }, 1_499)
        assertEquals(Recurring.Cadence.YEARLY, s.cadence); assertEquals(1_499_00L, s.yearlyMinor); assertEquals(LocalDate.of(2027, 3, 1), s.nextDue)
    }

    @Test fun aSteadyGapThatFitsNoCadenceIsIrregularAndNotAnnualised() {
        val s = one(every(LocalDate.of(2026, 9, 1), 6) { d, i -> d.plusDays(10 * i) }, 199)
        assertNull(s.cadence); assertNull(s.yearlyMinor); assertEquals("irregular", Recurring.rhythm(s.everyDays))
        assertEquals(199_00L, s.typicalMinor)
        // Nothing said about when the next one falls due either: there is no rhythm to go by.
        assertFalse(s.late)
    }

    @Test fun theYearlyTotalLeavesIrregularPaymentsOut() {
        val monthly = every(LocalDate.of(2026, 8, 5), 4) { d, i -> d.plusMonths(i) }.map { row(it, -199, "Streamly") }
        val odd = every(LocalDate.of(2026, 9, 1), 6) { d, i -> d.plusDays(10 * i) }.map { row(it, -500, "Corner Depot") }
        val found = Recurring.find(monthly + odd, outgoing = true, today = LocalDate.of(2026, 11, 20), zone = zone)
        assertEquals(2, found.size)
        assertEquals(199_00L * 12, Recurring.yearlyTotal(found))
    }

    @Test fun cadenceSnapsWithinItsTolerance() {
        assertEquals(Recurring.Cadence.MONTHLY, Recurring.Cadence.of(28)); assertEquals(Recurring.Cadence.MONTHLY, Recurring.Cadence.of(31))
        assertEquals(Recurring.Cadence.WEEKLY, Recurring.Cadence.of(8)); assertNull(Recurring.Cadence.of(9)); assertNull(Recurring.Cadence.of(45))
        assertEquals(Recurring.Cadence.YEARLY, Recurring.Cadence.of(366))
    }
}

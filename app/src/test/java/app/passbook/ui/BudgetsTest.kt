package app.passbook.ui

import app.passbook.ai.Spend
import app.passbook.bills.Bill
import app.passbook.bills.BillTxn
import app.passbook.bills.BillsUi
import app.passbook.bills.Detector
import app.passbook.bills.Fixtures
import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.monthly
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.RegularPayments
import app.passbook.data.Recurring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class BudgetsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun spend(month: Int, day: Int, rupees: Long, category: String?) = Spend(LocalDate.of(2026, month, day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), rupees * 100, null, category)

    @Test fun whatIsLeftIsSharedOverTheDaysLeftTodayIncluded() {
        val p = Budgets.pace(spent = 1_200_000, limit = 3_000_000, today = LocalDate.of(2026, 4, 21))   // April has 30 days: 10 left counting today
        assertEquals(1_800_000L, p.left); assertEquals(10, p.daysLeft); assertEquals(180_000L, p.perDay)
    }

    // The walkthrough's month: rent of 25,000 on the 1st and 6,000 of everything else by the 10th of December.
    private val tenth = LocalDate.of(2026, 12, 10)

    @Test fun rentPaidOnTheFirstIsNotStretchedAcrossTheDaysToCome() {
        val p = Budgets.projection(spent = 31_000_00, regularPaid = 25_000_00, regularDue = 0, today = tenth)
        assertEquals(21, p.daysToCome); assertEquals(600_00L, p.perDay)     // 6,000 over ten days
        assertEquals(31_000_00L + 21 * 600_00L, p.total)                      // 43,600
        // Scaling the whole month so far, rent and all, gave 31,000 x 31 / 10: 96,100. No page says that figure any more.
    }

    @Test fun whatIsStillDueIsAddedToTheDaysToComeAtItsOwnAmount() {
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
        // Rent is a tracked bill, paid on the 1st, and with three payments read it is a found rhythm as well. Streamly is a tracked
        // bill due on the 20th. Groceries are 750 a day from the 2nd to the 9th. All of it goes in as the page takes it: the
        // payments, the bills' states and the rhythms found.
        val paid = listOf("2026-10-01", "2026-11-01", "2026-12-01").map { pay("Lakeview Homes", it, 25_000, "Rent") } + listOf(pay("Streamly", "2026-10-20", 199), pay("Streamly", "2026-11-20", 199)) + groceries
        val p = project(listOf(bill("Lakeview Homes", 25_000, "2026-11-01", id = 1), bill("Streamly", 199, "2026-11-20", id = 2)), paid, tenth)
        assertEquals(31_000_00L, p.spent); assertEquals(25_000_00L, p.regularPaid); assertEquals(600_00L, p.perDay); assertEquals(199_00L, p.dueMinor)
        assertEquals(31_000_00L + 21 * 600_00L + 199_00L, p.total)
        // With no regular payment known, it is the month so far at its own pace.
        val december = paid.filter { YearMonth.from(Detector.day(it.postedAt, zone)) == YearMonth.from(tenth) }.map(Fixtures::spend)
        assertEquals(31_000_00L + 21 * 3_100_00L, Budgets.projection(december, emptyList(), tenth).total)
    }

    @Test fun aTrackedBillAndTheRhythmFoundForItsPayeeAreOneRegularPayment() {
        // Harbour Gym, ₹1,500 on the 3rd, is a tracked bill and, with five payments read, a found rhythm too. FibreNet, ₹999 on
        // the 20th, is only found. Both reach the projection through the list the page itself takes.
        val txns = monthly("Harbour Gym", 8..12, 3, 1_500, "Health") + monthly("FibreNet", 8..11, 20, 999, "Bills") + groceries
        val gym = listOf(bill("Harbour Gym", 1_500, "2026-11-03"))
        val found = Recurring.find(txns.map(Fixtures::row), outgoing = true, today = tenth, zone = zone)
        assertTrue(found.any { it.name == "Harbour Gym" }); assertTrue(found.any { it.name == "FibreNet" })
        val regular = RegularPayments.goingOut(txns.map(Fixtures::row), BillsUi.build(gym, txns, tenth, zone).active, tenth, zone).filter { it.scheduled }
        assertEquals(listOf("Harbour Gym" to true, "FibreNet" to false), regular.map { it.name to it.tracked })     // the gym is one line, not two
        assertEquals(18_000_00L + 11_988_00L, RegularPayments.yearlyTotal(regular))
        // The gym's ₹1,500 is taken out of the rate once and is not asked for again. FibreNet's ₹999 is still due, once.
        val p = project(gym, txns, tenth)
        assertEquals(7_500_00L, p.spent); assertEquals(1_500_00L, p.regularPaid); assertEquals(600_00L, p.perDay); assertEquals(999_00L, p.dueMinor)
        assertEquals(21_099_00L, p.total)
        assertEquals(listOf("On course for about ₹21,099 this month.", "Spent so far, plus 21 days at ₹600 a day of day-to-day spending, plus ₹999 in regular payments still due."), Budgets.projectionWords(p))
    }

    @Test fun aShareOfALimitIsRoundedLikeEveryShareButIsNot100BeforeTheLimit() {
        assertEquals("16 percent of the limit used", Budgets.usedWords(15_76, 100_00))      // 15.76 percent: it was cut down to 15
        assertEquals(0, percentReached(40, 100_00)); assertEquals(1, percentReached(50, 100_00))
        // 40 paise short of the limit is not the limit reached, though half up it rounds to 100.
        assertEquals("99 percent of the limit used", Budgets.usedWords(99_60, 100_00)); assertEquals(99, percentReached(99_99, 100_00))
        assertEquals("100 percent of the limit used", Budgets.usedWords(100_00, 100_00)); assertEquals(100, percentReached(150_00, 100_00))
        assertEquals(0, percentReached(-500, 100_00)); assertEquals(0, percentReached(500, 0))
    }

    // ---- The projection worked out as the page works it out: from the ledger's payments, the tracked bills and the found rhythms ----

    /** Groceries at 750 a day from the 2nd to the 9th of December: 6,000 of day-to-day spending by the 10th, 600 a day. */
    private val groceries = (2..9).map { pay("Corner Depot", "2026-12-%02d".format(it), 750, "Groceries") }

    /** What the budget page shows on [today] for these [bills] and payments: the bills' states, the rhythms found, and the month's spending. */
    private fun project(bills: List<Bill>, txns: List<BillTxn>, today: LocalDate, back: List<Spend> = emptyList()): Budgets.Projection {
        val states = BillsUi.build(bills, txns, today, zone).active
        val regular = RegularPayments.of(Recurring.find(txns.map(Fixtures::row), outgoing = true, today = today, zone = zone), states)
        val month = YearMonth.from(today)
        return Budgets.projection(txns.filter { YearMonth.from(Detector.day(it.postedAt, zone)) == month }.map(Fixtures::spend) + back, regular, today)
    }

    /** Money back from [payee] on [date], matched to its payment: the month's spending holds it as a negative row. */
    private fun refund(payee: String, date: String, rupees: Long, category: String) = pay(payee, date, rupees, category).let { Spend(it.postedAt, -it.paidMinor, it.payee, it.categoryName, date.take(7)) }

    @Test fun aBillTypedUnderAShortNameIsNotStillDueOnceTheBanksLongNameWasPaid() {
        // The bill says "Harbour Gym"; the bank writes "HARBOUR GYM PVT LTD". It was paid on 3 December, as every month.
        val p = project(listOf(bill("Harbour Gym", 1_500, "2026-12-03")), monthly("HARBOUR GYM PVT LTD", 8..12, 3, 1_500, "Health") + groceries, tenth)
        assertEquals(7_500_00L, p.spent); assertEquals(1_500_00L, p.regularPaid); assertEquals(600_00L, p.perDay)
        assertEquals(0L, p.dueMinor)                                          // it was added again as "still due": 21,600
        assertEquals(20_100_00L, p.total)
        assertEquals(listOf("On course for about ₹20,100 this month.", "Spent so far, plus 21 days at ₹600 a day of day-to-day spending. Regular payments already made are left out of that rate."), Budgets.projectionWords(p))
    }

    @Test fun rentPaidInTwoPartsIsTheBillsMoneyAndIsNotStillDue() {
        // 25,000 of rent went as 12,500 on the 1st and 12,500 on the 2nd. Neither part is within 30% of the bill, and nothing else was spent.
        val rent = listOf(pay("Lakeview Homes", "2026-10-01", 25_000, "Rent"), pay("Lakeview Homes", "2026-11-01", 25_000, "Rent"), pay("Lakeview Homes", "2026-12-01", 12_500, "Rent"), pay("Lakeview Homes", "2026-12-02", 12_500, "Rent"))
        val p = project(listOf(bill("Lakeview Homes", 25_000, "2026-11-01")), rent, tenth)
        assertEquals(25_000_00L, p.spent); assertEquals(25_000_00L, p.regularPaid); assertEquals(0L, p.perDay); assertEquals(0L, p.dueMinor)
        assertEquals(25_000_00L, p.total)                                     // it read 1,02,500: the parts stretched over 21 days, and the bill added again
    }

    @Test fun aBillPaidAtFarMoreThanExpectedIsTheBillsMoneyAndIsNotStillDue() {
        // The power bill is expected at 2,000 and came to 3,200 on the 8th: more than 30% off, so the bill's own matching leaves it.
        val power = listOf(pay("City Power", "2026-10-08", 2_000, "Bills"), pay("City Power", "2026-11-08", 2_000, "Bills"), pay("City Power", "2026-12-08", 3_200, "Bills"))
        val p = project(listOf(bill("City Power", 2_000, "2026-11-08")), power + groceries, tenth)
        assertEquals(9_200_00L, p.spent); assertEquals(3_200_00L, p.regularPaid); assertEquals(600_00L, p.perDay); assertEquals(0L, p.dueMinor)
        assertEquals(21_800_00L, p.total)                                     // it read 30,520
    }

    @Test fun aBillPaidBeforeItsCycleOpenedIsNotStillDue() {
        // Due on the 28th, paid on the 15th: thirteen days early, where a cycle opens ten days before its due date.
        val net = listOf(pay("FibreNet Broadband", "2026-10-28", 799, "Bills"), pay("FibreNet Broadband", "2026-11-28", 799, "Bills"), pay("FibreNet Broadband", "2026-12-15", 799, "Bills"))
        val p = project(listOf(bill("FibreNet Broadband", 799, "2026-11-28")), net, LocalDate.of(2026, 12, 20))
        assertEquals(799_00L, p.spent); assertEquals(799_00L, p.regularPaid); assertEquals(0L, p.dueMinor)
        assertEquals(799_00L, p.total)                                        // it read 1,598
    }

    @Test fun aBillStillUnpaidThisMonthIsStillDueWhateverItsPayeeWasPaidBefore() {
        // The rule the four cases share must not swallow a bill that really is unpaid: rent last went out on 1 November.
        val rent = listOf(pay("Lakeview Homes", "2026-10-01", 25_000, "Rent"), pay("Lakeview Homes", "2026-11-01", 25_000, "Rent"))
        val p = project(listOf(bill("Lakeview Homes", 25_000, "2026-11-01")), rent + groceries, tenth)
        assertEquals(6_000_00L, p.spent); assertEquals(0L, p.regularPaid); assertEquals(25_000_00L, p.dueMinor)
        assertEquals(6_000_00L + 21 * 600_00L + 25_000_00L, p.total)
    }

    @Test fun aRhythmWithNoNamedGapStaysInTheDayToDayRate() {
        // Fuel at ₹2,000 every ten days: a rhythm is found, but ten days is no named one, so no day in the month can be given
        // for the next fill. It read "about ₹4,000 this month ... plus 16 days at ₹0 a day": taken out of the rate and never put back.
        val fuel = listOf("2026-11-02", "2026-11-12", "2026-11-22", "2026-12-02", "2026-12-12").map { pay("Ridge Fuels", it, 2_000, "Transport") }
        val today = LocalDate.of(2026, 12, 15)
        val found = Recurring.find(fuel.map(Fixtures::row), outgoing = true, today = today, zone = zone).single()
        assertNull(found.cadence); assertEquals(10, found.everyDays)
        val p = project(emptyList(), fuel, today)
        assertEquals(4_000_00L, p.spent); assertEquals(0L, p.regularPaid); assertEquals(0L, p.dueMinor)
        assertEquals(4_000_00L / 15, p.perDay)
        assertEquals(listOf("On course for about ₹8,267 this month.", "Spent so far, plus 16 days at ₹267 a day."), Budgets.projectionWords(p))
    }

    @Test fun aRegularPaymentThatWasRefundedIsNotTakenOutOfTheRate() {
        // A ₹15,000 premium went out on 3 December and came back whole on the 5th. Groceries are ₹6,000 by the 10th.
        val premium = monthly("Ridge Insurance", 10..12, 3, 15_000, "Bills")
        val cover = listOf(bill("Ridge Insurance", 15_000, "2026-11-03"))
        val p = project(cover, premium + groceries, tenth, listOf(refund("Ridge Insurance", "2026-12-05", 15_000, "Bills")))
        // The spending is the groceries alone. Taking the whole premium out of it left nothing: "21 days at ₹0 a day", about ₹6,000.
        assertEquals(6_000_00L, p.spent); assertEquals(0L, p.regularPaid); assertEquals(600_00L, p.perDay); assertEquals(0L, p.dueMinor)
        assertEquals(18_600_00L, p.total)
        assertEquals(listOf("On course for about ₹18,600 this month.", "Spent so far, plus 21 days at ₹600 a day."), Budgets.projectionWords(p))
        // With ₹5,000 of it back, the ₹10,000 that stayed paid is the regular payment's.
        val part = project(cover, premium + groceries, tenth, listOf(refund("Ridge Insurance", "2026-12-05", 5_000, "Bills")))
        assertEquals(16_000_00L, part.spent); assertEquals(10_000_00L, part.regularPaid); assertEquals(600_00L, part.perDay); assertEquals(28_600_00L, part.total)
        // Money back from some other payee is not the premium's.
        val other = project(cover, premium + groceries, tenth, listOf(refund("Corner Depot", "2026-12-05", 750, "Groceries")))
        assertEquals(15_000_00L, other.regularPaid); assertEquals((6_000_00L - 750_00L) / 10, other.perDay)
    }

    @Test fun aBillWithNoPaymentReadIsNotCountedAsSpendingStillDue() {
        // "Fundbox SIP" was typed in at ₹5,000 on the 20th. No payment to it has been read, so nothing says that paying it is spending.
        val p = project(listOf(bill("Fundbox SIP", 5_000, "2026-12-20")), groceries, tenth)
        assertEquals(0L, p.dueMinor); assertEquals(18_600_00L, p.total)       // it read ₹23,600, with "₹5,000 in regular payments still due"
        // Once a payment to it is read under a spending category it counts; read as an investment it does not.
        fun paidAs(category: String, kind: String) = monthly("Fundbox SIP", 10..11, 20, 5_000, category).map { it.copy(categoryKind = kind) }
        assertEquals(5_000_00L, project(listOf(bill("Fundbox SIP", 5_000, "2026-11-20")), paidAs("Bills", "expense") + groceries, tenth).dueMinor)
        assertEquals(0L, project(listOf(bill("Fundbox SIP", 5_000, "2026-11-20")), paidAs("Investments", "transfer") + groceries, tenth).dueMinor)
        // Paid from an account kept out of spending, it is no part of the month's spending either.
        assertEquals(0L, project(listOf(bill("Fundbox SIP", 5_000, "2026-11-20")), paidAs("Bills", "expense").map { it.copy(inSpend = false) } + groceries, tenth).dueMinor)
    }

    @Test fun withNothingSpentAndNothingDueNoProjectionIsSaid() {
        // Day 5, a limit set, nothing spent: it read "On course for about ₹0 this month. Spent so far, plus 26 days at ₹0 a day."
        assertEquals(emptyList<String>(), Budgets.projectionWords(Budgets.projection(0, 0, 0, LocalDate.of(2026, 12, 5))))
        // A regular payment still due is something to say.
        assertEquals("On course for about ₹5,000 this month.", Budgets.projectionWords(Budgets.projection(0, 0, 5_000_00, LocalDate.of(2026, 12, 5))).first())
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

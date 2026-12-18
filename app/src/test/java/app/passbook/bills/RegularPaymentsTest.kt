package app.passbook.bills

import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.monthly
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import app.passbook.data.Recurring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/** The regular payments going out: the bills the owner tracks and the rhythms found in past payments, each once. Made-up payees. */
class RegularPaymentsTest {
    private val today = day("2026-12-10")
    private val december = YearMonth.of(2026, 12)

    private fun found(txns: List<BillTxn>) = Recurring.find(txns.map(Fixtures::row), outgoing = true, today = today, zone = zone)
    private fun states(bills: List<Bill>, txns: List<BillTxn>) = BillsUi.build(bills, txns, today, zone).active

    // Streamly is tracked and has been paid twice: too few payments for a rhythm to be found.
    private val streamly = listOf(pay("Streamly", "2026-10-20", 199), pay("Streamly", "2026-11-20", 199))
    // FibreNet is tracked and has been paid five times, so its rhythm is found as well.
    private val fibre = monthly("FibreNet Broadband", 7..11, 12, 999, "Bills")
    // Harbour Gym is not tracked. Its rhythm is found.
    private val gym = monthly("Harbour Gym", 8..12, 3, 1_500, "Health")
    private val all = streamly + fibre + gym
    private val bills = listOf(bill("Streamly", 199, "2026-11-20", id = 1), bill("FibreNet Broadband", 999, "2026-11-12", id = 2))

    @Test fun `a tracked bill is among the regular payments once, whether or not its rhythm was found`() {
        val series = found(all)
        assertEquals(listOf("Harbour Gym", "FibreNet Broadband"), series.map { it.name })
        val list = RegularPayments.of(series, states(bills, all))
        // The costliest by the year first: the gym, then FibreNet, then Streamly.
        assertEquals(listOf("Harbour Gym", "FibreNet Broadband", "Streamly"), list.map { it.name })
        assertEquals(listOf(false, true, true), list.map { it.tracked })
        // FibreNet is both a bill and a found rhythm. It is one line, the bill's, with the rhythm folded into it.
        assertNotNull(list[1].series); assertNull(list[2].series)
        assertEquals(listOf(1_500_00L * 12, 999_00L * 12, 199_00L * 12), list.map { it.yearlyMinor })
        assertEquals(1_500_00L * 12 + 999_00L * 12 + 199_00L * 12, RegularPayments.yearlyTotal(list))
        // The page used to add up the found rhythms alone, which left Streamly out.
        assertEquals(RegularPayments.yearlyTotal(list) - 199_00L * 12, Recurring.yearlyTotal(series))
    }

    @Test fun `a tracked bill is listed as the owner set it up`() {
        // The owner expects ₹1,099 of FibreNet now, though ₹999 is what was found.
        val list = RegularPayments.of(found(all), states(listOf(bill("FibreNet Broadband", 1_099, "2026-11-12", id = 2)), all))
        val fibreNet = list.single { it.name == "FibreNet Broadband" }
        assertEquals(1_099_00L, fibreNet.usualMinor); assertEquals(1_099_00L * 12, fibreNet.yearlyMinor)
        assertEquals("Bill you track · ₹1,099 every month · due in 2 days", RegularPayments.trackedWords(fibreNet.bill!!, today))
    }

    @Test fun `a bill typed in under a payee's short name is the bank's long one, and its line says it was paid`() {
        val paid = monthly("HARBOUR GYM PVT LTD", 8..12, 3, 1_500, "Health")
        val series = found(paid).single()
        val typed = states(listOf(bill("Harbour Gym", 1_500, "2026-12-03", id = 3)), paid).single()
        // "Harbour Gym" and "HARBOUR GYM PVT LTD" are one payee, so the bill's own matching has every payment and it is paid.
        assertEquals(5, typed.history.size); assertEquals(BillStatus.Paid, typed.status); assertEquals(day("2026-12-03"), typed.paidOn)
        assertTrue(RegularPayments.same(typed, series))
        val line = RegularPayments.of(listOf(series), listOf(typed)).single()
        assertTrue(line.tracked); assertEquals(1_500_00L * 12, line.yearlyMinor)
        // It read "was due 7 days ago", in red, a week after the payment.
        assertEquals("Bill you track · ₹1,500 every month · paid 3 Dec", RegularPayments.trackedWords(line.bill!!, today))
        val spent = paid.filter { YearMonth.from(Detector.day(it.postedAt, zone)) == december }.map { it.postedAt to it.paidMinor }
        assertEquals(RegularPayments.Month(1_500_00, emptyList()), RegularPayments.month(listOf(line), spent, december))
        // The same payee at quite another amount is not that bill.
        val other = states(listOf(bill("Harbour Gym", 400, "2026-12-03", id = 4)), paid).single()
        assertFalse(RegularPayments.same(other, series))
        assertEquals(2, RegularPayments.of(listOf(series), listOf(other)).size)
    }

    @Test fun `the month's regular payments are what has gone out for them and what is still due`() {
        // Rent went on the 1st and the gym on the 3rd. FibreNet is due on the 12th and Streamly on the 20th.
        val rent = monthly("Lakeview Homes", 9..12, 1, 25_000, "Rent")
        val txns = all + rent
        val list = RegularPayments.of(found(txns), states(bills + bill("Lakeview Homes", 25_000, "2026-11-01", id = 4), txns))
        assertEquals(4, list.size)
        val groceries = (2..9).map { pay("Corner Depot", "2026-12-%02d".format(it), 750, "Groceries") }
        val spent = (txns + groceries).filter { YearMonth.from(Detector.day(it.postedAt, zone)) == december }.map { it.postedAt to it.paidMinor }
        val m = RegularPayments.month(list, spent, december)
        assertEquals(25_000_00L + 1_500_00L, m.paidMinor)
        assertEquals(listOf(RegularPayments.Due("FibreNet Broadband", day("2026-12-12"), 999_00), RegularPayments.Due("Streamly", day("2026-12-20"), 199_00)), m.due)
        assertEquals(1_198_00L, m.dueMinor)
    }

    @Test fun `a bill for a payee's yearly charge is not the rhythm of its monthly one`() {
        // Streamly takes ₹199 on the 15th of every month, and its annual plan, ₹1,499, went out on 20 November. Only the annual plan is tracked.
        val monthly = monthly("Streamly", 3..11, 15, 199, "Subscriptions")
        val annual = pay("Streamly", "2026-11-20", 1_499)
        val txns = monthly + annual
        val series = found(txns).single()
        assertEquals(199_00L, series.typicalMinor); assertTrue(series.payments.any { it.id == annual.id })
        val plan = states(listOf(bill("Streamly", 1_499, "2026-11-20", Cadence.Yearly, id = 1)), txns).single()
        assertEquals(listOf(annual.id), plan.history.map { it.id })
        // The rhythm holds the annual payment too, as a payment to the same payee, but that is not its usual amount.
        assertFalse(RegularPayments.same(plan, series))
        val list = RegularPayments.of(listOf(series), listOf(plan))
        // It was one line, "about ₹1,499 a year". The monthly charge is ₹2,388 a year on top of that.
        assertEquals(listOf(199_00L * 12, 1_499_00L), list.map { it.yearlyMinor }); assertEquals(listOf(false, true), list.map { it.tracked })
        assertEquals(3_887_00L, RegularPayments.yearlyTotal(list))
        // December's ₹199 is still expected, and nothing of the yearly plan is.
        assertEquals(listOf(RegularPayments.Due("Streamly", day("2026-12-15"), 199_00)), RegularPayments.month(list, emptyList(), december).due)
        // Each line has its own payments: the plan's ₹1,499, and the nine monthly charges.
        assertEquals(listOf(listOf(1_499_00L), List(9) { 199_00L }), list.sortedByDescending { it.tracked }.map { r -> r.paid.map { it.second } })
    }

    @Test fun `a tracked bill late this month is still expected, and a weekly one on each of its days left`() {
        val late = states(listOf(bill("Streamly", 199, "2026-12-05", id = 1)), listOf(pay("Streamly", "2026-11-05", 199))).single()
        assertEquals(BillStatus.Overdue, late.status)
        assertEquals(listOf(day("2026-12-05")), RegularPayment(late, null).stillDue(december))
        val weekly = states(listOf(bill("Milk Round", 250, "2026-12-07", Cadence.Weekly, id = 2)), listOf(pay("Milk Round", "2026-12-07", 250, "Groceries"))).single()
        assertEquals(BillStatus.Paid, weekly.status)
        assertEquals(listOf("2026-12-14", "2026-12-21", "2026-12-28").map(::day), RegularPayment(weekly, null).stillDue(december))
    }

    @Test fun `a found rhythm that has gone quiet is not expected this month`() {
        val quiet = found(monthly("Harbour Gym", 6..10, 3, 1_500, "Health")).single()   // nothing since October
        assertTrue(quiet.late)
        assertTrue(RegularPayment(null, quiet).stillDue(december).isEmpty())
        // One that is on time is expected one cycle after its last payment.
        val steady = found(monthly("Harbour Gym", 7..11, 15, 1_500, "Health")).single()
        assertEquals(listOf(day("2026-12-15")), RegularPayment(null, steady).stillDue(december))
    }

    @Test fun `a regular payment that is not spending is left out of the month`() {
        // A savings plan paid every month is regular, but paying it is moving money, not spending it.
        val plan = monthly("Fundbox SIP", 8..11, 18, 12_000, "Investments").map { it.copy(categoryKind = "transfer") }
        val list = RegularPayments.of(emptyList(), states(listOf(bill("Fundbox SIP", 12_000, "2026-11-18", id = 5)), plan))
        assertFalse(list.single().spending)
        assertEquals(listOf(day("2026-12-18")), list.single().stillDue(december))
        assertEquals(RegularPayments.Month(0, emptyList()), RegularPayments.month(list, emptyList(), december))
        // A card's bill followed from the payments made to the card is not among the regular payments at all: it was ₹1,44,000 a year of them.
        val card = monthly("Kaveri Bank Card", 8..11, 18, 12_000, "Card payment").map { it.copy(categoryKind = "transfer") }
        val tracked = states(listOf(bill("Kaveri Bank Card", 12_000, "2026-11-18", id = 6)), card)
        assertEquals(listOf(6L), tracked.map { it.bill.id }); assertTrue(tracked.single().forCard)
        assertTrue(RegularPayments.of(emptyList(), tracked).isEmpty())
    }
}

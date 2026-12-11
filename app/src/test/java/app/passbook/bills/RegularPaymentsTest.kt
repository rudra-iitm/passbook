package app.passbook.bills

import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import app.passbook.data.Recurring
import app.passbook.data.TxnRow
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

    /** The same payment as the ledger's row, which is what rhythms are found from. */
    private fun row(t: BillTxn) = TxnRow(t.id, t.postedAt, t.amountMinor, t.payee, null, t.categoryName, t.categoryKind, t.accountName, t.masked, true, "", t.payeeRaw, t.categorySource, t.mode)
    private fun found(txns: List<BillTxn>) = Recurring.find(txns.map(::row), outgoing = true, today = today, zone = zone)
    private fun states(bills: List<Bill>, txns: List<BillTxn>) = BillsUi.build(bills, txns, today, zone).active
    private fun monthly(payee: String, months: IntRange, dayOfMonth: Int, rupees: Long, category: String) = months.map { pay(payee, "2026-%02d-%02d".format(it, dayOfMonth), rupees, category) }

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

    @Test fun `a bill typed in under a payee's short name is the rhythm found under the bank's long one`() {
        val paid = monthly("HARBOUR GYM PVT LTD", 8..12, 3, 1_500, "Health")
        val series = found(paid).single()
        val typed = states(listOf(bill("Harbour Gym", 1_500, "2026-12-03", id = 3)), paid).single()
        assertTrue(typed.history.isEmpty())   // the bill's own matching goes by the payee's full text, and has matched nothing
        assertTrue(RegularPayments.same(typed, series))
        assertEquals(listOf(true), RegularPayments.of(listOf(series), listOf(typed)).map { it.tracked })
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
        // A card bill paid every month is regular, but paying it is moving money, not spending it.
        val card = monthly("Kaveri Bank Card", 8..11, 18, 12_000, "Card payment").map { it.copy(categoryKind = "transfer") }
        val list = RegularPayments.of(emptyList(), states(listOf(bill("Kaveri Bank Card", 12_000, "2026-11-18", id = 5)), card))
        assertFalse(list.single().spending)
        assertEquals(listOf(day("2026-12-18")), list.single().stillDue(december))
        assertEquals(RegularPayments.Month(0, emptyList()), RegularPayments.month(list, emptyList(), december))
    }
}

package app.passbook.bills

import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BillStatesTest {
    private val streamly = bill("Streamly", 199, "2026-10-05")
    private val history = listOf(pay("Streamly", "2026-09-05", 199), pay("Streamly", "2026-10-05", 199))
    private fun on(date: String, txns: List<BillTxn> = history, b: Bill = streamly) = BillStates.compute(b, txns, day(date), zone)

    @Test fun `paid when a matching payment falls in this cycle`() {
        val s = on("2026-10-14")
        assertEquals(BillStatus.Paid, s.status)
        assertEquals(day("2026-10-05"), s.paidOn)
        assertEquals(0L, s.differenceMinor)
        assertEquals(day("2026-11-05"), s.nextDue)
    }

    @Test fun `upcoming counts the days to the due date`() {
        val s = on("2026-10-31")
        assertEquals(BillStatus.Upcoming, s.status)
        assertEquals(day("2026-11-05"), s.dueDate)
        assertEquals(5L, s.daysUntilDue)
        assertEquals("due in 5 days", BillStates.dueWords(s.daysUntilDue))
        assertEquals("due today", BillStates.dueWords(on("2026-11-05").daysUntilDue))
        assertEquals("due tomorrow", BillStates.dueWords(on("2026-11-04").daysUntilDue))
    }

    @Test fun `not overdue until the grace days have passed`() {
        assertEquals(BillStatus.Upcoming, on("2026-11-10").status)
        assertEquals("was due 5 days ago", BillStates.dueWords(on("2026-11-10").daysUntilDue))
        val late = on("2026-11-11")
        assertEquals(BillStatus.Overdue, late.status)
        assertEquals(day("2026-11-05"), late.dueDate)
        assertEquals(day("2026-11-05"), late.nextDue)
        assertNull(late.paid)
    }

    @Test fun `a late payment clears overdue`() {
        val s = on("2026-11-14", history + pay("Streamly", "2026-11-13", 199))
        assertEquals(BillStatus.Paid, s.status)
        assertEquals(day("2026-11-13"), s.paidOn)
        assertEquals(day("2026-12-05"), s.nextDue)
    }

    @Test fun `a payment a few days early counts for the coming due date`() {
        val s = on("2026-11-02", history + pay("Streamly", "2026-11-01", 199))
        assertEquals(BillStatus.Paid, s.status)
        assertEquals(day("2026-11-05"), s.dueDate)
    }

    @Test fun `the next cycle opens ten days before its due date`() {
        assertEquals(BillStatus.Paid, on("2026-10-25").status)
        val s = on("2026-10-26")
        assertEquals(BillStatus.Upcoming, s.status)
        assertEquals(10L, s.daysUntilDue)
    }

    @Test fun `paid amount that differs says by how much`() {
        val more = on("2026-11-06", history + pay("Streamly", "2026-11-05", 219))
        assertEquals(BillStatus.Paid, more.status)
        assertEquals(2_000L, more.differenceMinor)
        assertEquals("₹20 more than expected", BillStates.differenceWords(more.differenceMinor))
        val less = on("2026-11-06", history + pay("Streamly", "2026-11-05", 149))
        assertEquals("₹50 less than expected", BillStates.differenceWords(less.differenceMinor))
        assertNull(BillStates.differenceWords(0))
    }

    @Test fun `a very different amount or another payee is not a match`() {
        assertEquals(BillStatus.Overdue, on("2026-11-12", history + pay("Streamly", "2026-11-05", 1499)).status)
        assertEquals(BillStatus.Overdue, on("2026-11-12", history + pay("Other Co", "2026-11-05", 199)).status)
    }

    @Test fun `matching survives a ledger rebuild because it never uses row ids`() {
        val rebuilt = (history + pay("Streamly", "2026-11-05", 199)).map { it.copy(id = it.id + 5000) }
        val s = on("2026-11-06", rebuilt)
        assertEquals(BillStatus.Paid, s.status)
        assertEquals(3, s.history.size)
        assertEquals(day("2026-11-05"), Detector.day(s.history.first().postedAt, zone))
    }

    @Test fun `month end due day is clipped not drifted`() {
        val b = bill("Month End Co", 500, "2026-01-31")
        val feb = BillStates.compute(b, emptyList(), day("2026-02-25"), zone)
        assertEquals(day("2026-02-28"), feb.dueDate)
        val mar = BillStates.compute(b, emptyList(), day("2026-03-25"), zone)
        assertEquals(day("2026-03-31"), mar.dueDate)
    }

    @Test fun `weekly and quarterly cycles`() {
        val weekly = bill("Milk Route", 350, "2026-11-03", Cadence.Weekly)
        val w = BillStates.compute(weekly, listOf(pay("Milk Route", "2026-11-03", 350)), day("2026-11-09"), zone)
        assertEquals(BillStatus.Upcoming, w.status)
        assertEquals(day("2026-11-10"), w.dueDate)
        assertEquals(BillStatus.Overdue, BillStates.compute(weekly, emptyList(), day("2026-11-12"), zone).status)

        val quarterly = bill("Safe Cover", 4500, "2026-08-14", Cadence.Quarterly)
        val q = BillStates.compute(quarterly, listOf(pay("Safe Cover", "2026-08-14", 4500)), day("2026-10-20"), zone)
        assertEquals(BillStatus.Upcoming, q.status)
        assertEquals(day("2026-11-14"), q.dueDate)
        assertEquals(25L, q.daysUntilDue)
    }

    @Test fun `a bill added from a suggestion starts as paid for the payment that suggested it`() {
        val txns = listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199))
        val s = Detector.detect(txns, day("2026-11-14"), zone).single()
        val b = BillStates.billFrom(s, Bill.ACTIVE, now = 0)
        val state = BillStates.compute(b, txns, day("2026-11-14"), zone)
        assertEquals(BillStatus.Paid, state.status)
        assertEquals(day("2026-12-05"), state.nextDue)
        assertEquals(Bill.SUGGESTED, b.createdFrom)
    }

    @Test fun `screen model sorts sections and keeps ignored bills out`() {
        val txns = listOf(
            pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199),
            pay("Cloud Box", "2026-09-20", 130), pay("Cloud Box", "2026-10-20", 130),
            pay("Fit Club", "2026-09-01", 999), pay("Fit Club", "2026-10-01", 999),
            pay("News Daily", "2026-10-09", 99), pay("News Daily", "2026-11-09", 99),
        )
        val bills = listOf(
            bill("Streamly", 199, "2026-11-05", id = 1), bill("Cloud Box", 130, "2026-10-20", id = 2),
            bill("Fit Club", 999, "2026-10-01", id = 3), bill("News Daily", 99, "2026-11-09", status = Bill.IGNORED, id = 4),
        )
        val ui = BillsUi.build(bills, txns, day("2026-11-14"), zone)
        assertEquals(listOf(3L), ui.overdue.map { it.bill.id })
        assertEquals(listOf(2L), ui.upcoming.map { it.bill.id })
        assertEquals(listOf(1L), ui.paid.map { it.bill.id })
        assertEquals(listOf(4L), ui.ignored.map { it.bill.id })
        assertEquals(emptyList<Suggestion>(), ui.suggestions)
        // Due in the next 30 days: the upcoming bill (20 Nov) and the paid one coming round again (5 Dec). Overdue is separate.
        assertEquals(listOf(2L, 1L), ui.dueSoon.map { it.bill.id })
        assertEquals(32_900L, ui.dueSoonMinor)
        assertEquals(1, ui.dueSoonAlreadyPaid)
        assertEquals(99_900L, ui.overdueMinor)
        assertEquals(19_900L, ui.paidMinor)
        assertEquals(day("2026-09-01"), ui.historyFrom)
        assertEquals(day("2026-11-09"), ui.historyTo)
    }
}

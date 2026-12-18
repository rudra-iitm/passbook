package app.passbook.bills

import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.temporal.ChronoUnit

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

    @Test fun `the one rule gives each of the four states`() {
        val due = day("2026-11-05")
        assertEquals(BillStatus.Upcoming, BillStates.statusOf(due, day("2026-11-04"), paid = false))
        assertEquals(BillStatus.DueToday, BillStates.statusOf(due, due, paid = false))
        assertEquals(BillStatus.Overdue, BillStates.statusOf(due, day("2026-11-06"), paid = false))
        for (d in listOf("2026-11-01", "2026-11-05", "2026-11-20")) assertEquals(d, BillStatus.Paid, BillStates.statusOf(due, day(d), paid = true))
    }

    @Test fun `overdue from the day after the due date, with no days of grace`() {
        assertEquals(BillStatus.DueToday, on("2026-11-05").status)
        val yesterday = on("2026-11-06")
        assertEquals(BillStatus.Overdue, yesterday.status)
        assertEquals("was due yesterday", BillStates.dueWords(yesterday.daysUntilDue))
        // The walkthrough's case: five days late it was still called upcoming.
        val late = on("2026-11-10")
        assertEquals(BillStatus.Overdue, late.status)
        assertEquals("was due 5 days ago", BillStates.dueWords(late.daysUntilDue))
        assertEquals(day("2026-11-05"), late.dueDate)
        assertEquals(day("2026-11-05"), late.nextDue)
        assertNull(late.paid)
    }

    /** The walkthrough: Streamly was due on 5 December and is not paid; FibreNet is due on the 12th. [more] adds payments. */
    private fun walkthrough(today: String, vararg more: BillTxn): BillsUi {
        val txns = listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199), pay("FibreNet Broadband", "2026-10-12", 999), pay("FibreNet Broadband", "2026-11-12", 999)) + more
        val bills = listOf(bill("Streamly", 199, "2026-11-05", id = 1), bill("FibreNet Broadband", 999, "2026-11-12", id = 2))
        return BillsUi.build(bills, txns, day(today), zone)
    }
    private fun ids(ui: BillsUi, title: String) = ui.sections.firstOrNull { it.title == title }?.rows.orEmpty().map { it.state.bill.id }

    @Test fun `a late bill is overdue in its section, in the totals and on its own page alike`() {
        val ui = walkthrough("2026-12-10")
        // The section it sits in.
        assertEquals(listOf("Overdue", "Upcoming"), ui.sections.map { it.title })
        assertEquals(listOf(1L), ids(ui, "Overdue")); assertEquals(listOf(2L), ids(ui, "Upcoming"))
        val row = ui.sections.first().rows.single()
        assertEquals("was due 5 days ago, due again in 26 days", row.words); assertTrue(row.late)
        assertEquals(day("2026-12-05"), row.due); assertEquals(19_900L, row.amountMinor)
        // The totals above the list: 5 December is in "Overdue now" and not in the next 30 days; its next due date, 5 January, is.
        assertEquals(19_900L, ui.overdueMinor)
        assertEquals(listOf(2L, 1L), ui.dueSoon.map { it.bill.id }); assertEquals(99_900L + 19_900L, ui.dueSoonMinor)
        assertEquals(listOf(day("2027-01-05")), ui.find(1)!!.dueBy(day("2027-01-09")))
        // Its own page.
        val s = ui.find(1)!!
        assertEquals("Overdue", s.status.word)
        assertEquals("Was due 5 days ago", BillWords.headline(s))
    }

    @Test fun `the day a bill falls late its due date leaves the 30 day total for Overdue now`() {
        val on = walkthrough("2026-12-12"); val after = walkthrough("2026-12-13")
        val to = { ui: BillsUi -> ui.today.plusDays(BillsUi.HORIZON_DAYS) }
        assertEquals(BillStatus.DueToday, on.find(2)!!.status)
        assertEquals(listOf(day("2026-12-12")), on.find(2)!!.dueBy(to(on))); assertTrue(on.find(2)!!.missed.isEmpty())
        assertEquals("due today", on.sections.single { it.title == "Upcoming" }.rows.single().words)
        assertEquals(19_900L, on.overdueMinor); assertEquals(99_900L + 19_900L, on.dueSoonMinor)
        // The next day 12 December is overdue. What the period holds of FibreNet now is its next due date, 12 January, just in reach.
        assertEquals(BillStatus.Overdue, after.find(2)!!.status)
        assertEquals(listOf(day("2026-12-12")), after.find(2)!!.missed); assertEquals(listOf(day("2027-01-12")), after.find(2)!!.dueBy(to(after)))
        assertEquals(listOf(1L, 2L), ids(after, "Overdue")); assertTrue(ids(after, "Upcoming").isEmpty())
        assertEquals(19_900L + 99_900L, after.overdueMinor)
        assertEquals(listOf("was due 8 days ago, due again in 23 days", "was due yesterday, due again in 30 days"), after.sections.single().rows.map { it.words })
    }

    @Test fun `day by day an unpaid bill keeps its overdue line, and the totals split by date`() {
        // Streamly was due on 5 December and is never paid. On 26 December January's cycle opens; on 6 January a second due date has gone by.
        val words = HashMap<String, String>()
        var d = day("2026-12-06")
        while (!d.isAfter(day("2027-01-10"))) {
            val at = d.toString()
            val ui = BillsUi.build(listOf(november.copy(id = 1)), toNovember, d, zone)
            val row = ui.sections.single().also { assertEquals(at, "Overdue", it.title) }.rows.single()
            val missed = if (d.isAfter(day("2027-01-05"))) 2 else 1
            assertEquals(at, day("2026-12-05"), row.due); assertTrue(at, row.late)
            assertEquals(at, 19_900L * missed, row.amountMinor); assertEquals(at, 19_900L * missed, ui.overdueMinor)
            // One due date is always within thirty days: 5 January until it passes, then 5 February.
            assertEquals(at, listOf(1L), ui.dueSoon.map { it.bill.id }); assertEquals(at, 1, ui.dueSoonPayments); assertEquals(at, 19_900L, ui.dueSoonMinor)
            assertEquals(at, if (missed == 1) day("2027-01-05") else day("2027-02-05"), ui.find(1)!!.comingDue)
            assertTrue(at, ui.upcoming.isEmpty() && ui.paid.isEmpty())
            words[at] = row.words
            d = d.plusDays(1)
        }
        assertEquals("was due yesterday, due again in 30 days", words["2026-12-06"])
        assertEquals("was due 20 days ago, due again in 11 days", words["2026-12-25"])
        assertEquals("was due 21 days ago, due again in 10 days", words["2026-12-26"])
        assertEquals("was due 31 days ago, due again today", words["2027-01-05"])
        assertEquals("was due 32 days ago, 2 payments missed, due again in 30 days", words["2027-01-06"])
    }

    @Test fun `a bill paid this cycle and due again in the period says both on its line`() {
        val ui = walkthrough("2026-12-10", pay("Streamly", "2026-12-05", 199))
        assertEquals(listOf(1L), ui.paid.map { it.bill.id }); assertEquals(19_900L, ui.paidMinor)
        val row = ui.sections.single { it.title == "Upcoming" }.rows.single { it.state.bill.id == 1L }
        assertEquals("paid 5 Dec, due again in 26 days", row.words)
        assertEquals(day("2027-01-05"), row.due); assertEquals(19_900L, row.amountMinor); assertFalse(row.late)
        assertEquals(19_900L + 99_900L, ui.dueSoonMinor)
    }

    @Test fun `a bill's page says where it stands once`() {
        val ui = walkthrough("2026-12-10"); val today = ui.today
        fun said(s: BillState) = BillWords.dueField(s, today).let { listOf(s.status.word, BillWords.headline(s), BillWords.basis(s, today), it.label, it.value, it.caption) }

        // Late: the chip, the line under the amount and the date field give one status, and the count of days once.
        val late = ui.find(1)!!
        assertEquals(listOf("Overdue", "Was due 5 days ago", "No matching payment since the one on 5 Nov.", "Due date", "Sat, 5 Dec 2026", "After that, 5 Jan 2027"), said(late))
        assertEquals(1, said(late).count { "5 days" in it })
        assertTrue(said(late).none { it == "Due" || it.startsWith("Next due") || it.startsWith("Due 5 Dec") })

        val soon = ui.find(2)!!
        assertEquals(listOf("Upcoming", "Due in 2 days", "No payment for this due date has been read yet.", "Due date", "Sat, 12 Dec 2026", "After that, 12 Jan 2027"), said(soon))

        val today12 = walkthrough("2026-12-12")
        assertEquals(listOf("Due today", "Due today"), today12.find(2)!!.let { listOf(it.status.word, BillWords.headline(it)) })

        // Paid: the next due date is new on the page, so how far off it is belongs beside it.
        val paid = walkthrough("2026-12-10", pay("Streamly", "2026-12-05", 219)).find(1)!!
        assertEquals(listOf("Paid", "Paid for this cycle", "₹219 on 5 Dec, ₹20 more than expected.", "Next due", "Tue, 5 Jan 2027", "due in 26 days"), said(paid))
    }

    @Test fun `a suggestion never calls a day gone by next`() {
        val s = Detector.detect(listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199)), day("2026-12-10"), zone).single()
        assertEquals(day("2026-12-05"), s.nextDue)
        assertEquals("Next around 5 Dec", BillWords.suggestionNext(s, day("2026-12-04")))
        assertEquals("Next around 5 Dec", BillWords.suggestionNext(s, day("2026-12-05")))
        assertEquals("Expected around 5 Dec, not seen yet", BillWords.suggestionNext(s, day("2026-12-10")))
    }

    @Test fun `a yearly bill comes round once a year`() {
        val cover = bill("Harbour Cover", 12_000, "2026-03-01", Cadence.Yearly)
        val paid = listOf(pay("Harbour Cover", "2026-03-01", 12_000, "Bills"))
        val mid = BillStates.compute(cover, paid, day("2026-06-01"), zone)
        assertEquals(BillStatus.Paid, mid.status); assertEquals(day("2027-03-01"), mid.nextDue)
        // The next cycle opens thirty days before its due date.
        assertEquals(BillStatus.Paid, BillStates.compute(cover, paid, day("2027-01-29"), zone).status)
        val soon = BillStates.compute(cover, paid, day("2027-02-10"), zone)
        assertEquals(BillStatus.Upcoming, soon.status); assertEquals(day("2027-03-01"), soon.dueDate); assertEquals(19L, soon.daysUntilDue)
        assertEquals(BillStatus.Overdue, BillStates.compute(cover, paid, day("2027-03-02"), zone).status)
        assertEquals(1, Cadence.Yearly.perYear); assertEquals(Cadence.Yearly, Cadence.of("yearly"))
        // 29 February is clipped in a short year, not drifted.
        assertEquals(day("2029-02-28"), Cadence.Yearly.step(day("2028-02-29"), 1)); assertEquals(day("2032-02-29"), Cadence.Yearly.step(day("2028-02-29"), 4))
    }

    // ---- "Overdue until a matching payment is read": an unpaid due date is not forgotten when the next one nears ----

    /** Streamly is due on the 5th. It was paid in October and November, and December's has not been. */
    private val november = bill("Streamly", 199, "2026-11-05")
    private val toNovember = listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199))

    @Test fun `an unpaid bill stays overdue for its own due date, day by day, past the opening of the next cycle`() {
        // 26 December is the day January's cycle opens. The bill turned "Upcoming, due in 10 days" there, and the ₹199 left "Overdue now".
        var d = day("2026-12-06")
        while (d.isBefore(day("2027-01-05"))) {
            val s = BillStates.compute(november, toNovember, d, zone)
            assertEquals(d.toString(), BillStatus.Overdue, s.status)
            assertEquals(d.toString(), day("2026-12-05"), s.dueDate)
            assertEquals(d.toString(), ChronoUnit.DAYS.between(d, day("2026-12-05")), s.daysUntilDue)
            d = d.plusDays(1)
        }
    }

    @Test fun `a weekly bill that is not paid stays overdue through the weekend`() {
        // Due every Monday, paid on 30 November and not on 7 December. It was overdue from Tuesday to Friday only, and "Upcoming" on Saturday.
        val milk = bill("Milk Round", 250, "2026-11-30", Cadence.Weekly)
        val paid = listOf(pay("Milk Round", "2026-11-30", 250, "Groceries"))
        for (d in listOf("2026-12-08", "2026-12-11", "2026-12-12", "2026-12-13")) {
            val s = BillStates.compute(milk, paid, day(d), zone)
            assertEquals(d, BillStatus.Overdue, s.status); assertEquals(d, day("2026-12-07"), s.dueDate)
        }
    }

    @Test fun `a late payment settles the due date it is late for, and the next one is still expected`() {
        // December's Streamly is paid on the 27th, twenty-two days late and a day after January's cycle opened.
        val late = toNovember + pay("Streamly", "2026-12-27", 199)
        val after = BillStates.compute(november, late, day("2026-12-28"), zone)
        // It read "Paid" with the next due on 5 February: nothing was expected on 5 January.
        assertEquals(BillStatus.Upcoming, after.status); assertEquals(day("2027-01-05"), after.dueDate); assertEquals(8L, after.daysUntilDue)
        assertEquals(BillStatus.DueToday, BillStates.compute(november, late, day("2027-01-05"), zone).status)
        for (d in listOf("2027-01-06", "2027-01-20")) {
            val s = BillStates.compute(november, late, day(d), zone)
            assertEquals(d, BillStatus.Overdue, s.status); assertEquals(d, day("2027-01-05"), s.dueDate)
        }
        // January's own payment then settles January.
        val both = BillStates.compute(november, late + pay("Streamly", "2027-01-05", 199), day("2027-01-06"), zone)
        assertEquals(BillStatus.Paid, both.status); assertEquals(day("2027-01-05"), both.paidOn); assertEquals(day("2027-02-05"), both.nextDue)
    }

    @Test fun `the pages say what a late payment was counted for, and how many due dates have gone by`() {
        fun said(s: BillState, today: String) = BillWords.dueField(s, day(today)).let { listOf(s.status.word, BillWords.headline(s), BillWords.basis(s, day(today)), it.label, it.value, it.caption) }
        // Paid on 27 December for the 5th: the page for 5 January names that payment, so it does not seem to have been missed.
        val late = toNovember + pay("Streamly", "2026-12-27", 199)
        assertEquals(listOf("Upcoming", "Due in 8 days", "No payment for this due date has been read yet. The payment on 27 Dec was counted for the due date before, 5 Dec.", "Due date", "Tue, 5 Jan 2027", "After that, 5 Feb 2027"),
            said(BillStates.compute(november, late, day("2026-12-28"), zone), "2026-12-28"))
        assertEquals(listOf("Overdue", "Was due yesterday", "The payment on 27 Dec 2026 was counted for the due date before, 5 Dec 2026. No payment for this due date has been read.", "Due date", "Tue, 5 Jan 2027", "After that, 5 Feb"),
            said(BillStates.compute(november, late, day("2027-01-06"), zone), "2027-01-06"))
        // Never paid: two due dates have gone by on 6 January. The oldest is the due date, and the line beneath counts them.
        val never = BillStates.compute(november, toNovember, day("2027-01-06"), zone)
        assertEquals(listOf(day("2026-12-05"), day("2027-01-05")), never.missed)
        assertEquals(listOf("Overdue", "Was due 32 days ago", "No matching payment since the one on 5 Nov 2026.", "Due date", "Sat, 5 Dec 2026", "2 payments missed. After those, 5 Feb"), said(never, "2027-01-06"))
        assertEquals("was due 32 days ago, 2 payments missed", BillWords.row(never, day("2027-01-06")))
        // With nothing matching ever read there is no payment to name.
        val none = BillStates.compute(november, listOf(pay("Corner Depot", "2026-11-01", 40, "Groceries")), day("2026-12-10"), zone)
        assertEquals("No matching payment has been read.", BillWords.basis(none, day("2026-12-10")))
    }

    @Test fun `a payment made on time lets an older unpaid due date go`() {
        // December's was never read. January's is paid on its day: the bill is paid, and December is not asked for again.
        val s = BillStates.compute(november, toNovember + pay("Streamly", "2027-01-05", 199), day("2027-01-06"), zone)
        assertEquals(BillStatus.Paid, s.status); assertEquals(day("2027-01-05"), s.dueDate); assertTrue(s.missed.isEmpty()); assertEquals(day("2027-02-05"), s.comingDue)
        // Paid four days before the due date is on time as well: only a payment well before its own due date is late for the one before.
        val early = BillStates.compute(november, toNovember + pay("Streamly", "2027-01-01", 199), day("2027-01-06"), zone)
        assertEquals(BillStatus.Paid, early.status); assertEquals(day("2027-01-01"), early.paidOn)
    }

    @Test fun `a due date from before the ledger's first payment is not asked for`() {
        // The bill has been running since June, and the ledger starts on 2 November. Five due dates before that cannot be judged.
        val old = bill("Streamly", 199, "2026-06-05")
        val ledger = listOf(pay("Corner Depot", "2026-11-02", 40, "Groceries"))
        val s = BillStates.compute(old, ledger, day("2026-11-10"), zone)
        assertEquals(BillStatus.Overdue, s.status); assertEquals(listOf(day("2026-11-05")), s.missed)
        assertEquals(BillStatus.Paid, BillStates.compute(old, ledger + pay("Streamly", "2026-11-05", 199), day("2026-11-10"), zone).status)
        // The day before that first due date nothing is owed yet, whatever went unread in October.
        val before = BillStates.compute(old, ledger, day("2026-11-04"), zone)
        assertEquals(BillStatus.Upcoming, before.status); assertEquals(day("2026-11-05"), before.dueDate)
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

    @Test fun `a bill is matched to its payee under any spelling of the name`() {
        // Typed as the name reads on the page; the bank writes it out in full, and a card string puts a gateway before it.
        val gym = bill("Harbour Gym", 1_500, "2026-11-03")
        val paid = listOf(pay("HARBOUR GYM PVT LTD", "2026-10-03", 1_500, "Health"), pay("PAYU*HARBOUR GYM 4471", "2026-11-03", 1_500, "Health"))
        val s = on("2026-11-10", paid, gym)
        assertEquals(BillStatus.Paid, s.status); assertEquals(2, s.history.size); assertEquals(day("2026-11-03"), s.paidOn)
        // Another payee whose name only begins the same way is not it.
        assertEquals(BillStatus.Overdue, on("2026-11-10", listOf(pay("Harbour Gymkhana Stores", "2026-11-03", 1_500, "Shopping")), gym).status)
        // The name the page shows counts as well as the bank's own text.
        val shown = pay("HRBRGYM*BLR", "2026-11-03", 1_500, "Health").copy(payee = "Harbour Gym")
        assertEquals(BillStatus.Paid, on("2026-11-10", listOf(shown), gym).status)
    }

    @Test fun `a payment made before the next cycle opened, when this one is paid, is the next one's`() {
        // Due on the 28th. November's went on the 28th, and December's on the 15th: thirteen days early, three before its cycle opens.
        val net = bill("FibreNet Broadband", 799, "2026-11-28")
        val paid = listOf(pay("FibreNet Broadband", "2026-11-28", 799, "Bills"), pay("FibreNet Broadband", "2026-12-15", 799, "Bills"))
        val s = on("2026-12-20", paid, net)
        assertEquals(BillStatus.Paid, s.status); assertEquals(day("2026-12-15"), s.paidOn); assertEquals(day("2026-12-28"), s.dueDate); assertEquals(day("2027-01-28"), s.nextDue)
        // It read "due in 8 days" on the 20th and "was due yesterday" on the 29th.
        assertEquals(BillStatus.Paid, on("2026-12-29", paid, net).status)
        // A second payment the day after the first is not next month's: it is nearer the due date already paid.
        val twice = listOf(pay("FibreNet Broadband", "2026-11-28", 799, "Bills"), pay("FibreNet Broadband", "2026-11-29", 799, "Bills"))
        assertEquals(BillStatus.Upcoming, on("2026-12-20", twice, net).status)
    }

    @Test fun `one payment is one bill's, the bill whose amount it is nearest`() {
        // Two Streamly plans are tracked, ₹299 and ₹349, both due on the 5th. One payment of ₹299 was read.
        val plans = listOf(bill("Streamly", 299, "2026-11-05", id = 1), bill("Streamly", 349, "2026-11-05", id = 2))
        val paid = listOf(pay("Streamly", "2026-11-05", 299))
        val ui = BillsUi.build(plans, paid, day("2026-11-10"), zone)
        // Both were marked paid by it, and "Paid this cycle" said ₹598.
        assertEquals(listOf(1L), ui.paid.map { it.bill.id }); assertEquals(299_00L, ui.paidMinor)
        assertEquals(listOf(2L), ui.overdue.map { it.bill.id }); assertTrue(ui.find(2)!!.history.isEmpty())
        // A second payment, of ₹349, is the other plan's.
        val both = BillsUi.build(plans, paid + pay("Streamly", "2026-11-06", 349), day("2026-11-10"), zone)
        assertEquals(listOf(2L, 1L), both.paid.map { it.bill.id }); assertEquals(648_00L, both.paidMinor)
        // A bill that is ignored takes nothing from one that is tracked.
        val ignored = BillsUi.build(listOf(plans[0].copy(status = Bill.IGNORED), plans[1]), paid, day("2026-11-10"), zone)
        assertEquals(listOf(2L), ignored.paid.map { it.bill.id })
    }

    @Test fun `a rhythm's name is read whatever its case, and one that is not known is not passed off as monthly`() {
        assertEquals(Cadence.Yearly, Cadence.of("Yearly")); assertEquals(Cadence.Quarterly, Cadence.of(" quarterly "))
        for (c in Cadence.entries) assertEquals(c, Cadence.of(c.key))
        // A name this version does not know is still counted as monthly, and the bill's line and page say that it is.
        assertNull(Cadence.read("half-yearly")); assertEquals(Cadence.Monthly, Cadence.of("half-yearly"))
        val odd = BillStates.compute(bill("Harbour Cover", 12_000, "2026-11-05").copy(cadence = "half-yearly"), emptyList(), day("2026-11-10"), zone)
        assertEquals("Read as monthly", BillWords.rhythm(odd))
        assertEquals("The rhythm stored for this bill, “half-yearly”, is not one this version knows.", BillWords.rhythmNotKnown(odd.bill))
        assertEquals("Monthly", BillWords.rhythm(on("2026-11-10"))); assertNull(BillWords.rhythmNotKnown(streamly))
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
        // Due in the next 30 days: the upcoming bill (20 Nov), the overdue one's next due date (1 Dec) and the paid one coming
        // round again (5 Dec). What is overdue, 1 November, is separate.
        assertEquals(listOf(2L, 3L, 1L), ui.dueSoon.map { it.bill.id })
        assertEquals(13_000L + 99_900L + 19_900L, ui.dueSoonMinor)
        assertEquals(1, ui.dueSoonAlreadyPaid)
        assertEquals(99_900L, ui.overdueMinor)
        assertEquals(19_900L, ui.paidMinor)
        assertEquals(day("2026-09-01"), ui.historyFrom)
        assertEquals(day("2026-11-09"), ui.historyTo)
    }
}

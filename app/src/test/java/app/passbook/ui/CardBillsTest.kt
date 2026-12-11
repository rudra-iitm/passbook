package app.passbook.ui

import app.passbook.bills.BillStatus
import app.passbook.bills.BillsUi
import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.Fixtures.zone
import app.passbook.data.Account
import app.passbook.statements.CardFacts
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bills lists what the Cards page says is still to pay on each card: the same amount, the same date, the same day it turns late. */
class CardBillsTest {
    private val today = day("2026-12-11")

    /** A card whose latest statement asks for [dueRupees] by [due]; null [dueRupees] is a card with no statement read. */
    private fun card(id: Long, name: String, dueRupees: Long?, due: String?): CardView {
        val account = Account(id, name, "card", "${4800 + id}", -30_000_00, null, "statement", null)
        if (dueRupees == null) return CardView(account, emptyList(), emptyList(), today, zone)
        val doc = StatementDoc("d$id", "e$id", "cards@kaveribank.example", "Statement", "", 0L, null, StatementDoc.READ)
        val facts = CardFacts(null, dueRupees * 100, 500_00, day("2026-11-01"), day("2026-11-30"), due?.let(::day), day("2026-11-30"), null, null)
        return CardView(account, emptyList(), listOf(doc to facts), today, zone)
    }

    @Test fun `a card with a statement still to pay is a card bill, at the Cards page's figure and date`() {
        val kaveri = card(1, "Kaveri Bank Card", 23_110, "2026-12-20")
        val b = CardBills.of(listOf(kaveri), today).single()
        assertEquals(kaveri.remainingDueMinor, b.dueMinor); assertEquals(23_110_00L, b.dueMinor)
        assertEquals(day("2026-12-20"), b.dueDate); assertEquals("4801", b.masked)
        assertEquals(BillStatus.Upcoming, b.status)
        assertEquals("due in 9 days, 20 Dec", CardBills.words(b, today))
    }

    @Test fun `only cards with something to pay are listed, the soonest first`() {
        val cards = listOf(
            card(1, "Kaveri Bank Card", 23_110, "2026-12-20"),
            card(2, "Tamarind Bank Card", 0, "2026-12-18"),        // nothing due on the statement
            card(3, "Banyan Bank Card", null, null),               // no statement read
            card(4, "Saffron Bank Card", 4_200, "2026-12-09"),     // past its date
            card(5, "Indigo Hills Bank Card", 900, null),          // the statement printed no due date
        )
        val bills = CardBills.of(cards, today)
        assertEquals(listOf("4804", "4801", "4805"), bills.map { it.masked })
        assertEquals(listOf(BillStatus.Overdue, BillStatus.Upcoming, BillStatus.Upcoming), bills.map { it.status })
        assertEquals("was due 2 days ago, 9 Dec", CardBills.words(bills[0], today))
        assertEquals("due date not printed on the statement", CardBills.words(bills[2], today))
        // Late on Bills the same day it is late on Cards.
        for (v in cards) assertEquals(v.name, v.standing == CardStanding.Overdue, bills.any { it.masked == v.account.masked && it.status == BillStatus.Overdue })
    }

    @Test fun `a card bill turns late the day after its date, as every bill does`() {
        fun status(on: String): BillStatus { val t = day(on); return CardBills.of(listOf(card(1, "Kaveri Bank Card", 23_110, "2026-12-20").let { CardView(it.account, it.rows, it.statements, t, zone) }), t).single().status }
        assertEquals(BillStatus.DueToday, status("2026-12-20"))
        assertEquals(BillStatus.Overdue, status("2026-12-21"))
    }

    private fun ui(vararg bills: app.passbook.bills.Bill) = BillsUi.build(bills.toList(), listOf(pay("Streamly", "2026-11-05", 199)), today, zone)

    @Test fun `the top of Bills never says nothing is due while a card bill is`() {
        val cards = CardBills.of(listOf(card(1, "Kaveri Bank Card", 23_110, "2026-12-20")), today)
        val lines = BillsTop.lines(ui(), cards)
        assertEquals(listOf("Card bills are separate: ₹23,110 on 1 card, listed below."), lines)
        assertTrue(lines.none { "Nothing due" in it })
        // With no card bill it is the plain line it was.
        assertEquals(listOf("Nothing due until 10 Jan 2027"), BillsTop.lines(ui(), emptyList()))
    }

    @Test fun `with a bill overdue the top does not say that no bill is due`() {
        // Streamly was paid on 5 November and was due again on 5 December.
        val late = ui(bill("Streamly", 199, "2026-12-05"))
        assertEquals(listOf(1L), late.overdue.map { it.bill.id }); assertTrue(late.dueSoon.isEmpty())
        assertEquals("No new bill due", BillsTop.headline(late))
        assertEquals(listOf("1 overdue bill is listed below."), BillsTop.lines(late, emptyList()))
        assertEquals("No tracked bill due", BillsTop.headline(ui()))
        assertNull(BillsTop.headline(ui(bill("Streamly", 199, "2026-12-15"))))
    }

    @Test fun `with tracked bills due, the card bills are named beside the figure and not added to it`() {
        val tracked = ui(bill("Streamly", 199, "2026-12-15"))
        val cards = CardBills.of(listOf(card(1, "Kaveri Bank Card", 23_110, "2026-12-20"), card(4, "Saffron Bank Card", 4_200, "2026-12-09")), today)
        assertEquals(199_00L, tracked.dueSoonMinor)
        assertEquals(listOf("1 bill · to 10 Jan 2027", "Card bills are separate: ₹27,310 on 2 cards, listed below."), BillsTop.lines(tracked, cards))
    }
}

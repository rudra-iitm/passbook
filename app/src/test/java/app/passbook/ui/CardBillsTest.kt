package app.passbook.ui

import app.passbook.bills.BillStatus
import app.passbook.bills.BillsUi
import app.passbook.bills.Fixtures.bill
import app.passbook.bills.Fixtures.day
import app.passbook.bills.Fixtures.monthly
import app.passbook.bills.Fixtures.pay
import app.passbook.bills.RegularPayments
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

    // ₹12,000 has gone from the bank to the Kaveri card on the 18th of each month, filed as a card payment.
    private val toCard = monthly("Kaveri Bank Card", 8..11, 18, 12_000, "Card payment").map { it.copy(categoryKind = "transfer", categorySource = "match") }

    @Test fun `a card's bill tracked from the payments made to the card is not among the tracked bills or the regular payments`() {
        // The owner added the suggestion "Kaveri Bank Card ₹12,000 Monthly" as a bill.
        val ui = BillsUi.build(listOf(bill("Kaveri Bank Card", 12_000, "2026-11-18")), toCard, today, zone)
        // It stood under Upcoming at ₹12,000 and was the figure at the top, "1 bill · to 10 Jan 2027", beside the card's own statement.
        assertTrue(ui.sections.isEmpty()); assertTrue(ui.dueSoon.isEmpty()); assertEquals(0L, ui.dueSoonMinor)
        assertEquals("No tracked bill due", BillsTop.headline(ui))
        // The bill is still there to open, and Regular money does not count it: it was ₹1,44,000 a year in "Together these come to".
        assertEquals(1L, ui.find(1)?.bill?.id); assertEquals(listOf(1L), ui.active.map { it.bill.id })
        assertTrue(RegularPayments.of(emptyList(), ui.active).isEmpty())
    }

    @Test fun `a card's bill is listed once, from its statement, or with none read from the bill tracked on its payments`() {
        val kaveri = bill("Kaveri Bank Card", 12_000, "2026-11-18")
        val tracked = BillsUi.build(listOf(kaveri), toCard, today, zone)
        assertEquals(listOf(1L), tracked.cardSide.map { it.bill.id }); assertTrue(tracked.tracked.isEmpty())
        // With the card's statement read there is one row, the statement's ₹12,400, and the tracked bill is only named under it.
        val statement = CardBills.of(listOf(card(1, "Kaveri Bank Card", 12_400, "2026-12-20")), today)
        val both = CardBills.listed(tracked, statement)!!
        assertEquals(listOf(12_400_00L), both.bills.map { it.dueMinor }); assertNull(both.bills.single().billId)
        assertEquals(listOf(1L), both.aside.map { it.bill.id }); assertEquals(CardBills.FROM_STATEMENTS, both.note)
        assertEquals("You track this from payments made to the card. The card's statement is listed instead.", CardBills.asideWords(both.aside.single(), true, today))
        // The top is then true: no tracked bill is in the figure, and the card bill beside it is the statement's.
        assertEquals(listOf("Card bills are separate: ₹12,400 on 1 card, listed below."), BillsTop.lines(tracked, both.bills))
        // With no statement read the tracked bill is the card's one line, at what is expected on the 18th.
        val alone = CardBills.listed(tracked, emptyList())!!
        val row = alone.bills.single()
        assertEquals(12_000_00L, row.dueMinor); assertEquals(1L, row.billId); assertEquals(BillStatus.Upcoming, row.status)
        assertEquals("due in 7 days, 18 Dec", CardBills.words(row, today)); assertTrue(alone.aside.isEmpty()); assertEquals(CardBills.FROM_PAYMENTS, alone.note)
        assertEquals(listOf("Card bills are separate: ₹12,000 on 1 card, listed below."), BillsTop.lines(tracked, alone.bills))
        // Once paid for the month it is named as paid, with no amount still asked for.
        val paid = BillsUi.build(listOf(kaveri), toCard + pay("Kaveri Bank Card", "2026-12-10", 12_000, "Card payment"), today, zone)
        val settled = CardBills.listed(paid, emptyList())!!
        assertTrue(settled.bills.isEmpty()); assertEquals("Tracked from payments made to the card · paid 10 Dec", CardBills.asideWords(settled.aside.single(), false, today))
        // With no card bill of either kind there is no section.
        assertNull(CardBills.listed(ui(), emptyList()))
    }

    @Test fun `a suggestion made from payments to a card is kept apart from the others`() {
        val found = BillsUi.build(emptyList(), toCard + listOf(pay("Streamly", "2026-10-05", 199), pay("Streamly", "2026-11-05", 199)), today, zone)
        assertEquals(listOf("Streamly"), found.suggestions.map { it.name })
        assertEquals(listOf("Kaveri Bank Card"), found.cardSuggestions.map { it.name }); assertEquals("Card bill", found.cardSuggestions.single().tag)
    }

    @Test fun `Overdue now does not say None above a card bill that is late`() {
        // The Saffron card asked for ₹4,200 by 9 December. No tracked bill is late.
        val saffron = CardBills.of(listOf(card(4, "Saffron Bank Card", 4_200, "2026-12-09")), today)
        assertEquals("1 card bill", BillsTop.overdueNow(ui(), saffron))          // it said "None", above the row in red
        assertEquals("None", BillsTop.overdueNow(ui(), CardBills.of(listOf(card(1, "Kaveri Bank Card", 23_110, "2026-12-20")), today)))
        val late = ui(bill("Streamly", 199, "2026-12-05"))
        assertEquals("₹199", BillsTop.overdueNow(late, emptyList()))
        assertEquals("₹199, and 1 card bill", BillsTop.overdueNow(late, saffron))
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
        // Harbour Cover is paid every three months. It was due on 5 December and is not due again until March.
        val late = ui(bill("Harbour Cover", 4_500, "2026-12-05", app.passbook.bills.Cadence.Quarterly))
        assertEquals(listOf(1L), late.overdue.map { it.bill.id }); assertTrue(late.dueSoon.isEmpty())
        assertEquals("No new bill due", BillsTop.headline(late))
        assertEquals(listOf("1 overdue bill is listed below."), BillsTop.lines(late, emptyList()))
        // A monthly bill overdue since the 5th is due again on 5 January, inside the period: the figure is that payment.
        val monthly = ui(bill("Streamly", 199, "2026-12-05"))
        assertEquals(listOf(1L), monthly.overdue.map { it.bill.id }); assertEquals(199_00L, monthly.overdueMinor)
        assertNull(BillsTop.headline(monthly)); assertEquals(199_00L, monthly.dueSoonMinor)
        assertEquals(listOf("1 bill · to 10 Jan 2027"), BillsTop.lines(monthly, emptyList()))
        assertEquals("No tracked bill due", BillsTop.headline(ui()))
        assertNull(BillsTop.headline(ui(bill("Streamly", 199, "2026-12-15"))))
    }

    @Test fun `a weekly bill is counted at each of its days in the period`() {
        // The milk round is ₹250 every Monday, and this week's is paid. The top read ₹250, "1 bill".
        val milk = BillsUi.build(listOf(bill("Milk Round", 250, "2026-12-07", app.passbook.bills.Cadence.Weekly)), listOf(pay("Milk Round", "2026-12-07", 250, "Groceries")), today, zone)
        assertEquals(listOf("2026-12-14", "2026-12-21", "2026-12-28", "2027-01-04").map(::day), milk.dueSoon.single().dueBy(today.plusDays(BillsUi.HORIZON_DAYS)))
        assertEquals(4, milk.dueSoonPayments); assertEquals(1_000_00L, milk.dueSoonMinor)
        assertEquals(listOf("4 payments on 1 bill · to 10 Jan 2027"), BillsTop.lines(milk, emptyList()))
    }

    @Test fun `with tracked bills due, the card bills are named beside the figure and not added to it`() {
        val tracked = ui(bill("Streamly", 199, "2026-12-15"))
        val cards = CardBills.of(listOf(card(1, "Kaveri Bank Card", 23_110, "2026-12-20"), card(4, "Saffron Bank Card", 4_200, "2026-12-09")), today)
        assertEquals(199_00L, tracked.dueSoonMinor)
        assertEquals(listOf("1 bill · to 10 Jan 2027", "Card bills are separate: ₹27,310 on 2 cards, listed below."), BillsTop.lines(tracked, cards))
    }
}

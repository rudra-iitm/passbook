package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.TxnRow
import app.passbook.statements.CardFacts
import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One card as the Cards page and its own page say it: the figure on its face and the day that figure is true on, the share of its
 * limit in use, and the page's total. The card, the bank, the shops and every amount are invented; times are Indian, and today is
 * 10 December 2026.
 */
class CardViewTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 10)
    private var next = 0L
    private fun at(day: String, time: String = "12:00") = LocalDateTime.parse("${day}T$time").atZone(zone).toInstant().toEpochMilli()

    private fun row(day: String, rupees: Long, payee: String, category: String = "Shopping", kind: String = "expense", account: String = "Malabar Card", masked: String = "7716", time: String = "12:00") =
        TxnRow(++next, at(day, time), rupees * 100, payee, null, category, kind, account, masked, false, day.take(7), payee, null, "CARD")

    private val doc = StatementDoc("d1", "e1", "cards@malabar.example", "Statement", "", 0L, null, StatementDoc.READ)
    /** The statement for 1 to 30 November, due on 20 December, with a limit of ₹1,50,000. */
    private fun statement(dueRupees: Long) = doc to CardFacts("Malabar Card", dueRupees * 100, 1_200_00, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
        LocalDate.of(2026, 12, 20), LocalDate.of(2026, 11, 30), 150_000_00, null)
    private fun card(paise: Long?, asOf: Long?, id: Long = 3, name: String = "Malabar Card", masked: String = "7716") = Account(id, name, "card", masked, paise, asOf, "statement plus alerts since", null)

    @Test fun theFigureOnTheCardIsDatedAsTheLedgerDatedIt() {
        // The statement to 30 November says ₹23,110 is due. ₹531 was spent on 1 December and the balance counts it: ₹23,641. The
        // ledger dates a balance to the newest payment it counts, so the account's own date is 1 December, 14:05.
        val spent = row("2026-12-01", -531, "Corner Depot", time = "14:05")
        val v = CardView(card(-23_641_00, spent.postedAt), listOf(row("2026-11-12", -900, "Brindle Books"), spent), listOf(statement(23_110)), today, zone)
        assertEquals(23_641_00L, v.owedMinor)
        // What is due and what is unbilled still add up to what is outstanding: the figure the pager, Home and net worth use.
        assertEquals(23_110_00L, v.remainingDueMinor); assertEquals(531_00L, v.unbilledMinor)
        assertEquals(v.owedMinor, v.remainingDueMinor + v.unbilledMinor)
        // The page says the ledger's day and nothing else.
        assertEquals(spent.postedAt, v.owedAsOf)
        assertEquals("Outstanding · as of 1 Dec", v.heroLabel)
    }

    /**
     * A row the balance does not hold never moves the day. The page used to take the newest row on the card, and the newest bill
     * paid into it from a bank, whatever the balance was made of: the amount stayed and the day moved, to one the figure was never
     * true on.
     */
    @Test fun aRowTheBalanceDoesNotHoldDoesNotMoveTheDay() {
        val closed = at("2026-11-30", "23:59")
        // A ₹2,000 purchase the owner typed in on 8 December: a typed-in row changes no balance.
        val typedIn = row("2026-12-08", -2_000, "Brindle Books").copy(id = app.passbook.data.Manual.BASE + 1)
        val a = CardView(card(-23_110_00, closed), listOf(typedIn), listOf(statement(23_110)), today, zone)
        assertEquals(closed, a.owedAsOf); assertEquals("Outstanding · as of 30 Nov", a.heroLabel)
        // A balance the owner entered on the morning of the 5th, and ₹4,000 paid to the card from Kaveri Bank on the 9th: a balance
        // the owner entered does not take a later bill off, so it is still the figure of the 5th.
        val entered = at("2026-12-05", "09:00")
        val paid = row("2026-12-09", -4_000, "Malabar Card ··7716", "Card payment", "transfer", account = "Kaveri Bank Savings", masked = "4821", time = "18:00")
        val b = CardView(Account(3, "Malabar Card", "card", "7716", -10_000_00, entered, "the balance you entered", null), emptyList(), listOf(statement(23_110)), today, zone, listOf(paid))
        assertEquals(entered, b.owedAsOf); assertEquals("Outstanding · as of 5 Dec", b.heroLabel)
        // The bill still counts towards what the statement asked for: only the day of the figure is not its day.
        assertEquals(19_110_00L, b.remainingDueMinor)
        // A payment the statement does not list, which the owner chose to count all the same: counted in spending, not in the balance.
        val countedAnyway = row("2026-12-02", -750, "Lantern Cabs", "Transport").copy(countedByYou = true)
        val c = CardView(card(-23_110_00, closed), listOf(countedAnyway), listOf(statement(23_110)), today, zone)
        assertEquals(closed, c.owedAsOf); assertEquals("Outstanding · as of 30 Nov", c.heroLabel)
    }

    @Test fun aBalanceNewerThanEveryPaymentKeepsItsOwnDate() {
        // The bank stated the balance on 9 December; the last payment on the card was on the 3rd.
        val rows = listOf(row("2026-12-03", -2_499, "Brindle Books"))
        assertEquals("Outstanding · as of 9 Dec", CardView(card(-25_609_00, at("2026-12-09", "09:00")), rows, listOf(statement(23_110)), today, zone).heroLabel)
        // In credit, the card holds money for its owner, and that figure is dated the same way.
        assertEquals("Held for you · as of 9 Dec", CardView(card(1_500_00, at("2026-12-09", "09:00")), rows, emptyList(), today, zone).heroLabel)
        // With no balance known there is no figure, so there is no day to give it, whatever is on the card.
        val unknown = CardView(card(null, null), rows, emptyList(), today, zone)
        assertNull(unknown.owedAsOf); assertEquals("Outstanding", unknown.heroLabel)
    }

    @Test fun totalOutstandingIsNotKnownWhenNoCardsBalanceIs() {
        val unknown = CardView(card(null, null), emptyList(), emptyList(), today, zone)
        // Nothing known is not nothing owed: the pager says "Not known yet" for a figure that is null, as Home's cards widget does.
        assertNull(CardView.outstandingShownMinor(listOf(unknown)))
        assertEquals(cardsOwedMinor(listOf(unknown.account)), CardView.outstandingShownMinor(listOf(unknown)))
        assertEquals(listOf<Pair<String, Long?>>("Total outstanding" to null, "Due" to null, "Unbilled" to null), CardView.summary(listOf(unknown)))
        // One known balance is enough for a figure; the card with none is left out of it, as Home's widget leaves it out.
        val known = CardView(card(-41_870_50, at("2026-12-09"), 4, "Larch Card", "8043"), emptyList(), emptyList(), today, zone)
        assertEquals(41_871_00L, CardView.outstandingShownMinor(listOf(unknown, known)))
        assertEquals(cardsOwedMinor(listOf(unknown.account, known.account)), CardView.outstandingShownMinor(listOf(unknown, known)))
        // A card that owes nothing is a known nothing.
        val clear = CardView(card(0, at("2026-12-09")), emptyList(), emptyList(), today, zone)
        assertEquals(0L, CardView.outstandingShownMinor(listOf(clear)))
        // With no card at all nothing is owed. (The page says "No cards yet" there and shows no pager.)
        assertEquals(0L, CardView.outstandingShownMinor(emptyList()))
    }

    @Test fun theShareOfTheLimitInUseIsRoundedNotCut() {
        // ₹23,641 of a ₹1,50,000 limit is 15.76 percent: 16, not 15.
        assertEquals(16, CardView(card(-23_641_00, at("2026-12-01")), emptyList(), listOf(statement(23_110)), today, zone).utilisedPercent)
        // ₹22,724 is 15.15 percent: 15.
        assertEquals(15, CardView(card(-22_724_00, at("2026-12-01")), emptyList(), listOf(statement(22_724)), today, zone).utilisedPercent)
        // Over the limit is said as it is; a card in credit uses none of it; with no limit printed there is no share to say.
        assertEquals(104, CardView(card(-156_000_00, at("2026-12-01")), emptyList(), listOf(statement(23_110)), today, zone).utilisedPercent)
        assertEquals(0, CardView(card(2_000_00, at("2026-12-01")), emptyList(), listOf(statement(0)), today, zone).utilisedPercent)
        assertNull(CardView(card(-23_641_00, at("2026-12-01")), emptyList(), emptyList(), today, zone).utilisedPercent)
        // Half goes up.
        assertEquals(1, percentHalfUp(1, 200)); assertEquals(0, percentHalfUp(1, 201))
        assertEquals(65, percentHalfUp(649, 1_000)); assertEquals(64, percentHalfUp(644, 1_000))
        assertEquals(0, percentHalfUp(5, 0))
    }

    @Test fun aPurchaseTodayIsDueAboutAMonthAfterTheLastDueDate() {
        assertEquals("20 Jan" to "in 41 days", boughtTodayDue(LocalDate.of(2026, 12, 20), today))
        assertEquals("20 Jan" to "in 1 day", boughtTodayDue(LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 19)))
        assertNull(boughtTodayDue(LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 20)))
    }

    @Test fun theStatementBarsAreNamedForTheEye() {
        assertEquals("Last 2 statements", statementBarsCaption(2))
        assertEquals("Last 6 statements", statementBarsCaption(6))
    }
}

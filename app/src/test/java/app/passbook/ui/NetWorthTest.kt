package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The arithmetic behind the net worth figure. Every name and amount is invented. */
class NetWorthTest {
    private fun account(id: Long, kind: String, rupees: Long?) = Account(id, if (kind == "card") "Axis Bank Card" else "Axis Bank", kind, "${4000 + id}", rupees?.let { it * 100 }, null, null, null)

    @Test fun aCardInCreditIsNotDebtButMoneyYouHave() {
        // One card owes ₹40,000; another has ₹1,500 in credit after a refund. The bank holds ₹1,00,000.
        val accounts = listOf(account(1, "bank", 100_000), account(2, "card", -40_000), account(3, "card", 1_500))
        assertEquals(4_000_000L, NetWorth.owedMinor(accounts))
        assertEquals(150_000L, NetWorth.cardCreditMinor(accounts))
        val n = NetWorth.of(accounts, InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(10_000_000L + 150_000L - 4_000_000L, n.totalMinor)
    }

    private val today = LocalDate.of(2026, 11, 14)
    private fun buy(id: String, scheme: String, rupees: Long, units: String) = FundBuy(id, scheme, rupees * 100, units, "0", 1_000L, "")
    private fun price(scheme: String, nav: String?, date: String?) = FundPrice(scheme, "1001", "x", nav, date, if (nav != null) 5_000L else null, FundPrice.OK, 6_000L, null)

    @Test fun aFundWithAnOldPriceIsValuedAtThatPriceAndSaidToBe() {
        val buys = listOf(buy("a", "Zenith Flexi Cap Fund Direct Growth", 1_000, "10"), buy("b", "Orbit Small Cap Fund Direct Growth", 2_000, "20"), buy("c", "Nova Index Fund Direct Growth", 500, "5"))
        val prices = listOf(price("Zenith Flexi Cap Fund Direct Growth", "110", "2026-11-13"),   // current
            price("Orbit Small Cap Fund Direct Growth", "105", "2026-10-01"))                       // six weeks old; Nova has no price at all
        val v = InvestedValue.of(Valuation.portfolio(buys, prices, today))
        assertEquals(110_000L + 210_000L, v.valueMinor)       // the old price is used, not dropped
        assertEquals(1, v.olderPrice); assertEquals(1, v.notValued)
    }

    @Test fun theInvestmentsHeadlineIsItsRowsAddedUpAndNetWorthsInvested() {
        // Zenith at yesterday's price, Orbit at a price six weeks old, Nova with no price at all.
        val buys = listOf(buy("a", "Zenith Flexi Cap Fund Direct Growth", 1_000, "10"), buy("b", "Orbit Small Cap Fund Direct Growth", 2_000, "20"), buy("c", "Nova Index Fund Direct Growth", 500, "5"))
        val prices = listOf(price("Zenith Flexi Cap Fund Direct Growth", "110", "2026-11-13"), price("Orbit Small Cap Fund Direct Growth", "105", "2026-10-01"))
        val p = Valuation.portfolio(buys, prices, today)
        val headline = PortfolioFigures.headlineMinor(p)                 // the Investments page and Home's investments tile
        assertEquals("the rows under it", Rounded.total(PortfolioFigures.rows(p).filterNotNull()), headline)
        assertEquals("net worth's Invested", InvestedValue.of(p).valueMinor, headline)
        assertEquals(110_000L + 210_000L, headline)                         // the old price counted, not dropped
        assertEquals("1 fund at its price as of 1 Oct", PortfolioFigures.olderNote(p, today))   // and said, with its date
        assertEquals(1, InvestedValue.of(p).olderPrice); assertEquals(1, InvestedValue.of(p).notValued)
    }

    @Test fun withNoBalanceKnownNothingIsShownAsNothing() {
        // One bank account whose alerts never stated a balance, and nothing invested.
        val n = NetWorth.of(listOf(account(1, "bank", null)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(true, n.balanceUnknown)
        assertEquals(listOf(null, 0L, 0L), n.tiles().map { it.second })              // In bank is unknown, not ₹0; nothing invested, no cards
        assertEquals("Balance not known yet", NetWorth.UNKNOWN_TITLE)
        assertEquals("Your bank's alerts did not state a balance. Enter it once, or add a statement.", NetWorth.UNKNOWN_WHY)
        assertEquals(1L, n.firstUnknownAccount)
    }

    @Test fun oneKnownBalanceIsEnoughForAFigure() {
        val n = NetWorth.of(listOf(account(1, "bank", null), account(2, "bank", 5_000)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(false, n.balanceUnknown)
        assertEquals(500_000L, n.tiles().first().second)
    }

    @Test fun theCardsPageHomeAndNetWorthSayTheSameIsOwed() {
        // Card A owes ₹10,000; card B is ₹2,000 in credit after a refund, with a ₹1,00,000 limit printed on its statement.
        // Only A's ₹10,000 is owed, and the Cards page, Home's cards widget and net worth must all say so.
        val a = account(2, "card", -10_000); val b = account(3, "card", 2_000)
        val accounts = listOf(account(1, "bank", 50_000), a, b)
        val zone = java.time.ZoneId.of("Asia/Kolkata"); val day = LocalDate.of(2026, 3, 20)
        val doc = app.passbook.statements.StatementDoc("d1", "e1", "cards@axisbank.com", "Statement", "", 0L, null, app.passbook.statements.StatementDoc.READ)
        val facts = app.passbook.statements.CardFacts(null, 0L, 0L, LocalDate.of(2026, 2, 2), LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 21), LocalDate.of(2026, 3, 1), 10_000_000L, null)
        val views = listOf(CardView(a, emptyList(), emptyList(), day, zone), CardView(b, emptyList(), listOf(doc to facts), day, zone))
        val n = NetWorth.of(accounts, InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(1_000_000L, n.owedShownMinor)
        assertEquals("Cards page, Total outstanding", n.owedShownMinor, CardView.outstandingMinor(views))
        assertEquals("Home, cards widget", n.owedShownMinor, cardsOwedMinor(listOf(a, b)))
        // Card B owes nothing and uses none of its limit; what it holds for the owner is shown in its place. Card A holds nothing.
        assertEquals(0L, views[1].owedMinor); assertEquals(0f, views[1].utilisation); assertEquals(200_000L, views[1].heldMinor)
        assertEquals(1_000_000L, views[0].owedMinor); assertNull(views[0].heldMinor)
        assertEquals(200_000L, n.cardCreditMinor)
    }

    @Test fun aCardWhoseDebtIsUnknownShowsNoFigure() {
        val n = NetWorth.of(listOf(account(1, "bank", 5_000), account(2, "card", null)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(false, n.balanceUnknown)
        assertEquals(listOf(500_000L, 0L, null), n.tiles().map { it.second })
    }
}

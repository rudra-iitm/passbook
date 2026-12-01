package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.FundBuy
import app.passbook.prices.FundPrice
import app.passbook.prices.Valuation
import org.junit.Assert.assertEquals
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

    @Test fun aCardWhoseDebtIsUnknownShowsNoFigure() {
        val n = NetWorth.of(listOf(account(1, "bank", 5_000), account(2, "card", null)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(false, n.balanceUnknown)
        assertEquals(listOf(500_000L, 0L, null), n.tiles().map { it.second })
    }
}

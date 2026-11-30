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
}

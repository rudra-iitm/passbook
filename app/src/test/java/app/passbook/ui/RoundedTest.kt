package app.passbook.ui

import app.passbook.data.Account
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A total shown beside its parts is the sum of the parts as shown, so the figures on screen always add up to the rupee.
 * Every amount here is chosen so that rounding each part and rounding the exact sum differ by ₹1.
 */
class RoundedTest {
    @Test fun aPartIsRoundedAsTheScreenShowsIt() {
        assertEquals(1_707_800L, Rounded.of(1_707_750L))    // ₹17,077.50 is shown as ₹17,078
        assertEquals(956_500L, Rounded.of(956_450L))         // ₹9,564.50 is shown as ₹9,565
        assertEquals(-4_000L, Rounded.of(-3_950L))           // −₹39.50 is shown as −₹40
        assertEquals(1_200L, Rounded.of(1_249L))
    }

    @Test fun twoFundsAddUpToTheTotalShownBesideThem() {
        // ₹17,077.50 + ₹9,564.50 = ₹26,642.00 exactly, but the rows read 17,078 and 9,565.
        val funds = listOf(1_707_750L, 956_450L)
        assertEquals(2_664_200L, funds.sum())
        assertEquals(2_664_300L, Rounded.total(funds))
        assertEquals(Money.rupees(Rounded.of(1_707_750L)) + Money.rupees(Rounded.of(956_450L)), Money.rupees(Rounded.total(funds)))
    }

    @Test fun signedPartsSubtractAsShown() {
        // ₹50,000.50 in bank less ₹10,000.50 on a card: shown as 50,001 and 10,001, so the total shown is 40,000.
        assertEquals(4_000_000L, Rounded.total(5_000_050L, -1_000_050L))
    }

    private fun account(id: Long, kind: String, minor: Long?) = Account(id, "Axis Bank" + if (kind == "card") " Card" else "", kind, "${4000 + id}", minor, null, null, null)

    @Test fun netWorthShownIsInBankPlusInvestedLessOnCardsAsShown() {
        // Two bank accounts of ₹30,000.50 and ₹20,000.50 (shown 30,001 and 20,001), invested ₹17,077.50 and ₹9,564.50
        // (17,078 and 9,565), a card owing ₹5,000.50 (5,001). Exact: 50,001 + 26,642 − 5,000.50 = 71,642.50, shown 71,643.
        // As shown, part by part: 50,002 + 26,643 − 5,001 = 71,644.
        val accounts = listOf(account(1, "bank", 3_000_050), account(2, "bank", 2_000_050), account(3, "card", -500_050))
        val n = NetWorth.of(accounts, InvestedValue(1_707_750L + 956_450L, 0, 0, parts = listOf(1_707_750L, 956_450L)), "purchases read from email", emptyList())
        assertEquals(5_000_200L, n.bankShownMinor)
        assertEquals(2_664_300L, n.investedShownMinor)
        assertEquals(500_100L, n.owedShownMinor)
        assertEquals(n.bankShownMinor + n.investedShownMinor - n.owedShownMinor, n.totalShownMinor)
        assertEquals(7_164_400L, n.totalShownMinor)
        // The exact figures are unchanged.
        assertEquals(5_000_100L + 2_664_200L - 500_050L, n.totalMinor)
    }

    @Test fun cardCreditCountsAsShownToo() {
        val accounts = listOf(account(1, "bank", 1_000_050), account(2, "card", 15_050))
        val n = NetWorth.of(accounts, InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(1_000_100L + 15_100L, n.totalShownMinor)
    }
}

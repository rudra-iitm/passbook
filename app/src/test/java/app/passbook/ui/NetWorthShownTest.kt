package app.passbook.ui

import app.passbook.data.Account
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Net worth and the parts drawn under it add up to the rupee, whatever the paise. Every name and amount is invented, and most are
 * chosen so that rounding the exact total on its own would land ₹1 away from the parts as they read.
 */
class NetWorthShownTest {
    /** A figure as the screen reads it: whole rupees, with its sign. */
    private fun read(minor: Long) = (if (minor < 0) -1 else 1) * Money.rupees(minor)
    private fun account(id: Long, kind: String, minor: Long?) = Account(id, if (kind == "card") "Kaveri Bank Card" else "Kaveri Bank", kind, "${4000 + id}", minor, null, null, null)

    @Test fun theHeadlineIsThePartsAsTheyReadNotTheExactTotalRounded() {
        // ₹100.50 in bank, ₹200.50 invested, ₹50.49 on cards read 101, 201 and 50, so the headline is 252. The exact ₹250.51 reads 251.
        val s = NetWorthShown.of(listOf(100_50L), listOf(200_50L), listOf(50_49L))
        assertEquals(listOf(101_00L, 201_00L, 50_00L), listOf(s.bankMinor, s.investedMinor, s.owedMinor))
        assertEquals(252_00L, s.totalMinor)
        assertEquals(251L, Money.rupees(100_50L + 200_50L - 50_49L))
    }

    @Test fun everyMixOfPaiseAddsUpOnScreen() {
        val paise = listOf(0L, 1L, 49L, 50L, 51L, 99L)
        for (a in paise) for (b in paise) for (i in paise) for (o in paise) for (h in paise) {
            val s = NetWorthShown.of(listOf(72_000_00L + a, 3_100_00L + b), listOf(1_25_000_00L + i), listOf(4_200_00L + o), 90_00L + h)
            // What the eye adds up: In bank + Invested + held on cards − On cards, each as it reads, is the headline as it reads.
            assertEquals("paise $a $b $i $o $h", read(s.bankMinor) + read(s.investedMinor) + read(s.heldOnCardsMinor) - read(s.owedMinor), read(s.totalMinor))
            assertEquals(s.totalMinor, s.lines().sumOf { it.second })
            // Whole rupees throughout, so nothing is rounded a second time when it is drawn.
            assertEquals(listOf(0L, 0L, 0L, 0L, 0L), listOf(s.bankMinor, s.investedMinor, s.owedMinor, s.heldOnCardsMinor, s.totalMinor).map { it % 100 })
        }
    }

    @Test fun aPartIsItsOwnRowsAsTheyRead() {
        // Two accounts of ₹30,000.50 and ₹20,000.50 are listed as 30,001 and 20,001, so "In bank" is 50,002 and not the 50,001 their sum rounds to.
        assertEquals(50_002_00L, NetWorthShown.of(listOf(30_000_50L, 20_000_50L)).bankMinor)
        assertEquals(50_001L, Money.rupees(30_000_50L + 20_000_50L))
    }

    @Test fun anOverdrawnAccountAndANetWorthBelowZeroAddUpToo() {
        // An account overdrawn by ₹100.50 reads −101; with ₹50.50 invested (51) the headline is −50.
        val overdrawn = NetWorthShown.of(listOf(-100_50L), listOf(50_50L))
        assertEquals(-101_00L, overdrawn.bankMinor); assertEquals(-50_00L, overdrawn.totalMinor)
        // ₹10.50 in bank (11) against ₹500.49 on cards (500): −489, where the exact −₹489.99 would read −490.
        val owing = NetWorthShown.of(listOf(10_50L), owedParts = listOf(500_49L))
        assertEquals(-489_00L, owing.totalMinor)
        assertEquals(490L, Money.rupees(10_50L - 500_49L))
        assertEquals(owing.totalMinor, owing.lines().sumOf { it.second })
    }

    @Test fun nothingAtAllIsNothing() {
        val none = NetWorthShown.of()
        assertEquals(0L, none.totalMinor)
        assertEquals(listOf("In bank" to 0L, "Investments" to 0L, "On cards" to 0L), none.lines())
        // Parts of exactly nothing, and of less than half a rupee, read ₹0 and count as nothing.
        val dust = NetWorthShown.of(listOf(0L, 49L), listOf(0L), listOf(49L))
        assertEquals(0L, dust.totalMinor)
        assertNull(none.heldNote())
    }

    @Test fun whatACardHoldsForYouIsALineOfItsOwnSoTheLinesStillAddUp() {
        // ₹1,000.50 in bank and a card ₹150.50 in credit after a refund: the headline is 1,001 + 151, and the 151 is said, not hidden.
        val s = NetWorthShown.of(listOf(1_000_50L), heldOnCardsMinor = 150_50L)
        assertEquals(1_152_00L, s.totalMinor)
        assertEquals(listOf("In bank" to 1_001_00L, "Investments" to 0L, "Held for you on cards" to 151_00L, "On cards" to 0L), s.lines())
        assertEquals("Includes ₹151 held for you on cards", s.heldNote())
    }

    @Test fun homesTilesAndHeadlineComeFromTheSameFigures() {
        // Two accounts, two funds, a card that owes and a card in credit, all with awkward paise.
        val accounts = listOf(account(1, "bank", 30_000_50L), account(2, "bank", 20_000_50L), account(3, "card", -5_000_50L), account(4, "card", 150_50L))
        val n = NetWorth.of(accounts, InvestedValue(17_077_50L + 9_564_50L, 0, 0, parts = listOf(17_077_50L, 9_564_50L)), "purchases read from email", emptyList())
        val (bank, invested, cards) = n.tiles().map { it.second!! }
        assertEquals(listOf(50_002_00L, 26_643_00L, 5_001_00L), listOf(bank, invested, cards))
        // The three tiles and the line under the headline are everything Home shows, and they are the headline.
        assertEquals(n.totalShownMinor, bank + invested - cards + n.shown.heldOnCardsMinor)
        assertEquals(71_795_00L, n.totalShownMinor)
        assertEquals("Includes ₹151 held for you on cards", n.shown.heldNote())
        // The exact figure is untouched.
        assertEquals(50_001_00L + 26_642_00L + 150_50L - 5_000_50L, n.totalMinor)
    }

    @Test fun withNoCardInCreditNothingMoreIsSaid() {
        val n = NetWorth.of(listOf(account(1, "bank", 9_999_50L), account(2, "card", -400_49L)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertNull(n.shown.heldNote())
        assertEquals(10_000_00L - 400_00L, n.totalShownMinor)
    }

    @Test fun whatTheFigureLeavesOutIsSaidUnderItInTheSameWordsOnEveryPage() {
        fun worth(older: Int, notValued: Int) = NetWorth.of(listOf(account(1, "bank", 1_000_00L)), InvestedValue(5_000_00L, older, notValued), "purchases read from email", emptyList())
        // Home and the net worth page both draw this line under the headline, so neither can show the figure with nothing beside it.
        assertEquals("Investments: 2 holdings not valued", worth(0, 2).headlineNote())
        assertEquals("Investments: includes 1 holding at an older price; 1 holding not valued", worth(1, 1).headlineNote())
        assertNull(worth(0, 0).headlineNote())
    }

    @Test fun twoCardsInCreditAddUpAsTheirOwnRowsRead() {
        // ₹10.50 and ₹20.50 held on two cards read ₹11 and ₹21 on the Cards page: ₹32. Added first and rounded once they would read ₹31,
        // and the line here would be a rupee short of the rows it stands for.
        val n = NetWorth.of(listOf(account(1, "bank", 1_000_00L), account(2, "card", 10_50L), account(3, "card", 20_50L)), InvestedValue(0, 0, 0), "purchases read from email", emptyList())
        assertEquals(32_00L, n.shown.heldOnCardsMinor)
        assertEquals(1_032_00L, n.totalShownMinor)
        assertEquals(n.totalShownMinor, n.shown.lines().sumOf { it.second })
        assertEquals("Includes ₹32 held for you on cards", n.shown.heldNote())
        // Only what is drawn is rounded: the exact paise are untouched.
        assertEquals(31_00L, n.cardCreditMinor)
    }
}

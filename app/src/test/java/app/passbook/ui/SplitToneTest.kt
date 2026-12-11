package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The dot beside each net worth part in an Ask answer is coloured by what the part is, as Home's three tiles are. */
class SplitToneTest {
    @Test fun allThreePartsAreColouredAsHomeColoursThem() {
        assertEquals(listOf(SplitTone.Have, SplitTone.Invested, SplitTone.Owed), splitTones(listOf(NetWorthShown.IN_BANK, NetWorthShown.INVESTED, NetWorthShown.ON_CARDS)))
    }

    @Test fun aPartLeftOutDoesNotHandItsColourToTheNext() {
        // No investments: "On cards" stands second, where "Investments" would be. It is still money owed.
        assertEquals(listOf(SplitTone.Have, SplitTone.Owed), splitTones(listOf(NetWorthShown.IN_BANK, NetWorthShown.ON_CARDS)))
        // No bank balance known: "Investments" stands first.
        assertEquals(listOf(SplitTone.Invested, SplitTone.Owed), splitTones(listOf(NetWorthShown.INVESTED, NetWorthShown.ON_CARDS)))
        assertEquals(listOf(SplitTone.Owed), splitTones(listOf(NetWorthShown.ON_CARDS)))
    }

    @Test fun whatACardHoldsForTheOwnerIsMoneyTheyHave() {
        // A fourth part, when a card is in credit. By position it wrapped round to the first colour by luck alone.
        assertEquals(listOf(SplitTone.Have, SplitTone.Invested, SplitTone.Owed, SplitTone.Have),
            splitTones(listOf(NetWorthShown.IN_BANK, NetWorthShown.INVESTED, NetWorthShown.ON_CARDS, NetWorthShown.HELD_ON_CARDS)))
        assertEquals(listOf(SplitTone.Have, SplitTone.Have, SplitTone.Owed), splitTones(listOf(NetWorthShown.IN_BANK, NetWorthShown.HELD_ON_CARDS, NetWorthShown.ON_CARDS)))
    }
}

package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The note the ledger build writes on a transaction, as its page shows it. A doubt the owner has settled is not shown again. */
class TxnNoteTest {
    private val doubt = "The reader thought this was an investment. Confirm it in Review."

    @Test fun aDoubtIsShownUntilTheOwnerChooses() {
        assertEquals(doubt, TxnNote.shown(doubt, "check"))
        assertEquals(doubt, TxnNote.shown(doubt, "cloud"))
    }

    @Test fun onceTheOwnerHasChosenTheDoubtIsGone() {
        assertNull(TxnNote.shown(doubt, "you"))
        assertNull(TxnNote.shown("The reader thought this was a card payment. Confirm it in Review.", "you"))
    }

    @Test fun otherFactsInTheSameNoteStay() {
        assertEquals("No matching row in the March statement. The payment may have failed or been reversed.",
            TxnNote.shown("No matching row in the March statement. The payment may have failed or been reversed. $doubt", "you"))
        assertEquals("Paid the card bill in full.", TxnNote.shown("Paid the card bill in full.", "you"))
        assertNull(TxnNote.shown(null, "you"))
    }
}

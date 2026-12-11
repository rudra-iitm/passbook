package app.passbook.ui

import app.passbook.statements.HoldingsTopUp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HoldingsWordsTest {
    private val tail = " If that was something listed here being sold, the holdings figure still counts it, and the money is in your bank balance too, until a newer statement is read."

    /** A holdings statement cannot know of a sale made after its day. The page says money came back and what that may mean, and claims no more. */
    @Test fun moneyBackAfterTheStatementIsSaidWithItsDayAndWhatItMayMean() {
        assertEquals("1 payment from investments reached your bank after the statement's date, on 3 Dec.$tail",
            HoldingsWords.back(HoldingsTopUp.Back(1, 12_000_00, LocalDate.of(2026, 12, 3))))
        assertEquals("3 payments from investments reached your bank after the statement's date, the first on 28 Nov.$tail",
            HoldingsWords.back(HoldingsTopUp.Back(3, 40_500_00, LocalDate.of(2026, 11, 28))))
    }
}

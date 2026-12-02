package app.passbook.ui

import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Setting one category on many chosen rows: when it can be for every payment to their payee, and when no category fits. Invented names. */
class CategoryManyTest {
    private fun row(id: Long, amount: Long, raw: String?) = TxnRow(id, 0, amount, raw, 4, "Transport", "expense", "Teal Bank", "3141", false, "2026-12", raw, "merchant")

    @Test fun oneSharedPayeeOffersEveryPaymentToIt() {
        val rides = listOf(row(1, -120_00, "Auto ride"), row(2, -90_00, "AUTO RIDE"), row(3, -60_00, "auto ride"))
        assertEquals(1L, ManyScope.sharedPayee(rides)?.id)
        assertNull(ManyScope.sharedPayee(rides + row(4, -50_00, "Metro card")))
        assertNull("money back from the same payee is another key", ManyScope.sharedPayee(rides + row(5, 60_00, "Auto ride")))
        assertNull(ManyScope.sharedPayee(listOf(row(6, -10_00, null))))
    }

    @Test fun outAndInTogetherFitNoOneCategory() {
        assertEquals(true, ManyScope.outgoing(listOf(row(1, -1, "a"), row(2, -2, "b"))))
        assertEquals(false, ManyScope.outgoing(listOf(row(1, 1, "a"))))
        assertNull(ManyScope.outgoing(listOf(row(1, -1, "a"), row(2, 2, "b"))))
    }
}

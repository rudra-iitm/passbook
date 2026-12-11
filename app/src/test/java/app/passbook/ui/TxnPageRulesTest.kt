package app.passbook.ui

import app.passbook.data.RawRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small rules of a transaction's page: someone else's share of a payment, and which records are listed as read. Invented figures. */
class TxnPageRulesTest {
    // 600 typed against a payment of 466: the field kept 600 and the line beneath said "466 still owed", with nothing to connect them.
    @Test fun `a share above the payment counts as the whole payment, and says so`() {
        val r = OwedShare.read("600", -466_00)
        assertEquals(466_00L, r.minor)
        assertEquals("That is more than the payment: counted as ₹466.", r.note)
        val paise = OwedShare.read("500", -466_50)
        assertEquals(466_50L, paise.minor)
        assertEquals("the figure is the payment to the paisa, as it is kept", "That is more than the payment: counted as ₹466.50.", paise.note)
    }

    @Test fun `a share within the payment is kept as typed, with nothing more to say`() {
        for ((typed, minor) in listOf("200" to 200_00L, "466" to 466_00L, "" to 0L, "0" to 0L)) {
            val r = OwedShare.read(typed, -466_00)
            assertEquals(typed, minor, r.minor); assertNull(typed, r.note)
        }
    }
}

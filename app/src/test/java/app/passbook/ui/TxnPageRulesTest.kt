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

    private fun record(kind: String, origin: String, text: String) = RawRecord(txnId = 1_000_007, kind = kind, origin = origin, receivedAt = 1_780_000_000_000, locator = null, rawText = text)

    // "Show the text that was read" on a typed-in payment opened on the words "Entered by you", under a second "Record" heading.
    @Test fun `a typed-in entry has nothing that was read`() {
        assertTrue(TxnRecords.read(listOf(record("manual", "Entered by you", "Added on 5 Dec 2026"))).isEmpty())
    }

    @Test fun `an alert email and a statement line are what was read`() {
        val email = record("email", "alerts@kaveribank.example", "Rs 466 spent at Mega Mart")
        val line = record("statement", "kaveri-nov.pdf", "05/11 MEGA MART 466.00")
        assertEquals(listOf(email, line), TxnRecords.read(listOf(email, line)))
    }

    private fun row(amount: Long, category: String?, kind: String?, source: String? = "you") =
        app.passbook.data.TxnRow(1, 1_780_000_000_000, amount, "Sprout Invest", category?.let { 15L }, category, kind, "Kaveri Bank", "4821", false, "2026-12", "Sprout Invest", source)

    // A payment to an investing app, filed as Investment and so counted as moved, was headed "Spent · 1 Dec".
    @Test fun `the word under the amount is true for the row's kind`() {
        assertEquals("Invested", TxnHeadline.word(row(-5_000_00, "Investment", "transfer")))
        assertEquals("Taken out of investments", TxnHeadline.word(row(5_000_00, "Investment", "transfer")))
        assertEquals("Card bill paid", TxnHeadline.word(row(-12_400_00, "Card payment", "transfer")))
        assertEquals("Card bill paid", TxnHeadline.word(row(12_400_00, "Card payment", "transfer")))
        assertEquals("Taken out as cash", TxnHeadline.word(row(-2_000_00, "Cash withdrawal", "transfer")))
        // A transfer kind the app has no closer word for, such as a subcategory of the owner's under one of them: moved, never spent.
        assertEquals("Moved out", TxnHeadline.word(row(-900_00, "Gold savings", "transfer")))
        assertEquals("Moved in", TxnHeadline.word(row(900_00, "Gold savings", "transfer")))
    }

    @Test fun `spending, income, refunds and own transfers keep their words`() {
        assertEquals("Spent", TxnHeadline.word(row(-466_00, "Groceries", "expense")))
        assertEquals("Spent", TxnHeadline.word(row(-466_00, null, null, source = null)))
        assertEquals("Received", TxnHeadline.word(row(85_000_00, "Salary", "income")))
        assertEquals("Refunded", TxnHeadline.word(row(466_00, "Refund", "income")))
        assertEquals("Moved out", TxnHeadline.word(row(-10_000_00, "Own transfer", "transfer")))
        assertEquals("Moved in", TxnHeadline.word(row(10_000_00, "Groceries", "expense", source = "transfer")))
    }

    @Test fun `a typed-in entry says so in one line, with the day when it is known`() {
        assertEquals("Typed in by you on Sat, 5 Dec 2026; not in any email or statement", TxnRecords.typedIn("Sat, 5 Dec 2026"))
        assertEquals("Typed in by you; not in any email or statement", TxnRecords.typedIn(null))
    }
}

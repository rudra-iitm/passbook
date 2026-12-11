package app.passbook.ui

import app.passbook.statements.StatementDoc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The line under a statement that has been opened and is waiting to be read, and the facts the statements card works out once per
 * list and not once per row drawn. The bank, its address and the reason given are made up.
 */
class StatementFactsTest {
    private val why = "Reading statements with Gemini is switched off"

    @Test fun `a statement that neither Gemini nor the phone will read says why it waits`() {
        assertEquals("Opened · 4 pages · $why", StatementFacts.waitingLine(4, why, onPhone = false, syncBusy = false))
    }

    @Test fun `a statement the phone reads itself is waiting to be read, whatever Gemini is set to`() {
        assertEquals("Opened · 4 pages · waiting to be read at the next sync", StatementFacts.waitingLine(4, why, onPhone = true, syncBusy = false))
        // While a sync is running there is no next sync to wait for.
        assertEquals("Opened · 4 pages · waiting to be read", StatementFacts.waitingLine(4, why, onPhone = true, syncBusy = true))
    }

    @Test fun `with Gemini reading statements it does not matter whether the phone could`() {
        assertEquals("Opened · 1 page · waiting to be read at the next sync", StatementFacts.waitingLine(1, null, onPhone = false, syncBusy = false))
        assertEquals("Opened · 4 pages · waiting to be read at the next sync", StatementFacts.waitingLine(4, null, onPhone = null, syncBusy = false))
    }

    @Test fun `until it is known whether the phone reads a statement, its line claims neither`() {
        // The answer comes from a worker a moment after the list does. Meanwhile the line must not say a statement is not being read
        // when it is about to be, nor promise a reading that will not happen.
        assertEquals("Opened · 4 pages", StatementFacts.waitingLine(4, why, onPhone = null, syncBusy = false))
    }

    @Test fun `the facts for a list are worked out from the list alone`() {
        val none = StatementFacts.of(emptyList(), demo = false)
        assertNull(none.onPhone("d1")); assertEquals(emptySet<String>(), none.layoutWanted)
        // A waiting statement whose text was not kept is not one the phone can read. One the facts were not made from is not known yet.
        val waiting = StatementDoc("d1", "e1", "statements@bank.example", "Statement", "s1.pdf", 0L, null, StatementDoc.TEXT, institution = "Teal", accountKind = "bank", last4 = "3141")
        val facts = StatementFacts.of(listOf(waiting, waiting.copy(id = "d2", status = StatementDoc.READ)), demo = false)
        assertEquals(false, facts.onPhone("d1")); assertNull(facts.onPhone("d3"))
        // Only a waiting statement is looked at: one already read has no such line to draw.
        assertNull(facts.onPhone("d2"))
        // Over sample data no layout is offered for sharing: its statements are invented.
        assertEquals(emptySet<String>(), StatementFacts.of(listOf(waiting), demo = true).layoutWanted)
    }
}

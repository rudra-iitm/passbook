package app.passbook.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PayeeJudgeTest {
    private val out = Categories.outgoing
    private fun q(options: List<String> = emptyList(), group: String = "out|corner depot") = PayeeJudge.Question(group, "Corner Depot", 3, 12_000, "UPI", options)

    @Test fun takesACategoryCopiedAsWritten() {
        assertEquals("Groceries", PayeeJudge.parse("Groceries", out))
        assertEquals("Eating out", PayeeJudge.parse("  \"eating out\".\n", out))
        assertEquals("Groceries", PayeeJudge.parse("**Groceries**", out))
    }

    @Test fun takesASentenceThatNamesExactlyOneCategory() {
        assertEquals("Health", PayeeJudge.parse("The category is Health.", out))
    }

    @Test fun refusesUnsureInventedAndDoubleAnswers() {
        assertNull(PayeeJudge.parse("Unsure", out))
        assertNull(PayeeJudge.parse("Hardware", out))
        assertNull(PayeeJudge.parse("Either Groceries or Shopping", out))
        assertNull(PayeeJudge.parse("", out))
        assertNull(PayeeJudge.parse("Salary", out))   // an incoming category for an outgoing payee
    }

    @Test fun aNameInsideAnotherWordIsNotAnAnswer() {
        assertNull(PayeeJudge.parse("Rental", listOf("Rent", "Bills")))
    }

    @Test fun whenTheReadersNarrowedItTheJudgeMayOnlyPickAmongThose() {
        val narrowed = q(listOf("Groceries", "Shopping"))
        assertEquals(listOf("Groceries", "Shopping"), PayeeJudge.allowed(narrowed))
        assertNull(PayeeJudge.parse("Eating out", PayeeJudge.allowed(narrowed)))
        assertEquals(out.filter { it !in app.passbook.gmail.Categoriser.judgeBarred }, PayeeJudge.allowed(q(listOf("Groceries"))))   // one option is not a choice; structural categories are never offered
        assertEquals(Categories.incoming, PayeeJudge.allowed(q(group = "in|corner depot")))
    }

    @Test fun thePromptShowsThePayeeTheChoicesAndHowThisLedgerSorts() {
        val examples = listOf(PayeeJudge.Example("Green Leaf", "Eating out", true), PayeeJudge.Example("Blue Kite", "Eating out", true), PayeeJudge.Example("Red Fern", "Eating out", true),
            PayeeJudge.Example("Northwind", "Salary", false))
        val p = PayeeJudge.prompt(q(), examples)
        assertTrue(p.contains("Corner Depot")); assertTrue(p.contains("Paid 3 times")); assertTrue(p.contains("by UPI")); assertTrue(p.contains("Unsure"))
        assertTrue(p.contains("Green Leaf -> Eating out")); assertTrue(p.contains("Blue Kite -> Eating out"))
        assertFalse(p.contains("Red Fern"))      // two examples a category
        assertFalse(p.contains("Northwind"))     // the other direction teaches nothing here
        assertTrue(p.trimEnd().endsWith("## Category"))
    }
}

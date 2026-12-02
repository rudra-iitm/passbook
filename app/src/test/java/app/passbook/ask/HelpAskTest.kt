package app.passbook.ask

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Questions about Ask itself are answered on the phone, never refused and never sent to a model. Invented ledger ([AskFixture]). */
class HelpAskTest {
    private val f = AskFixture
    private fun ledger(holdings: List<HoldingLine>? = null, tags: Map<Long, List<String>> = emptyMap()) =
        Ledger(f.rows, f.accounts, f.today, f.zone, tags = tags, holdings = holdings, titles = emptyMap(), categories = app.passbook.data.CategoryBook())

    @Test fun everyPhrasingIsReadByTheRules() {
        for (t in listOf("what can you do", "What can you do for me??", "WHAT CAN YOU DO?", "what can I ask", "help", "Help!", "how does this work", "what do you know",
            "kya kar sakte ho", "Tum kya kya kar sakte ho?", "?", "??"))
            assertEquals(t, Help.Kind.Help, Help.kind(t))
        for (t in listOf("hi", "Hello", "hey!", "namaste", "Good morning")) assertEquals(t, Help.Kind.Greeting, Help.kind(t))
        for (t in listOf("thanks", "Thank you!", "ok", "great", "shukriya")) assertEquals(t, Help.Kind.Thanks, Help.kind(t))
        for (t in listOf("who are you", "What are you?", "aap kaun ho")) assertEquals(t, Help.Kind.Identity, Help.kind(t))
        // Money questions are not about Ask.
        for (t in listOf("how much did I spend this month", "help me find my rent payments", "what can you do about my bills tomorrow")) assertNull(t, Help.kind(t))
    }

    @Test fun noneOfThemReachesAModel() = runTest {
        val nano = FakeModel(Source.Nano, mutableListOf())
        val cloud = FakeModel(Source.Cloud, mutableListOf())
        for (t in listOf("What can you do for me??", "hi", "thanks", "who are you", "kya kar sakte ho", "?")) {
            val r = Interpreter(listOf(nano, cloud)).interpret(t, null, f.today)
            assertTrue(t, r is Interpreter.Talk)
        }
        assertEquals(0, nano.prompts.size + cloud.prompts.size)
    }

    @Test fun theHelpAnswerIsACalmBlockWhoseChipsAllParse() {
        val l = ledger(holdings = listOf(HoldingLine("Sample Flexi Cap Fund", 10_000_00, 9_000_00)), tags = mapOf(f.ride1.id to listOf("Office travel")))
        val o = AskFlow.outcome(Interpreter.Talk(Help.Kind.Help), l, null) as Outcome.Help
        assertEquals(Help.LEAD, o.lead); assertEquals(Help.LIMITS, o.limits)
        val known = Rules.Known.of(l)
        val chips = o.groups.flatMap { it.chips }
        assertTrue(chips.size >= 10)
        for (c in chips) assertTrue(c, Rules.parse(c, f.today, known) is Rules.Understood)
        // Built from the ledger: its top category and the owner's tag.
        assertTrue(chips.toString(), chips.contains("How much on Rent last month?"))
        assertTrue(chips.toString(), chips.contains("Office travel by month"))
        assertTrue(o.groups.any { it.title == "Investments" })
    }

    @Test fun groupsWithNothingBehindThemAreLeftOut() {
        val o = AskFlow.outcome(Interpreter.Talk(Help.Kind.Help), ledger(), null) as Outcome.Help
        assertFalse(o.groups.any { it.title == "Investments" })
        assertTrue(o.groups.none { it.chips.isEmpty() })
        for (c in o.groups.flatMap { it.chips }) assertTrue(c, Rules.parse(c, f.today, Rules.Known.of(ledger())) is Rules.Understood)
    }

    @Test fun smallTalkIsAnsweredWithoutAFigureAndARefusalOffersHelpFirst() {
        val hi = AskFlow.outcome(Interpreter.Talk(Help.Kind.Greeting), ledger(), null) as Outcome.Said
        assertEquals(3, hi.chips.size); assertTrue(hi.chips.contains(Help.WHAT_CAN_YOU_DO))
        assertEquals(emptyList<String>(), (AskFlow.outcome(Interpreter.Talk(Help.Kind.Thanks), ledger(), null) as Outcome.Said).chips)
        assertFalse((AskFlow.outcome(Interpreter.Talk(Help.Kind.Identity), ledger(), null) as Outcome.Said).text.contains("Gemini"))
        val no = AskFlow.outcome(Interpreter.Unsupported("weather", Source.Nano), ledger(), null) as Outcome.CantAnswer
        assertEquals(Help.WHAT_CAN_YOU_DO, no.suggestions.first())
        assertEquals(Help.WHAT_CAN_YOU_DO, (AskFlow.outcome(Interpreter.NotRead(emptyList()), ledger(), null) as Outcome.CantAnswer).suggestions.first())
        assertEquals(Help.Kind.Help, Help.kind(no.suggestions.first()))
    }
}

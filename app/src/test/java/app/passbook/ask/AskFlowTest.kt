package app.passbook.ask

import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each reading of a question turns into, which query a follow-up leans on, and when Search offers to ask. */
class AskFlowTest {
    private val f = AskFixture
    private val nw = NetWorth.of(f.accounts, InvestedValue(10_300_00, 0, 0), "purchases read from email", emptyList())
    private val l = Ledger(f.rows, f.accounts, f.today, f.zone, netWorth = nw, holdings = listOf(HoldingLine("Aster Flexi Cap Fund", 10_300_00, 9_000_00)))

    @Test fun adviceIsDeclinedWithTheFactsThatBearOnIt() {
        val o = AskFlow.outcome(Interpreter.AdviceAsked(Rules.AdviceTopic.Investing), l, null) as Outcome.Advice
        assertEquals(AskFlow.NO_ADVICE, o.message)
        assertEquals(Figure.Money(10_300_00), o.facts!!.figure)   // what the investments are worth now, and nothing about what to do
        assertTrue(o.message.startsWith("Passbook only reports what your own records show."))
        val tax = AskFlow.outcome(Interpreter.AdviceAsked(Rules.AdviceTopic.Tax), l, null) as Outcome.Advice
        assertNull(tax.facts); assertTrue(tax.message.contains("no tax or legal advice"))
    }

    @Test fun whatCannotBeReadIsSaidWithQuestionsThatCan() {
        val o = AskFlow.outcome(Interpreter.NotRead(listOf("On-device model is not available on this phone.", "Gemini cloud for questions is off.")), l, null) as Outcome.CantAnswer
        assertEquals("I can't answer that yet.", o.message)
        assertEquals((listOf(Help.WHAT_CAN_YOU_DO) + Suggest.general).take(3), o.suggestions)
        assertEquals("On-device model is not available on this phone. Gemini cloud for questions is off.", o.note)
        val u = AskFlow.outcome(Interpreter.Unsupported("anything a model says", Source.Cloud), l, null) as Outcome.CantAnswer
        assertFalse("a model's own words are never shown", u.note!!.contains("anything a model says"))
    }

    @Test fun aFollowUpLeansOnTheNewestAnswer() {
        val a = AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth))
        val answered = Turn(1, "how much this month", Executor.run(a, l), Source.Rules)
        val refused = Turn(2, "write a poem", Outcome.CantAnswer(AskFlow.CANT, emptyList()))
        assertEquals(a, AskFlow.lastQuery(listOf(answered, refused, Turn(3, "thinking", null))))
        assertNull(AskFlow.lastQuery(listOf(refused)))
    }

    @Test fun searchOffersToAskOnlyWhatReadsLikeAQuestion() {
        listOf("how much on rent?", "biggest payment last month", "spent on groceries this month", "what's my net worth", "kitna kharch is mahine").forEach { assertTrue(it, AskEntry.looksLikeQuestion(it, f.today)) }
        listOf("swiggy", "rent", "4821", "lotus pharmacy", "").forEach { assertFalse(it, AskEntry.looksLikeQuestion(it, f.today)) }
    }

    @Test fun theKnownNamesComeFromThePhoneAndSkipOrdinaryWords() {
        val k = Rules.Known.of(Ledger(f.rows, f.accounts, f.today, f.zone, tags = f.tags))
        assertEquals(setOf("teal", "orbit", "heron", "side"), k.accountWords)
        assertTrue("tamarind" in k.payeeWords && "lotus" in k.payeeWords)
        assertFalse("metro" in k.payeeWords)   // a category word stays a category
        assertTrue(k.tags.containsAll(listOf("Hill trip", "Work")))
    }
}

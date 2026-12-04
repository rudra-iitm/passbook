package app.passbook.ask

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Without consent nothing changes in what leaves the phone, but the private path reads more: more phrasings by the rules, a shape of the
 * records (no names, no amounts) for the on-device model, and one offer of full context when a question cannot be read.
 */
class PrivateModeTest {
    private val ledger = AgentFixture.ledger()
    private val known = Rules.Known.of(ledger)
    private fun read(q: String) = (Rules.parse(q, ledger.today, known) as? Rules.Understood)?.query

    @Test fun moreEverydayPhrasingsAreReadOnThePhone() {
        assertEquals(Intent.Recurring, read("what are my subscriptions")?.intent)
        assertEquals(Intent.Top, read("where did my money go this month")?.intent)
        assertEquals(GroupBy.Category, read("where did my money go this month")?.by)
        read("did I spend more this month than last month")!!.let { assertEquals(Intent.Compare, it.intent); assertEquals(Period.Named(NamedPeriod.LastMonth), it.compareTo) }
        read("is mahine kitna gaya")!!.let { assertEquals(Intent.Total, it.intent); assertEquals(Measure.Spending, it.measure); assertEquals(Period.Named(NamedPeriod.ThisMonth), it.period) }
        assertEquals(listOf("Cash withdrawal"), read("how much cash did i withdraw")?.filters?.categories)
        read("office travel")!!.let { assertEquals(Intent.Total, it.intent); assertEquals(listOf("Office travel"), it.filters.tags) }
        read("money sent to arjun sharma last week")!!.let { assertEquals(listOf("arjun sharma"), it.filters.payees); assertEquals(Measure.Spending, it.measure) }
        // What a subscription costs is still the category's total, not the list of regular payments.
        assertEquals(Intent.Total, read("how much did I spend on subscriptions this month")?.intent)
    }

    @Test fun theOnDeviceModelIsToldTheShapeOfTheRecordsButNothingInThem() {
        val b = Prompt.build("how much on office travel in the last 2 weeks", ledger.today, null, known.routines, known.tags, known.titles, known.categories, known.hints)
        assertTrue(b.text, b.text.contains("TAG_1 is one of their tags, on 3 payments."))
        assertTrue(b.text.contains("Their accounts: 3 bank, 1 card."))
        assertTrue(b.text.contains("The user's records run from 2026-03-28 to 2026-11-19"))
        assertFalse(b.text.lowercase().contains("office travel"))
        // What is added beside the fixed schema (whose own examples have numbers of their own) holds no name and no amount.
        val p = b.text.substringAfter("About the user's records").lowercase()
        for (r in ledger.rows) {
            r.payee?.let { assertFalse(it, p.contains(it.lowercase())) }
            val rupees = kotlin.math.abs(r.amountMinor) / 100
            if (rupees >= 100) assertFalse("$rupees", Regex("\\b$rupees\\b").containsMatchIn(p))
        }
        for (a in ledger.accounts) assertFalse(p.contains(a.masked))
    }

    @Test fun geminiCloudInPrivateModeIsSentNoShapeOfTheRecords() = runBlocking {
        // Asked with no on-device model, the cloud reads the question: its consent says only the words and today's date go, so the
        // records' days, account kinds and payment counts stay on the phone. Asked on the device, the same question carries them.
        val q = "what did office travel come to over the last 2 weeks in the evenings"
        val answer = """{"v":1,"intent":"total","measure":"spending","period":{"last_days":14},"filters":{"tag":"TAG_1","time":["17:00-21:00"]}}"""
        val cloud = FakeModel(Source.Cloud, mutableListOf(answer))
        assertTrue(Interpreter(listOf(cloud)).interpret(q, null, ledger.today, known) is Interpreter.Read)
        val sent = cloud.prompts.single()
        assertTrue(sent, sent.contains("TAG_1"))
        assertFalse(sent, sent.contains("records run from") || sent.contains("Their accounts") || sent.contains("payments."))
        assertFalse(sent, sent.contains("2026-03-28") || sent.contains("on 3 payment"))
        val nano = FakeModel(Source.Nano, mutableListOf(answer))
        assertTrue(Interpreter(listOf(nano)).interpret(q, null, ledger.today, known) is Interpreter.Read)
        assertTrue(nano.prompts.single(), nano.prompts.single().contains("TAG_1 is one of their tags, on 3 payments."))
    }

    @Test fun aRefusalOffersFullContextOnceAndOnlyWhenAsked() {
        val notRead = Interpreter.NotRead(listOf("On-device Gemini is busy."))
        val offered = AskFlow.outcome(notRead, ledger, null, offerFullContext = true) as Outcome.CantAnswer
        assertEquals(AskFlow.FULL_CONTEXT, offered.suggestions.first())
        assertTrue(offered.suggestions.size <= 3)
        val plain = AskFlow.outcome(notRead, ledger, null) as Outcome.CantAnswer
        assertFalse(plain.suggestions.contains(AskFlow.FULL_CONTEXT))
        // Through the whole pipeline, with no model to ask.
        val events = runBlocking { AskPipeline.run("ye wala kya scene hai bhai", null, ledger.today, ledger, Interpreter(emptyList()), known, offerFullContext = true).toList() }
        assertEquals(AskFlow.FULL_CONTEXT, ((events.last() as AskEvent.Finished).outcome as Outcome.CantAnswer).suggestions.first())
    }
}

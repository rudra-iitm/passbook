package app.passbook.ask

import app.passbook.ask.AgentFixture.Scripted
import app.passbook.ask.AgentFixture.call
import app.passbook.ask.AgentFixture.done
import app.passbook.ask.AgentFixture.text
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Full-context conversations with a scripted model standing in for Gemini (no network, no key): the owner's real failure cases, the
 * figure check, the rounds limit, consent and cancellation. Invented names and amounts only.
 */
class AgentFlowTest {
    private val ledger = AgentFixture.ledger()
    private val known = Rules.Known.of(ledger)
    private fun agent(m: AgentModel, on: () -> Boolean = { true }, secrets: Collection<String> = emptyList(), rounds: Int = AskAgent.MAX_ROUNDS, timeout: Long = 5_000) =
        AskAgent(m, on, { secrets }, rounds, timeout)
    private fun ask(a: AskAgent, q: String, memory: AgentMemory = AgentMemory()) = runBlocking { a.answer(q, ledger, known, memory, "Asha") }
    private fun rupees(r: JSONObject) = BigDecimal(r.getJSONObject("figure").get("rupees").toString())
    private fun inr(v: BigDecimal) = Executor.rs(v.movePointRight(2).toLong())
    private val month = JSONObject().put("named", "this_month")
    private fun spent(p: NamedPeriod) = Executor.rs(((Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(p)), ledger) as Outcome.Answered).answer.figure as Figure.Money).minor)
    /** This month's and last month's spending, as the app works them out: what an honest answer says. */
    private val now = spent(NamedPeriod.ThisMonth)
    private val before = spent(NamedPeriod.LastMonth)

    @Test fun aPersonUnderSeveralSpellingsThenAllAreSame() {
        val memory = AgentMemory()
        val first = Scripted(
            call("query_total", JSONObject().put("period", month).put("filters", JSONObject().put("payee", JSONArray().put("arjun")))),
            text("Did you mean Arjun S, Arjun Sharma or Arjun Sethi?"),
        )
        val o1 = ask(agent(first), "How much did I pay Arjun this month?", memory) as Outcome.Composed
        assertNotNull(o1.clarify)
        assertTrue(first.lastResponse(1).has("needs_choice"))

        // The reply goes to the model with the open options in view; it picks the one that takes them all.
        var picked: String? = null
        val second = Scripted(listOf(
            { c -> picked = Regex("(o\\d+) = All 3").find(c.toString())!!.groupValues[1]; call("choose_option", JSONObject().put("option", picked)) },
            { c -> val r = JSONObject(c.getJSONObject(c.length() - 1).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response").toString())
                done("You paid Arjun ${inr(rupees(r))} this month, across ${r.getInt("count")} payments.", r.getString("id")) },
        ))
        val o2 = ask(agent(second), "All are same", memory) as Outcome.Composed
        assertNotNull(picked)
        assertTrue(o2.grounded)
        assertEquals("You paid Arjun ₹2,000 this month, across 3 payments.", o2.text)
        // Not the whole month's spending: the three Arjuns only.
        assertEquals(2_000_00L, (o2.answer!!.figure as Figure.Money).minor)
        // Not remembered by the model's pick: offered under the answer, kept only if the owner taps it.
        assertEquals(3, o2.clarify!!.choices.single().samePerson!!.size)
    }

    @Test fun whatCanYouDoIsAnsweredInWords() {
        val m = Scripted(text("I can tell you what you spent and where, find any payment, compare months, and show balances, bills and investments — just ask in your own words."))
        val o = ask(agent(m), "What can you do for me?") as Outcome.Composed
        assertTrue(o.grounded); assertNull(o.answer); assertTrue(o.tools.isEmpty())
        // The context went once, in the instructions: the owner's tags and payees are in it.
        assertTrue(m.systems.single().contains("Office travel")); assertTrue(m.systems.single().contains("Lakeview Homes"))
    }

    @Test fun officeTravelIsATag() {
        val m = Scripted(
            call("query_total", JSONObject().put("period", month).put("filters", JSONObject().put("tag", JSONArray().put("Office travel")))),
            done("You spent ₹380 on office travel this month, over 2 payments.", "r1"),
        )
        val steps = mutableListOf<Step>()
        val o = runBlocking { agent(m).answer("how much did I spend on office travel this month", ledger, known, AgentMemory(), null) { steps += it } } as Outcome.Composed
        assertTrue(o.grounded)
        assertEquals(380_00L, (o.answer!!.figure as Figure.Money).minor)
        assertEquals(listOf("Office travel"), o.answer!!.query.filters.tags)
        // "How I got this" lists the real call, in words.
        assertTrue(steps.any { it.kind == StepKind.Tool && !it.live && it.title.contains("Office travel") })
        assertEquals("2 figures, all from your records", steps.last { it.kind == StepKind.Check }.detail)
        // The blocks are the tool's, under Gemini's words: the headline keeps its figure but not the app's own sentence.
        val blocks = AskPipeline.blocks(o, ledger, known)
        val head = blocks.first() as Block.Headline
        assertEquals("", head.sentence); assertEquals(Figure.Money(380_00L), head.figure)
        assertTrue(blocks.any { it is Block.Txns })
    }

    @Test fun whyIsNovemberHigherThanOctoberIsExplainedFromAComparison() {
        val m = Scripted(listOf(
            { _ -> call("query_compare", JSONObject().put("period", JSONObject().put("month", "2026-11")).put("compare_to", JSONObject().put("month", "2026-10"))) },
            { c -> val r = c.getJSONObject(c.length() - 1).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response")
                val items = r.getJSONArray("items"); val change = r.getJSONArray("changes_by_category").getJSONObject(0)
                done("Comparing November with October: you spent ${inr(BigDecimal(items.getJSONObject(0).get("rupees").toString()))} against ${inr(BigDecimal(items.getJSONObject(1).get("rupees").toString()))}. " +
                    "The biggest change is ${change.getString("category")}, up ${inr(BigDecimal(change.get("change").toString()))}.", r.getString("id")) },
        ))
        val o = ask(agent(m), "Why is November higher than October?") as Outcome.Composed
        assertTrue(o.text, o.grounded)
        assertTrue(o.text.contains("Rent, up ₹25,000"))
        assertTrue(AskPipeline.blocks(o, ledger, known).any { it is Block.Chart && it.chart is AskChart.Versus })
    }

    @Test fun hinglishIsAnsweredInHinglish() {
        val m = Scripted(listOf(
            { _ -> call("query_total", JSONObject().put("period", JSONObject().put("named", "last_month")).put("filters", JSONObject().put("category", JSONArray().put("Eating out")))) },
            { c -> val r = c.getJSONObject(c.length() - 1).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response")
                text("Pichle mahine aapne khane-peene (Eating out) pe ${inr(rupees(r))} kharch kiye, ${r.getInt("count")} payments mein.") },
        ))
        val o = ask(agent(m), "pichle mahine bahar khane pe kitna kharcha hua?") as Outcome.Composed
        assertTrue(o.text, o.grounded)
        assertEquals("Pichle mahine aapne khane-peene (Eating out) pe ₹1,050.50 kharch kiye, 2 payments mein.", o.text)
    }

    @Test fun aMadeUpFigureIsSentBackOnceThenReplacedByTheAppsOwnAnswer() {
        val total = call("query_total", JSONObject().put("period", month))
        // Corrected on the second try.
        val fixed = Scripted(total, text("You spent ₹99,999 this month."), text("You spent $now this month."))
        val ok = ask(agent(fixed), "how much this month") as Outcome.Composed
        assertTrue(ok.grounded); assertEquals(3, fixed.requests.size)
        assertTrue(fixed.requests[2].toString().contains("99,999"))
        assertTrue(fixed.requests[2].toString().contains("not in any tool result"))
        // Still wrong after the correction: the app's own sentence is shown, with a quiet note.
        val stubborn = Scripted(total, text("You spent ₹99,999 this month."), text("Honestly it was ₹1,11,111."))
        val o = ask(agent(stubborn), "how much this month") as Outcome.Composed
        assertFalse(o.grounded)
        assertEquals(o.answer!!.sentence, o.text)
        assertEquals(AskAgent.UNCHECKED, o.note)
        assertFalse(o.text.contains("99,999") || o.text.contains("1,11,111"))
    }

    @Test fun noFigureWithoutAToolEvenIfItSoundsRight() {
        val m = Scripted(text("You spent $now this month."), text("You spent $now this month."))
        // The pack holds this month's spending (the app worked it out), so it may be quoted from there.
        assertTrue((ask(agent(m), "how much this month") as Outcome.Composed).grounded)
        val n = Scripted(text("You have ₹7,00,000 in fixed deposits."), text("About ₹7 lakh."))
        val o = ask(agent(n), "my FDs?")
        assertTrue(o is Outcome.CantAnswer)
    }

    @Test fun stopsAfterSixRounds() {
        val loop = Scripted((1..10).map { { _: JSONArray -> call("query_total", JSONObject().put("period", month)) } })
        val o = ask(agent(loop), "keep going") as Outcome.Composed
        assertEquals(AskAgent.MAX_ROUNDS, loop.requests.size)
        assertEquals(AskAgent.TOO_MANY, o.note); assertFalse(o.grounded)
    }

    @Test fun badCallsAreToldBackAndTheModelCanRecover() {
        val m = Scripted(listOf(
            { _ -> call("transfer_money", JSONObject().put("to", "Arjun")) },
            { c -> assertTrue(c.toString().contains("there is no tool called transfer_money")); call("query_total", JSONObject().put("filters", JSONObject().put("colour", "blue"))) },
            { c -> assertTrue(c.toString().contains("colour")); text("I can't do that; I can only read your records.") },
        ))
        val o = ask(agent(m), "send Arjun 500") as Outcome.Composed
        assertTrue(o.grounded); assertEquals(3, m.requests.size)
    }

    @Test fun nothingIsSentWithoutConsent() {
        val m = Scripted(text("hello"))
        val o = ask(agent(m, on = { false }), "how much this month")
        assertEquals(0, m.requests.size)
        assertEquals(AskAgent.OFF, (o as Outcome.CantAnswer).message)
        assertFalse(AskSettings.fullContextReady(consented = true, hasKey = false))
        assertFalse(AskSettings.fullContextReady(consented = false, hasKey = true))
        assertTrue(AskSettings.fullContextReady(consented = true, hasKey = true))
    }

    @Test fun withoutAKeyNothingIsSentAndThePhoneAnswers() = runBlocking {
        var keyAsked = 0
        val cloud = CloudAgentModel({ keyAsked++; null }, { "gemini-test" })
        val events = AskPipeline.agent("how much did I spend this month", ledger, known, AskAgent(cloud, { true }), AgentMemory(), null) {
            AskPipeline.run("how much did I spend this month", null, ledger.today, ledger, Interpreter(emptyList()), known)
        }.toList()
        assertEquals(1, keyAsked)
        val done = events.last() as AskEvent.Finished
        assertEquals(Source.Rules, done.source)
        assertTrue(done.outcome is Outcome.Answered)
        assertTrue(events.any { it is AskEvent.Stage && it.step.title == "Gemini could not answer" })
    }

    @Test fun turningItOffMidConversationStopsTheNextRequest() {
        var on = true
        val m = Scripted(listOf(
            { _ -> on = false; call("query_total", JSONObject().put("period", month)) },
            { _ -> text("never sent") },
        ))
        val o = ask(agent(m, on = { on }), "how much this month")
        assertEquals(1, m.requests.size)
        assertEquals(AskAgent.OFF, (o as Outcome.CantAnswer).message)
    }

    @Test fun theStopButtonCancelsAtOnce() = runBlocking {
        var hanging = false
        val slow = object : AgentModel {
            override suspend fun generate(system: String, contents: JSONArray, tools: JSONArray): JSONObject { hanging = true; awaitCancellation() }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { agent(slow).answer("how much", ledger, known, AgentMemory()) }
        while (!hanging) yield()
        job.cancel(); job.join()
        assertTrue(job.isCancelled)
    }

    @Test fun aSlowModelTimesOutIntoTheFallback() {
        val slow = object : AgentModel { override suspend fun generate(system: String, contents: JSONArray, tools: JSONArray): JSONObject { delay(2_000); return text("late") } }
        val failed = runCatching { ask(agent(slow, timeout = 50), "how much") }.exceptionOrNull()
        assertTrue(failed is AgentFailed)
    }

    @Test fun followUpsSeeTheEarlierQuestionAndWhatItCameTo() {
        val memory = AgentMemory()
        ask(agent(Scripted(call("query_total", JSONObject().put("period", month)), text("You spent $now this month."))), "how much this month", memory)
        val m = Scripted(call("query_total", JSONObject().put("period", JSONObject().put("named", "last_month"))), text("Last month it was $before."))
        val o = ask(agent(m), "and last month?", memory) as Outcome.Composed
        val first = m.requests[0].toString()
        assertTrue(first, first.contains("how much this month")); assertTrue(first, first.contains("${now.drop(1)} this month."))
        assertTrue(o.text, o.grounded)
    }

    @Test fun nothingSecretIsEverInARequest() {
        val key = "AIzaSyInventedKeyForTests_0123456789abcd"
        val full = app.passbook.data.Account(9, "Kaveri Savings", "bank", "918020034563141", 10_000_00, 0, "statement", null)
        val l = Ledger(AgentFixture.rows + app.passbook.data.TxnRow(7_001, AskFixture.at("2026-11-17"), -2_500_00, "NEFT 918020034563141 Kite Traders", null, null, null, full.name, full.masked, true, "2026-11", "NEFT/918020034563141/Kite", "cloud", "NEFT", false),
            AskFixture.accounts + full, AskFixture.today, AskFixture.zone, AgentFixture.tags, titles = emptyMap())
        val m = Scripted(call("search_transactions", JSONObject().put("text", "Kite")), text("One payment to Kite Traders, ₹2,500."))
        runBlocking { agent(m, secrets = listOf(key, "kite1987")).answer("my key is $key and my PDF password is kite1987, what did I pay Kite?", l, Rules.Known.of(l), AgentMemory()) }
        val everything = m.systems.joinToString() + m.requests.joinToString()
        assertFalse(everything.contains(key)); assertFalse(everything.contains("kite1987"))
        assertFalse(everything.contains("918020034563141")); assertFalse(everything.contains("20034563"))
        assertTrue(everything.contains("3141"))
    }
}

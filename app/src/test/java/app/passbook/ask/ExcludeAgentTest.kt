package app.passbook.ask

import app.passbook.ask.AgentFixture.Scripted
import app.passbook.ask.AgentFixture.call
import app.passbook.ask.AgentFixture.calls
import app.passbook.ask.AgentFixture.done
import app.passbook.ask.AgentFixture.text
import app.passbook.data.Seed
import app.passbook.data.TxnRow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Full context and leaving something out, with a scripted model standing in for Gemini (no network, no key). The owner's own question,
 * "Except 30000 sent to mammy how much I spent this month??", first as it went (two totals, both said, no answer) and then as it should
 * go (one call with exclude). Invented names and amounts only; today is 20 November 2026.
 */
class ExcludeAgentTest {
    private val family = Seed.categories.first { it.name == "Family and friends" }
    private val mammy = TxnRow(990, AskFixture.at("2026-11-02", "10:00"), -30_000_00, "Mammy", family.id, family.name, family.kind,
        AskFixture.teal.name, AskFixture.teal.masked, true, "2026-11", "Mammy", "cloud", "UPI", false)
    private val ledger = Ledger(AgentFixture.rows + mammy, AskFixture.accounts, AskFixture.today, AskFixture.zone, AgentFixture.tags, aliases = { emptyList() }, apart = { emptyList() }, titles = emptyMap())
    private val known = Rules.Known.of(ledger)
    private val question = "Except 30000 sent to mammy how much I spent this month??"
    private val month = JSONObject().put("named", "this_month")
    private fun ask(m: AgentModel) = runBlocking { AskAgent(m, { true }, { emptyList() }, AskAgent.MAX_ROUNDS, 5_000).answer(question, ledger, known, AgentMemory(), "Asha") }
    private fun inr(minor: Long) = Executor.rs(minor)
    /** This month's spending as the app works it out, with nothing left out. */
    private val all = ((Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Named(NamedPeriod.ThisMonth)), ledger) as Outcome.Answered).answer.figure as Figure.Money).minor
    private val twoTotals = calls("query_total" to JSONObject().put("period", month),
        "query_total" to JSONObject().put("period", month).put("filters", JSONObject().put("payee", JSONArray().put("Mammy"))))
    private val both = "Total spending this month is ${inr(all)}, and spending to Mammy is ₹30,000."

    @Test fun asItWentTwoTotalsAndNoAnswerPutUpNoFigure() {
        val o = ask(Scripted(twoTotals, text(both))) as Outcome.Composed
        assertTrue(o.grounded)
        // Neither total is the answer, so neither is put up: no headline, no callouts, no rows, no sources chips.
        assertNull(o.answer)
        val blocks = AskPipeline.blocks(o, ledger, known)
        assertTrue(blocks.toString(), blocks.none { it is Block.Headline || it is Block.Callout || it is Block.Txns || it is Block.Sources })
        // Only the quiet list of what was worked out.
        assertEquals(2, (blocks.single() as Block.Used).lines.size)
    }

    @Test fun aNamedResultIsPutUpOnlyWhenItsFigureIsInTheWords() {
        // Named the total for Mammy, and said it: that one, and its callouts, are the ones shown.
        val named = ask(Scripted(twoTotals, done(both, "r2"))) as Outcome.Composed
        assertEquals(Figure.Money(30_000_00), named.answer!!.figure)
        val head = AskPipeline.blocks(named, ledger, known).first() as Block.Headline
        assertEquals(Figure.Money(30_000_00), head.figure)
        // Named a result its words do not give: nothing is put up.
        val unsaid = ask(Scripted(twoTotals, done("Total spending this month is ${inr(all)}.", "r2"))) as Outcome.Composed
        assertNull(unsaid.answer)
        assertTrue(AskPipeline.blocks(unsaid, ledger, known).none { it is Block.Headline || it is Block.Callout })
        // Named one that does not exist: the same.
        assertNull((ask(Scripted(twoTotals, done(both, "r9"))) as Outcome.Composed).answer)
    }

    @Test fun asItShouldGoOneCallWithExcludeAndTheAnswerIsTheExecutors() {
        var said = ""
        val m = Scripted(listOf(
            { _ -> call("query_total", JSONObject().put("period", month).put("exclude", JSONObject().put("payee", JSONArray().put("Mammy")).put("amount", 30000))) },
            { c -> val r = c.getJSONObject(c.length() - 1).getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response")
                said = r.getString("said")
                done("You spent ${inr(BigDecimal(r.getJSONObject("figure").get("rupees").toString()).movePointRight(2).toLong())} this month, leaving out the ₹30,000 to Mammy.", r.getString("id")) },
        ))
        val o = ask(m) as Outcome.Composed
        assertTrue(o.text, o.grounded)
        // The figure is the app's: all of this month less that one payment, worked out by the executor, never by the model.
        assertEquals(Figure.Money(all - 30_000_00), o.answer!!.figure)
        assertTrue(said, said.endsWith("excluding ₹30,000 to Mammy on 2 Nov (1 payment)."))
        assertTrue(o.answer!!.sentence.contains("excluding ₹30,000 to Mammy"))
        assertEquals(Figure.Money(all - 30_000_00), (AskPipeline.blocks(o, ledger, known).first() as Block.Headline).figure)
        // The instructions and the tools tell it so.
        assertTrue(m.systems.first().contains("make ONE query call with them in exclude; never subtract"))
        val total = (0 until AgentTools.declarations().length()).map { AgentTools.declarations().getJSONObject(it) }.first { it.getString("name") == "query_total" }
        assertTrue(total.getJSONObject("parameters").getJSONObject("properties").has("exclude"))
    }

    @Test fun aFigureTheModelSubtractedItselfIsNeverShown() {
        val subtracted = inr(all - 30_000_00)
        val m = Scripted(twoTotals, text("You spent $subtracted this month apart from Mammy."), text("It is $subtracted once Mammy is left out."))
        val o = ask(m) as Outcome.Composed
        assertFalse(o.grounded)
        assertFalse(o.text, o.text.contains(subtracted))
        assertTrue(m.requests[2].toString().contains("not in any tool result"))
    }

    @Test fun aBadExcludeIsAnErrorTheModelIsTold() {
        val r = AgentTools.run("query_total", JSONObject().put("period", month).put("exclude", JSONObject().put("amount", 30000)), ledger, known, AgentTools.State())
        assertFalse(r.ok)
        assertTrue(r.json.toString(), r.json.getJSONArray("error").getString(0).contains("needs exclude.payee"))
        // A payment named that is not there is asked back, with what is there.
        val back = AgentTools.run("query_total", JSONObject().put("period", month).put("exclude", JSONObject().put("payee", JSONArray().put("Mammy")).put("amount", 18000)), ledger, known, AgentTools.State())
        assertTrue(back.json.toString(), back.json.has("needs_choice"))
    }
}

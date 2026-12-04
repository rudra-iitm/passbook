package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.YearMonth

/** The tools Gemini may call: strict about what they are sent, and every figure exactly the executor's (and so the screens'). */
class AgentToolsTest {
    private val ledger = AgentFixture.ledger()
    private val known = Rules.Known.of(ledger)
    private fun run(name: String, args: JSONObject, state: AgentTools.State = AgentTools.State()) = AgentTools.run(name, args, ledger, known, state)
    private fun rupees(minor: Long) = BigDecimal(minor).movePointLeft(2).stripTrailingZeros()
    private fun figure(r: AgentTools.Result) = BigDecimal(r.json.getJSONObject("figure").get("rupees").toString()).stripTrailingZeros()
    private fun money(q: AskQuery) = ((Executor.run(q, ledger) as Outcome.Answered).answer.figure as Figure.Money).minor
    private val nov = JSONObject().put("month", "2026-11")

    @Test fun everyToolIsDeclaredOnceAndHasAnAllowList() {
        val d = AgentTools.declarations()
        val names = (0 until d.length()).map { d.getJSONObject(it).getString("name") }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.containsAll(listOf("query_total", "query_list", "query_breakdown", "query_trend", "query_compare", "query_exchange", "search_transactions",
            "get_transaction", "get_balance", "get_net_worth", "get_bills", "get_holdings", "get_coverage", "choose_option")))
        for (n in names) assertFalse("$n is refused", run(n, JSONObject().put("bogus", 1)).json.optJSONArray("error")?.toString()?.contains("there is no tool") ?: true)
    }

    @Test fun theDeclarationsStaySmallSinceEveryRequestCarriesThem() {
        val chars = AgentTools.declarations().toString().length
        // About 4,000 tokens: the period, filter and exclude schemas repeat in each tool; what they mean is said once in the instructions.
        // (Was 14,000 before exclude and final_answer, which a question like "except the 30k to Mammy" cannot be answered without.)
        assertTrue("$chars characters", chars < 16_500)
    }

    @Test fun figuresEqualTheExecutorsToThePaisa() {
        for (m in listOf("spending", "income", "invested", "net")) {
            val r = run("query_total", JSONObject().put("measure", m).put("period", nov))
            assertTrue(r.ok)
            assertEquals(m, rupees(money(AskQuery(Intent.Total, Measure.of(m), Period.Month(YearMonth.of(2026, 11))))), figure(r))
        }
        val tag = run("query_total", JSONObject().put("period", nov).put("filters", JSONObject().put("tag", JSONArray().put("Office travel"))))
        assertEquals(rupees(money(AskQuery(Intent.Total, Measure.Spending, Period.Month(YearMonth.of(2026, 11)), filters = Filters(tags = listOf("Office travel"))))), figure(tag))
        assertEquals(rupees(32000 + 6000), figure(tag))
        assertEquals(2, tag.json.getInt("count"))
    }

    @Test fun badArgumentsComeBackAsErrorsNeverAsADifferentQuestion() {
        fun errors(name: String, args: JSONObject) = run(name, args).json.getJSONArray("error").toString()
        assertTrue(errors("query_total", JSONObject().put("measure", "vibes")).contains("measure"))
        assertTrue(errors("query_total", JSONObject().put("filters", JSONObject().put("colour", "red"))).contains("colour"))
        assertTrue(errors("query_total", JSONObject().put("period", JSONObject().put("month", "Nov"))).contains("month"))
        assertTrue(errors("query_total", JSONObject().put("payee", "Arjun")).contains("unknown argument"))
        assertTrue(errors("query_list", JSONObject().put("limit", 900)).contains("limit"))
        assertTrue(errors("query_compare", JSONObject().put("period", nov)).contains("compare_to"))
        assertTrue(errors("search_transactions", JSONObject()).contains("at least one"))
        assertTrue(errors("get_transaction", JSONObject().put("id", 1)).contains("no transaction"))
        assertTrue(errors("choose_option", JSONObject().put("option", "o9")).contains("no option"))
        assertTrue(errors("make_payment", JSONObject()).contains("no tool"))
        assertTrue(errors("query_total", JSONObject().put("filters", JSONObject().put("category", JSONArray().put("Spaceships")))).contains("Spaceships"))
    }

    @Test fun rowsCarryIdsAndOnlyTheLastFourDigits() {
        val r = run("query_list", JSONObject().put("period", nov).put("filters", JSONObject().put("category", JSONArray().put("Eating out"))).put("limit", 2))
        val rows = r.json.getJSONArray("rows")
        assertEquals(2, rows.length())
        val first = rows.getJSONObject(0)
        assertTrue(first.has("id")); assertTrue(first.getString("account").endsWith("••2718"))
        val one = run("get_transaction", JSONObject().put("id", first.getLong("id")))
        assertTrue(one.ok); assertEquals(first.getLong("id"), one.json.getJSONObject("transaction").getLong("id"))
    }

    @Test fun aNameThatFitsSeveralPeopleOffersOptionsAndChoosingOneRunsIt() {
        val state = AgentTools.State()
        val r = run("query_total", JSONObject().put("period", nov).put("filters", JSONObject().put("payee", JSONArray().put("arjun"))), state)
        assertFalse(r.ok)
        assertNotNull(r.clarify)
        val options = r.json.getJSONArray("options")
        assertEquals(4, options.length())
        val all = (0 until options.length()).map { options.getJSONObject(it) }.first { it.getString("label").startsWith("All ") }
        val chosen = run("choose_option", JSONObject().put("option", all.getString("id")), state)
        assertTrue(chosen.ok)
        assertEquals(rupees(500_00 + 1_200_00 + 300_00), figure(chosen))
        // The model's pick answers this question only: that they are one person is offered to the owner to tap, never kept by the pick.
        val offered = chosen.offer!!.choices.single()
        assertEquals(setOf("arjun s", "arjun sharma", "arjun sethi"), offered.samePerson)
        assertEquals(chosen.answer!!.figure, ((Executor.run(offered.query, ledger) as Outcome.Answered).answer.figure))
        // An option that is one spelling offers nothing.
        val one = run("query_total", JSONObject().put("period", nov).put("filters", JSONObject().put("payee", JSONArray().put("arjun"))), state).json.getJSONArray("options")
        val single = (0 until one.length()).map { one.getJSONObject(it) }.first { it.getString("label") == "Arjun Sethi" }
        assertNull(run("choose_option", JSONObject().put("option", single.getString("id")), state).offer)
    }

    @Test fun compareSaysWhichCategoriesChanged() {
        val r = run("query_compare", JSONObject().put("period", nov).put("compare_to", JSONObject().put("month", "2026-10")))
        assertTrue(r.ok)
        val changes = r.json.getJSONArray("changes_by_category")
        val rent = (0 until changes.length()).map { changes.getJSONObject(it) }.first { it.getString("category") == "Rent" }
        assertEquals(BigDecimal(25000), BigDecimal(rent.get("change").toString()))
    }

    @Test fun theSumsAResultsWordsStateComeAsFiguresSinceWordsAreNeverReadForThem() {
        // A comparison's difference is in its sentence only: it comes as a figure too, so the model may write it.
        val cmp = run("query_compare", JSONObject().put("period", nov).put("compare_to", JSONObject().put("month", "2026-10")))
        val items = cmp.json.getJSONArray("items")
        val d = BigDecimal(items.getJSONObject(0).get("rupees").toString()) - BigDecimal(items.getJSONObject(1).get("rupees").toString())
        val said = Executor.rs(d.abs().movePointRight(2).toLong())
        assertTrue(cmp.json.getString("said"), cmp.json.getString("said").contains(said))
        assertEquals(emptyList<String>(), Grounding.ungrounded("November was $said more than October.", Grounding.facts(cmp.json)))
        // What a question left out, and how many payments it was.
        val ex = run("query_total", JSONObject().put("period", nov).put("exclude", JSONObject().put("category", JSONArray().put("Rent"))))
        assertTrue(ex.json.getString("said"), ex.json.getString("said").contains("excluding ₹25,000 in Rent on 2 Nov (1 payment)"))
        assertEquals(emptyList<String>(), Grounding.ungrounded("That leaves out the ₹25,000 rent, 1 payment.", Grounding.facts(ex.json)))
    }

    @Test fun everyResultsOwnSentenceIsGroundedByItsOwnFigures() {
        // Quoting the app's own sentence back is always allowed: each figure in it comes as a figure too, not only as words.
        val rent = JSONObject().put("category", JSONArray().put("Rent"))
        val calls = listOf(
            "query_total" to JSONObject().put("period", nov),
            "query_total" to JSONObject().put("period", nov).put("exclude", rent),
            "query_list" to JSONObject().put("period", nov),
            "query_breakdown" to JSONObject().put("period", nov).put("by", "categories"),
            "query_breakdown" to JSONObject().put("period", nov).put("by", "payees").put("rank", "count"),
            "query_trend" to JSONObject(),
            "query_compare" to JSONObject().put("period", nov).put("compare_to", JSONObject().put("month", "2026-10")),
            "query_compare" to JSONObject().put("period", nov).put("compare_to", JSONObject().put("month", "2026-10")).put("exclude", rent),
            "query_average" to JSONObject().put("period", nov),
            "query_average" to JSONObject().put("period", JSONObject().put("last_months", 3)).put("per", "month"),
            "query_exchange" to JSONObject().put("payee", JSONArray().put("Arjun Sharma")),
            "get_balance" to JSONObject(),
            "get_recurring" to JSONObject(),
        )
        for ((name, args) in calls) {
            val r = run(name, args)
            assertTrue("$name $args", r.ok)
            val said = r.json.getString("said")
            assertEquals("$name: $said", emptyList<String>(), Grounding.ungrounded(said, Grounding.facts(r.json)))
        }
    }

    @Test fun compareLeavingOutACategoryLeavesItOutOfTheChangesToo() {
        // "Why is November higher, leaving out rent": the changes are worked out on the same question, so Rent is not among them.
        val r = run("query_compare", JSONObject().put("period", nov).put("compare_to", JSONObject().put("month", "2026-10"))
            .put("exclude", JSONObject().put("category", JSONArray().put("Rent"))))
        assertTrue(r.ok)
        val changes = r.json.optJSONArray("changes_by_category") ?: JSONArray()
        val categories = (0 until changes.length()).map { changes.getJSONObject(it).getString("category") }
        assertFalse(categories.toString(), "Rent" in categories)
    }

    @Test fun exchangeSearchAndBalances() {
        val ex = run("query_exchange", JSONObject().put("payee", JSONArray().put("Arjun Sharma")))
        assertTrue(ex.ok)
        assertEquals(BigDecimal(-500).stripTrailingZeros(), figure(ex))   // 700 back less 1,200 sent
        val found = run("search_transactions", JSONObject().put("text", "Tamarind").put("min", 600))
        assertTrue(found.ok); assertTrue(found.json.getJSONArray("rows").length() >= 2)
        val bal = run("get_balance", JSONObject().put("account", "3141"))
        assertTrue(bal.ok); assertEquals(BigDecimal("123456.78"), figure(bal))
    }
}

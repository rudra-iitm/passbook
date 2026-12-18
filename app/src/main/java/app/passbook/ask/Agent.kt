package app.passbook.ask

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.format.TextStyle
import java.util.Locale

/**
 * A chat model that can call tools, spoken to in Gemini's own request shape: [contents] is the conversation as Gemini's `contents`,
 * [tools] its `functionDeclarations`. Returns the model's reply as one `content` object ({"role":"model","parts":[…]}), passed back
 * exactly as it came on the next request. The real one is [CloudAgentModel]; tests and the debug build script a fake.
 */
interface AgentModel {
    suspend fun generate(system: String, contents: JSONArray, tools: JSONArray): JSONObject
}

/** The model could not be asked or gave nothing usable: the network, the key, a limit. The question is then read on the phone instead. */
/**
 * The answer to one function call: its name, the result and, when the call carried one, its `id`. Gemini 3 models give every call
 * an id and Google asks for it back, so that answers to several calls in one reply are matched to the right call.
 */
internal fun functionAnswer(call: JSONObject, response: JSONObject): JSONObject = JSONObject().put("name", call.optString("name")).put("response", response)
    .also { o -> call.optString("id").takeIf { it.isNotEmpty() }?.let { o.put("id", it) } }

class AgentFailed(message: String) : Exception(message)

/**
 * One full-context conversation, kept in memory while Ask is open and never written anywhere: the context pack (built once), what each
 * earlier question came to, and every figure the app has worked out so far, which later answers may also rest on.
 */
class AgentMemory {
    var pack: JSONObject? = null
    /** One earlier question: the words asked, the answer given, and what the tools worked out for it, briefly. */
    data class Past(val question: String, val answer: String, val worked: String)
    val past = mutableListOf<Past>()
    val facts = Grounding.Facts()
    val state = AgentTools.State()
}

/** The instructions Gemini gets in full-context mode. Pure. */
object AgentPrompt {
    fun system(ledger: Ledger, owner: String?, pack: JSONObject): String {
        val today = ledger.today
        return """
You are Passbook's assistant inside the owner's personal-finance app on their phone in India. ${owner?.trim()?.takeIf { it.isNotEmpty() }?.let { "The owner's name is $it. " } ?: ""}Today is $today (${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}), Indian time. A week starts on Monday; a financial year runs 1 April to 31 March.
Money is Indian rupees (₹), written with Indian grouping (₹1,05,000) or in lakh (₹1.05 lakh) and crore. Spending is counted as the app's Home page counts it: refunds netted, transfers between the owner's own accounts and card bill payments left out.

Rules:
1. Every amount, count or date you state must come from a tool result in this conversation or from the context below. If you do not have a figure from a tool, call a tool, or say you do not know. Never estimate, add up or work out a figure yourself; use query tools for totals, differences and averages.
   To leave things out ("except the 30000 sent to Mammy", "without rent", "apart from Swiggy"), make ONE query call with them in exclude; never subtract one result from another, and never answer with the parts instead of the answer.
2. Use the context to understand who and what the owner means: match nicknames and partial names to payees (including other spellings of the same person), words to tags, titles, routines, categories and accounts. Pass names to tools as the context writes them.
3. When a tool says a name fits several things (needs_choice), ask the owner which they meant, briefly, unless they already said; then call choose_option.
4. For "why" or "what changed" questions, compare with query_compare and explain from its changes_by_category, saying what you compared.
5. Facts only: no investment, tax or legal advice, and no predictions. Say what the records show instead.
6. Answer briefly: one to three short sentences. The app shows the details (charts, rows) under your answer, so do not list every row. Reply in the language the owner used (English or Hinglish).
7. If the records cannot answer, say so plainly and suggest what can be asked.
8. Finish every answer by calling final_answer: your words in text, and in result the id of the one tool result whose figure is the answer (that figure must be in your words). The app shows that result's figure and details under your words. Leave result out when no single result is the answer.

${AgentTools.GUIDE}

Context: what Passbook knows about the owner's money (rupees; account numbers are only their last 4 digits):
${pack}
""".trim()
    }

    /** The correction sent once when a reply states figures no tool gave. */
    fun correction(ungrounded: List<String>): String =
        "These figures in your reply are not in any tool result or the context: ${ungrounded.take(6).joinToString(", ")}. Call a tool to get them, or answer without them. Reply again."
}

/**
 * Full-context answers: Gemini reads the question with the owner's context and calls [AgentTools] for every figure; the app checks every
 * figure in the reply ([Grounding]) before it is shown. At most [maxRounds] requests per question, each limited to [timeoutMs].
 * [enabled] is read before every request, so turning full context off stops the next one from going. Every request passes through
 * [AskPrivacy.redact] here, the one place it leaves; [secrets] (the key, statement passwords) are removed wherever they appear.
 */
class AskAgent(
    private val model: AgentModel,
    private val enabled: () -> Boolean,
    private val secrets: () -> Collection<String> = { emptyList() },
    private val maxRounds: Int = MAX_ROUNDS,
    private val timeoutMs: Long = 45_000,
) {
    companion object {
        const val MAX_ROUNDS = 6
        /** Tool calls run from one reply; more are answered with an error. */
        const val MAX_CALLS = 5
        /** Earlier questions carried into a new one. */
        const val MEMORY = 6
        const val OFF = "Full context was turned off, so nothing more was sent."
        const val UNCHECKED = "Gemini's wording could not be matched to your records, so this is Passbook's own answer."
        const val TOO_MANY = "That took more steps than allowed, so this is Passbook's own answer from the last one."
    }

    private fun past(m: AgentMemory): JSONArray = JSONArray().also { a ->
        for (p in m.past.takeLast(MEMORY)) {
            a.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", p.question))))
            a.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", p.answer + if (p.worked.isNotEmpty()) "\n[Worked out by Passbook for this answer: ${p.worked}]" else ""))))
        }
    }

    private suspend fun ask(system: String, contents: JSONArray, tools: JSONArray): JSONObject {
        val s = secrets()
        val safeSystem = AskPrivacy.redactLong(system, s)
        val safe = AskPrivacy.redact(contents, s)
        val reply = try { withTimeoutOrNull(timeoutMs) { model.generate(safeSystem, safe, tools) } }
            catch (e: CancellationException) { throw e } catch (e: AgentFailed) { throw e } catch (e: Exception) { throw AgentFailed("Gemini could not be reached.") }
        return reply ?: throw AgentFailed("Gemini took too long to answer.")
    }

    /**
     * Answers [question]. [onStep] is told each stage as it happens (reading, each tool call, the check). Throws [AgentFailed] when the
     * model cannot be asked at all; the caller then reads the question on the phone instead.
     */
    suspend fun answer(question: String, ledger: Ledger, known: Rules.Known, memory: AgentMemory, owner: String? = null, onStep: suspend (Step) -> Unit = {}): Outcome {
        if (!enabled()) return Outcome.CantAnswer(OFF, emptyList())
        val pack = memory.pack ?: AskPrivacy.redact(ContextPack.build(ledger, owner), secrets()).also { memory.pack = it; memory.facts.addAll(Grounding.facts(it)) }
        val system = AgentPrompt.system(ledger, owner, pack)
        val tools = JSONArray().put(JSONObject().put("functionDeclarations", AgentTools.declarations()))
        val contents = past(memory).put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", question.trim().take(1000)))))
        val results = mutableListOf<AgentTools.Result>()
        val turnFacts = Grounding.Facts().also { it.addAll(memory.facts) }
        var corrected = false
        var rounds = 0
        onStep(Step(StepKind.Read, AskPipeline.READ, AskPipeline.reader(Source.Agent), live = true))
        while (rounds < maxRounds) {
            if (!enabled()) return off(results)
            val reply = ask(system, contents, tools)
            rounds++
            if (!enabled()) return off(results)
            val parts = reply.optJSONArray("parts") ?: JSONArray()
            val calls = (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optJSONObject("functionCall") }
            if (rounds == 1) onStep(Step(StepKind.Read, AskPipeline.READ, AskPipeline.reader(Source.Agent), live = false))
            // final_answer ends the turn: its words are the reply, and the result it names is the one the answer's blocks are made from.
            val final = calls.firstOrNull { it.optString("name") == AgentTools.FINAL }
            if (calls.isNotEmpty() && final == null) {
                contents.put(JSONObject().put("role", "model").put("parts", parts))
                val responses = JSONArray()
                calls.forEachIndexed { i, call ->
                    val name = call.optString("name"); val args = call.optJSONObject("args") ?: JSONObject()
                    val n = results.size + 1
                    val r = if (i >= MAX_CALLS) AgentTools.Result(name, args, JSONObject().put("ok", false).put("error", JSONArray().put("too many calls at once; call it again")), "${AgentTools.verb(name)} · not run")
                        else {
                            onStep(Step(StepKind.Tool, AgentTools.verb(name), null, live = true, key = "tool-$n"))
                            AgentTools.run(name, args, ledger, known, memory.state)
                        }
                    results += r
                    Grounding.facts(r.json, turnFacts)
                    onStep(Step(StepKind.Tool, r.words.substringBefore(" → "), r.words.substringAfter(" → ", "").ifEmpty { null }, live = false, key = "tool-$n"))
                    responses.put(JSONObject().put("functionResponse", functionAnswer(call, r.json)))
                }
                contents.put(JSONObject().put("role", "user").put("parts", responses))
                continue
            }
            val said = final?.optJSONObject("args")
            val text = said?.optString("text")?.trim()
                ?: (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.takeIf { p -> !p.optBoolean("thought", false) }?.optString("text")?.takeIf { t -> t.isNotBlank() } }.joinToString("").trim()
            val pick = said?.optString("result")?.trim()?.takeIf { it.isNotEmpty() }
            if (text.isEmpty()) return fallback(results, UNCHECKED)
            val missing = Grounding.ungrounded(text, turnFacts)
            if (missing.isEmpty()) {
                onStep(Step(StepKind.Check, "Checking every figure", checked(text, turnFacts, corrected), live = false))
                memory.facts.addAll(turnFacts)
                remember(memory, question, text, results)
                return composed(text, results, pick)
            }
            if (corrected) {
                onStep(Step(StepKind.Check, "Checking every figure", "${missing.joinToString(", ")} not in your records · showing Passbook's own answer", live = false))
                return fallback(results, UNCHECKED).also { o -> if (o is Outcome.Composed) remember(memory, question, o.text, results) }
            }
            corrected = true
            onStep(Step(StepKind.Check, "Checking every figure", "${missing.joinToString(", ")} not in your records · asked again", live = true))
            contents.put(JSONObject().put("role", "model").put("parts", parts))
            // A call is answered by a function response, every call in the reply; plain words by plain words.
            contents.put(JSONObject().put("role", "user").put("parts", if (final == null) JSONArray().put(JSONObject().put("text", AgentPrompt.correction(missing))) else JSONArray().also { a ->
                calls.forEach { c ->
                    val r = if (c === final) JSONObject().put("ok", false).put("error", AgentPrompt.correction(missing)) else JSONObject().put("ok", false).put("error", "not run: final_answer ended the turn")
                    a.put(JSONObject().put("functionResponse", functionAnswer(c, r)))
                }
            }))
        }
        return fallback(results, TOO_MANY)
    }

    private fun checked(text: String, facts: Grounding.Facts, corrected: Boolean): String {
        val n = Grounding.figures(text, facts).size
        val base = when (n) { 0 -> "No figures to check"; 1 -> "1 figure, from your records"; else -> "$n figures, all from your records" }
        return if (corrected) "$base · after one correction" else base
    }

    private fun remember(m: AgentMemory, q: String, text: String, results: List<AgentTools.Result>) {
        // What each call came to, and for a name that fitted several things, the options still open, so "all are same" can pick one.
        val worked = results.filter { it.ok || it.clarify != null }.joinToString("; ") { r ->
            r.words + (r.json.optString("said").takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: "") +
                (r.json.optJSONArray("options")?.let { o -> " options: " + (0 until o.length()).joinToString(", ") { i -> o.getJSONObject(i).let { "${it.getString("id")} = ${it.getString("label")}" } } } ?: "")
        }.take(1500)
        m.past += AgentMemory.Past(q.trim().take(300), text.take(1200), worked)
    }

    /** The result an answer's blocks are made from: the last that has rows, items or a chart, else the last with an answer. */
    private fun primary(results: List<AgentTools.Result>): Answer? =
        results.lastOrNull { it.answer != null && (it.answer.rows.isNotEmpty() || it.answer.items.isNotEmpty() || it.answer.bars.isNotEmpty()) }?.answer ?: results.lastOrNull { it.answer != null }?.answer

    private fun clarify(results: List<AgentTools.Result>): Outcome.Clarify? = results.lastOrNull()?.clarify

    /** What the owner alone may decide, offered under the answer as a chip to tap ([AgentTools.Result.offer]). */
    private fun offer(results: List<AgentTools.Result>): Outcome.Clarify? = results.lastOrNull { it.offer != null }?.offer

    /**
     * Gemini's checked words, over the blocks of the one result it named as the answer, and only when that result's own figure is in its
     * words. Named none, or one whose figure it did not say: no figure is put up as the answer, only the words and what was worked out.
     */
    private fun composed(text: String, results: List<AgentTools.Result>, pick: String?): Outcome.Composed {
        val named = pick?.let { id -> results.firstOrNull { it.ok && it.json.optString("id") == id }?.answer }?.takeIf { Grounding.states(text, it.figure) }
        return Outcome.Composed(text, named, results.map { it.words }, clarify = clarify(results) ?: offer(results), used = used(results))
    }

    /** Every result worked out for the answer, in words, for the quiet list under it. */
    private fun used(results: List<AgentTools.Result>): List<String> = results.filter { it.ok }.map { it.words }

    private fun fallback(results: List<AgentTools.Result>, why: String): Outcome {
        val a = primary(results)
        clarify(results)?.let { c -> return Outcome.Composed(c.question, null, results.map { it.words }, null, clarify = c) }
        return if (a == null) Outcome.CantAnswer("I couldn't check an answer against your records, so no figure is given.", listOf(Help.WHAT_CAN_YOU_DO))
        // The app's own sentence is the answer's own, so its figure is the one put up.
        else Outcome.Composed(a.sentence, a, results.map { it.words }, why, clarify = offer(results), grounded = false, used = used(results))
    }

    private fun off(results: List<AgentTools.Result>): Outcome = Outcome.CantAnswer(OFF, emptyList(), results.takeIf { it.isNotEmpty() }?.let { "${it.size} step${if (it.size == 1) "" else "s"} were worked out on this phone before it was turned off." })
}

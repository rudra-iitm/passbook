package app.passbook.ask

import app.passbook.data.Seed
import app.passbook.data.TxnRow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [AskFixture]'s ledger and a little more for full-context answers: one first name under three spellings that are not plainly one
 * person, and a tag "Office travel" on rides in October and November. Invented names and amounts only. Today is 20 November 2026.
 */
object AgentFixture {
    private val cats = Seed.categories.associateBy { it.name }
    private var next = 900L
    private fun row(day: String, time: String, rupees: Double, payee: String, category: String, account: app.passbook.data.Account = AskFixture.teal, mode: String = "UPI") =
        TxnRow(++next, AskFixture.at(day, time), Math.round(rupees * 100), payee, cats.getValue(category).id, category, cats.getValue(category).kind,
            account.name, account.masked, true, day.take(7), payee, "cloud", mode, false)

    val arjunS = row("2026-11-06", "18:00", -500.0, "Arjun S", "People")
    val arjunSharma = row("2026-11-09", "19:00", -1_200.0, "Arjun Sharma", "People")
    val arjunSethi = row("2026-11-13", "20:00", -300.0, "Arjun Sethi", "People")
    val arjunBack = row("2026-11-15", "09:00", 700.0, "Arjun Sharma", "People")
    val octTaxi = row("2026-10-12", "09:10", -450.0, "Swift Cabs", "Transport", AskFixture.orbit, "CARD")

    val rows: List<TxnRow> = AskFixture.rows + listOf(arjunS, arjunSharma, arjunSethi, arjunBack, octTaxi)
    val tags: Map<Long, List<String>> = AskFixture.tags + mapOf(
        AskFixture.cab.id to listOf("Hill trip", "Work", "Office travel"), AskFixture.metro.id to listOf("Office travel"), octTaxi.id to listOf("Office travel"))

    fun ledger(aliases: List<Set<String>> = emptyList()) = Ledger(rows, AskFixture.accounts, AskFixture.today, AskFixture.zone, tags,
        aliases = { aliases }, apart = { emptyList() }, titles = emptyMap())

    // ---- a scripted model ----

    fun text(s: String): JSONObject = JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", s)))
    fun call(name: String, args: JSONObject = JSONObject()): JSONObject = calls(name to args)
    /** The reply that ends a turn, naming the result ([result], like "r1") that is the answer, or none. */
    fun done(text: String, result: String? = null): JSONObject = call(AgentTools.FINAL, JSONObject().put("text", text).also { if (result != null) it.put("result", result) })
    fun calls(vararg c: Pair<String, JSONObject>): JSONObject = JSONObject().put("role", "model").put("parts", JSONArray().also { a ->
        c.forEach { (n, args) -> a.put(JSONObject().put("functionCall", JSONObject().put("name", n).put("args", args)).put("thoughtSignature", "c2lnLWZvci10ZXN0cw==")) }
    })

    /** A model that answers from a script, one step per request, and keeps every request it was sent. */
    class Scripted(private val steps: List<(JSONArray) -> JSONObject>) : AgentModel {
        constructor(vararg replies: JSONObject) : this(replies.map { r -> { _: JSONArray -> r } })
        val systems = mutableListOf<String>()
        val requests = mutableListOf<JSONArray>()
        override suspend fun generate(system: String, contents: JSONArray, tools: JSONArray): JSONObject {
            systems += system; requests += JSONArray(contents.toString())
            val i = requests.size - 1
            if (i >= steps.size) error("the script has no step ${i + 1}")
            return steps[i](contents)
        }
        /** The last function response in the request [i], as the tool returned it. */
        fun lastResponse(i: Int): JSONObject {
            val c = requests[i]
            val parts = c.getJSONObject(c.length() - 1).getJSONArray("parts")
            return parts.getJSONObject(parts.length() - 1).getJSONObject("functionResponse").getJSONObject("response")
        }
    }
}

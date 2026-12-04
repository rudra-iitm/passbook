package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/**
 * Debug builds only: a scripted stand-in for Gemini, so full context can be looked at on an emulator with sample data and no key, and
 * nothing ever leaves the phone. It picks one tool by a few plain word rules, then says what the tool returned. Not a model; never in
 * the perf or release build (there [askDebugModel] is null).
 */
internal val askDebugModel: AgentModel? = ScriptedDemoModel()

private class ScriptedDemoModel : AgentModel {
    private fun text(s: String) = JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", s)))
    /** The answer, naming the one result it gives, as the instructions ask. */
    private fun answer(s: String, result: String?) = call(AgentTools.FINAL, JSONObject().put("text", s).also { if (result != null) it.put("result", result) })
    private fun call(name: String, args: JSONObject) = JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("functionCall", JSONObject().put("name", name).put("args", args))))
    private fun rs(rupees: Any) = app.passbook.ui.Money.plain(BigDecimal(rupees.toString()).movePointRight(2).toLong(), paise = BigDecimal(rupees.toString()).stripTrailingZeros().scale() > 0)

    override suspend fun generate(system: String, contents: JSONArray, tools: JSONArray): JSONObject {
        kotlinx.coroutines.delay(700)   // as a network round trip would take, so the stages can be seen
        val last = contents.getJSONObject(contents.length() - 1).getJSONArray("parts").getJSONObject(0)
        last.optJSONObject("functionResponse")?.let { return reply(it.getJSONObject("response")) }
        val q = last.optString("text").lowercase()
        val pack = runCatching { JSONObject(system.substringAfter("last 4 digits):").trim()) }.getOrNull() ?: JSONObject()
        val period = JSONObject().put("named", if ("last month" in q || "pichle" in q) "last_month" else "this_month")
        fun names(key: String, field: String) = pack.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString(field) } }.orEmpty()
        return when {
            "what can you do" in q || q.startsWith("help") -> answer("I can add up what you spent and where, find any payment, compare months and explain what changed, and tell you balances, bills and investments. Ask in your own words.", null)
            "why" in q || "higher" in q || "changed" in q || "compare" in q ->
                call("query_compare", JSONObject().put("period", JSONObject().put("named", "this_month")).put("compare_to", JSONObject().put("named", "last_month")))
            else -> {
                val tag = names("tags", "name").firstOrNull { it.lowercase() in q }
                val payee = names("top_payees_last_6_months", "name").firstOrNull { p -> p.lowercase().split(' ').first().let { it.length > 2 && it in q } }
                val category = pack.optJSONObject("categories")?.optJSONArray("built_in")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().firstOrNull { it.lowercase() in q }
                // "Except …": left out in the same call, as the instructions say, never subtracted afterwards.
                val except = Regex("\\b(?:except|excluding|without|apart from|other than)\\s+(?:the\\s+)?(?:(?:rs\\.?|₹)\\s*)?([\\d,]+)?\\s*(?:k\\b)?\\s*(?:sent|paid)?\\s*(?:to\\s+)?([a-z][a-z .]+?)(?=\\s+(?:how|what|this|last|in|on)\\b|[?,]|$)").find(q)
                val filters = JSONObject()
                when {
                    tag != null -> filters.put("tag", JSONArray().put(tag))
                    payee != null -> filters.put("payee", JSONArray().put(payee))
                    category != null -> filters.put("category", JSONArray().put(category))
                }
                call("query_total", JSONObject().put("period", period).also { if (filters.length() > 0) it.put("filters", filters) }.also { a ->
                    except?.let { m -> a.put("exclude", JSONObject().put("payee", JSONArray().put(m.groupValues[2].trim())).also { x -> m.groupValues[1].replace(",", "").toLongOrNull()?.let { n -> x.put("amount", if (Regex("\\d\\s*k\\b").containsMatchIn(m.value)) n * 1000 else n) } }) }
                })
            }
        }
    }

    private fun reply(r: JSONObject): JSONObject {
        if (r.has("needs_choice")) return text(r.getString("needs_choice"))
        if (!r.optBoolean("ok")) return answer(r.optString("not_found").ifEmpty { "I couldn't find that in your records." }, null)
        val id = r.optString("id").ifEmpty { null }
        val changes = r.optJSONArray("changes_by_category")
        if (changes != null && changes.length() > 0) {
            val items = r.getJSONArray("items")
            val top = changes.getJSONObject(0)
            val up = BigDecimal(top.get("change").toString())
            return answer("This month you've spent ${rs(items.getJSONObject(0).get("rupees"))} so far, against ${rs(items.getJSONObject(1).get("rupees"))} last month. " +
                "The biggest change is ${top.getString("category")}, ${if (up.signum() >= 0) "up" else "down"} ${rs(up.abs())}.", id)
        }
        val fig = r.optJSONObject("figure")?.opt("rupees")
        val count = r.optInt("count", -1)
        // The app's own sentence says what was left out; quoting it keeps every figure the app's.
        return answer(if (fig != null && !r.optString("said").contains("excluding")) "That comes to ${rs(fig)}" + (if (count > 0) ", over $count payment${if (count == 1) "" else "s"}." else ".") else r.optString("said"), id)
    }
}

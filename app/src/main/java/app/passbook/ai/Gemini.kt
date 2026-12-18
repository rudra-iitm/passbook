package app.passbook.ai

import app.passbook.data.Email
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val FIELDS = """type (transaction | balance | fund_purchase | none), direction (out | in), amount (digits with decimals, no commas or symbol), last4 (last digits of the account or card as shown), account_kind (bank | card), institution (the bank's name, e.g. "Axis Bank"), date (YYYY-MM-DD), time (HH:MM:SS or empty), payee_raw (the other party exactly as written in the email, or empty), payee (a clean display name for payee_raw: fix capitals and truncation, keep people's names unchanged), mode (UPI | CARD | NEFT | IMPS | MANDATE | ATM | OTHER), reference (the transaction reference exactly as written, or empty), category, scheme, units, nav, order_id"""

private fun rules(): String = """
A transaction is money that has actually moved in or out of the reader's own account or card. A balance is a statement of available balance. A fund_purchase is a confirmation that mutual fund units were allocated. Everything else (offers, OTPs, set-up confirmations, notices, reports, failed or declined payments) is none.
Copy numbers exactly as they appear. Never calculate, round or guess a number. If a field is not in the email, leave it empty.
For an outgoing transaction choose category from: ${Categories.outgoing.joinToString(", ")}. For an incoming one choose from: ${Categories.incoming.joinToString(", ")}. Leave category empty if unsure. Money sent to a person is "People".
""".trim()

private fun emailText(e: Email): String = Verify.normalise(e).take(1400)

private fun JSONObject.s(k: String): String = if (isNull(k)) "" else optString(k, "")
private fun toExtracted(o: JSONObject) = Extracted(
    o.s("type"), o.s("direction"), o.s("amount"), o.s("last4"), o.s("account_kind"), o.s("institution"), o.s("date"), o.s("time"),
    o.s("payee"), o.s("payee_raw"), o.s("mode"), o.s("reference"), o.s("category"), o.s("scheme"), o.s("units"), o.s("nav"), o.s("order_id"),
)

/** When the email arrived, in Indian time: the dates inside these emails are Indian dates, so a UTC stamp would be a day behind before 5:30 am. */
private val IST = java.time.ZoneId.of("Asia/Kolkata")
internal fun receivedText(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(IST).toLocalDateTime().withNano(0).toString() + " IST"

/** Gemini over the network: the primary reader. Email text is sent to Google's API with the user's own key. */
object GeminiCloud {
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    /**
     * Tried in order when a model is overloaded, unknown or cannot take the request. gemini-3.1-flash-lite was here until
     * 2026-12-18: Google deprecated it with a shutdown on 2027-05-07 and no automatic routing (docs/AI_ARCHITECTURE.md).
     */
    val FALLBACK_MODELS = listOf("gemini-3.6-flash", "gemini-3.8-flash")

    /**
     * A refusal from the API. [badKey]: the key itself was refused, which is the same on every model, so the cloud stops for the
     * run. Google answers a wrong key with 400 INVALID_ARGUMENT and the reason API_KEY_INVALID, the same code it gives a request
     * it cannot take (a setting one model does not support), so the code alone cannot tell the two apart.
     */
    class Failed(val code: Int, val quota: Boolean, message: String, val badKey: Boolean = code == 401 || code == 403) : Exception(message)

    /** Turns an error answer into [Failed], reading Google's `error.status`, `error.message` and `error.details[].reason`. */
    internal fun failure(code: Int, text: String): Failed {
        val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        val why = error?.optString("message").orEmpty().take(120)
        val reasons = error?.optJSONArray("details")?.let { d -> (0 until d.length()).mapNotNull { d.optJSONObject(it)?.optString("reason")?.takeIf(String::isNotEmpty) } }.orEmpty()
        val keyRefused = code == 401 || code == 403 || reasons.any { it.startsWith("API_KEY_") } || (code == 400 && why.contains("API key", ignoreCase = true))
        return Failed(code, code == 429, why.ifEmpty { "Gemini answered $code" }, keyRefused)
    }

    /** A 200 answer that is not JSON (a proxy page, a cut-off body) is treated like a busy server, so it is retried instead of ending the sync. */
    private fun envelope(text: String): JSONObject = try { JSONObject(text) } catch (e: org.json.JSONException) { throw Failed(502, false, "Gemini sent an unreadable answer") }

    /** One prompt, one JSON answer as text. Used for statements, where the caller checks every value against the document. */
    suspend fun ask(key: String, model: String, prompt: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0).put("maxOutputTokens", 32000))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/${java.net.URLEncoder.encode(model, "UTF-8")}:generateContent").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 180000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw failure(code, text)
            val parts = envelope(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            buildString { if (parts != null) for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty()) }
                .trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        } finally { c.disconnect() }
    }

    /**
     * One turn of a conversation with tools (function calling): [system] as the system instruction, [contents] as the conversation so far,
     * [tools] as the request's `tools`. Returns the reply's `content` ({"role":"model","parts":[…]}) exactly as it came, so a
     * `functionCall` part and any `thoughtSignature` with it can be handed back on the next turn. Same time limits and errors as [ask].
     */
    suspend fun generate(key: String, model: String, system: String, contents: JSONArray, tools: JSONArray, maxOutputTokens: Int = 2048): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("tools", tools)
            .put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "AUTO")))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", maxOutputTokens))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/${java.net.URLEncoder.encode(model, "UTF-8")}:generateContent").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw failure(code, text)
            envelope(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content") ?: throw Failed(502, false, "Gemini sent no answer")
        } finally { c.disconnect() }
    }

    /** Reads several emails in one request. The result has one entry per email, null where the model gave nothing usable. */
    suspend fun extract(key: String, model: String, emails: List<Email>): List<Extracted?> = withContext(Dispatchers.IO) {
        val prompt = buildString {
            append("You read bank and investment emails from India and return what each one says as JSON.\n")
            append(rules()).append("\n\n")
            append("Return a JSON array with exactly one object per email, in order. Each object has: i (the email number), ").append(FIELDS).append(".\n\n")
            emails.forEachIndexed { i, e -> append("EMAIL ").append(i).append(" (received ").append(receivedText(e.receivedAt)).append(", from ").append(e.sender).append("):\n").append(emailText(e)).append("\n\n") }
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/${java.net.URLEncoder.encode(model, "UTF-8")}:generateContent").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20000; c.readTimeout = 90000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("x-goog-api-key", key)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw failure(code, text)
            val answer = envelope(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text").orEmpty()
            val array = runCatching { JSONArray(answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()) }.getOrNull() ?: throw Failed(502, false, "Gemini sent an unreadable answer")   // retried like a busy server, rather than counted as an answer for each email
            byEmail(array, emails.size).map { o -> o?.let(::toExtracted) }
        } finally { c.disconnect() }
    }

    /**
     * Each answer in a batch, put with the email it names (its place in the array when it names none). Answers naming an email not in
     * the batch are ignored, and when two name the same email neither is used: which is right cannot be told, and a reading given to
     * the wrong email could be a "nothing here" on a real payment. An email left without an answer is read on the phone instead.
     */
    internal fun byEmail(array: JSONArray, n: Int): List<JSONObject?> {
        val claimed = (0 until array.length()).mapNotNull { j -> array.optJSONObject(j)?.let { it.optInt("i", j) to it } }.filter { it.first in 0 until n }
        val once = claimed.groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }
        return (0 until n).map { once[it]?.single() }
    }
}

/** Gemini Nano on the phone: the fallback when the cloud reader is unavailable. Nothing leaves the device. */
object GeminiNano {
    /** Why the phone's model gave no answer; [OnDevice.worthRetrying] says whether the next email is worth a try. */
    class Refused(val why: OnDevice.Why, detail: String) : Exception(detail.ifEmpty { why.name })

    suspend fun ready(): Boolean = OnDevice.usable()

    /** One email per prompt; the small model answers as JSON for a single object. Null when it answered but not usably. */
    suspend fun extract(email: Email): Extracted? {
        val system = "You read one bank or investment email from India and return what it says as one JSON object.\n" + rules()
        val prompt = "## Fields\n" + FIELDS + "\n\n## Email (received " + receivedText(email.receivedAt) + ", from " + email.sender + ")\n" + emailText(email).take(1000) + "\n\n## JSON object\n"
        val answer = when (val a = OnDevice.ask(system, prompt, maxOutputTokens = 400, timeoutMs = 45_000)) {
            is OnDevice.Text -> a.text
            is OnDevice.Refused -> throw Refused(a.why, a.detail)
        }
        val json = Regex("\\{[\\s\\S]*\\}").find(answer)?.value ?: return null
        return runCatching { toExtracted(JSONObject(json)) }.getOrNull()
    }
}

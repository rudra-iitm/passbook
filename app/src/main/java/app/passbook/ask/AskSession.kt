package app.passbook.ask

import app.passbook.data.TxnRow
import java.time.LocalDate

/** One question asked and what came of it. [source] is how it was read; null for an answer that needed no reading (a chip). */
data class Turn(val id: Int, val question: String, val outcome: Outcome?, val source: Source? = null,
    /** The stages it went through, as they happened ([AskPipeline]). */
    val steps: List<Step> = emptyList(),
    /** How the page sets the outcome out ([Present]); null until there is an outcome. */
    val blocks: List<Block>? = null) {
    val thinking: Boolean get() = outcome == null
}

/**
 * The conversation's rules, apart from the screen so they are tested: what an interpretation becomes, and which query a follow-up
 * leans on. The conversation lives in memory for the session only; nothing here is written anywhere.
 */
object AskFlow {
    const val CANT = "I can't answer that yet."
    const val NO_ADVICE = "Passbook only reports what your own records show. It does not advise on what to buy, sell or invest in, or predict what will happen."
    const val NO_TAX_ADVICE = "Passbook only reports what your own records show. It gives no tax or legal advice; your tax-year totals are under Tax."

    /** The chip a refusal offers once, in private mode: it opens the consent screen for full context, and asks nothing itself. */
    const val FULL_CONTEXT = "Turn on full context"

    /** A refusal's chips: [FULL_CONTEXT] first when [offerFullContext], then what can be asked instead. Three at most. */
    fun chips(suggestions: List<String>, offerFullContext: Boolean): List<String> = ((if (offerFullContext) listOf(FULL_CONTEXT) else emptyList()) + suggestions).distinct().take(3)

    /** What a reading of the question comes to, run on [ledger]. [offerFullContext]: a refusal offers [FULL_CONTEXT] ([chips]). */
    fun outcome(r: Interpreter.Result, ledger: Ledger, previous: AskQuery?, offerFullContext: Boolean = false): Outcome = when (r) {
        is Interpreter.Read -> Executor.ask(r.query, ledger)
        is Interpreter.AdviceAsked -> when (r.topic) {
            Rules.AdviceTopic.Investing -> Outcome.Advice(NO_ADVICE, (Executor.run(AskQuery(Intent.Holdings, holdings = HoldingsShow.Value), ledger) as? Outcome.Answered)?.answer)
            Rules.AdviceTopic.Tax -> Outcome.Advice(NO_TAX_ADVICE)
            Rules.AdviceTopic.Other -> Outcome.Advice(NO_ADVICE)
        }
        is Interpreter.Talk -> when (r.kind) {
            Help.Kind.Help -> Outcome.Help(Help.LEAD, Help.groups(ledger, Rules.Known.of(ledger)) { Rules.parse(it, ledger.today, Rules.Known.of(ledger)) is Rules.Understood }, Help.LIMITS)
            Help.Kind.Greeting -> Outcome.Said(Help.HELLO, Help.starters)
            Help.Kind.Thanks -> Outcome.Said(Help.WELCOME, emptyList())
            Help.Kind.Identity -> Outcome.Said(Help.WHO, listOf(Help.WHAT_CAN_YOU_DO))
        }
        is Interpreter.Unsupported -> Outcome.CantAnswer(CANT, chips(listOf(Help.WHAT_CAN_YOU_DO) + Suggest.near(previous), offerFullContext), "${if (r.source == Source.Nano) "On-device Gemini" else "Gemini cloud"} read it as something your records do not hold.")
        is Interpreter.AskedBack -> Outcome.CantAnswer(r.message, listOfNotNull(r.plain, Help.WHAT_CAN_YOU_DO))
        is Interpreter.NotRead -> Outcome.CantAnswer(CANT, chips(listOf(Help.WHAT_CAN_YOU_DO) + if (previous != null) Suggest.near(previous) else Suggest.general, offerFullContext), r.notes.distinct().joinToString(" ").ifEmpty { null })
    }

    /** The query the next question may follow on from: the newest answered one. */
    fun lastQuery(turns: List<Turn>): AskQuery? = turns.asReversed().firstNotNullOfOrNull { (it.outcome as? Outcome.Answered)?.answer?.query }

    /** The rows an answer shows before "Show all". */
    const val SHOWN = 5

    fun shown(rows: List<TxnRow>, all: Boolean): List<TxnRow> = if (all) rows else rows.take(SHOWN)
}

/** When a search reads like a question, Search offers to ask it. */
object AskEntry {
    private val starts = Regex("^(how|what|whats|what's|when|which|who|where|why|show|list|compare|top|biggest|largest|smallest|total|average|kitna|kitne|is|are|did|do|does|net worth|balance|spent|spending)\\b", RegexOption.IGNORE_CASE)

    private val askWords = Regex("^(how|what|whats|what's|when|which|who|where|why|kitna|kitne|kitni|kab|kaha|kahan|kya|did|do|does|is|are|show|list|compare|top|biggest|largest|smallest|total|average)\\b", RegexOption.IGNORE_CASE)

    /**
     * Whether Search offers "Ask Passbook: …" as its first row: as soon as there are two words, or one word that starts a question
     * ("kitna", "how"). Asking is one tap away, never automatic; the keyboard's search key asks only what [looksLikeQuestion].
     */
    fun offerAsk(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        return t.split(Regex("\\s+")).size >= 2 || askWords.containsMatchIn(t)
    }

    fun looksLikeQuestion(text: String, today: LocalDate): Boolean {
        val t = text.trim()
        if (t.length < 4 || t.split(Regex("\\s+")).size < 2) return false
        return t.endsWith("?") || starts.containsMatchIn(t) || Rules.parse(t, today) is Rules.Understood
    }
}

/** The one quiet line on Ask's opening page about where questions are read, true to the switches as they are; and what is never sent. */
object AskPrivacy {
    /** The longest any one text may be when it leaves the phone: a name, a title or a note fits; a pasted email or statement does not. */
    const val MAX_TEXT = 160
    const val REMOVED = "[removed]"

    private val apiKey = Regex("AIza[0-9A-Za-z_\\-]{20,}")
    private val oauth = Regex("ya29\\.[0-9A-Za-z_\\-.]+|(?i)bearer\\s+[0-9A-Za-z_\\-.=]{12,}|1//[0-9A-Za-z_\\-]{20,}")
    /** Nine or more digits in a run, allowing spaces or dashes between groups: an account, card, phone or reference number. */
    private val longNumber = Regex("(?<![0-9])[0-9](?:[ \\-]?[0-9]){8,}(?![0-9])")

    /**
     * Makes one text safe to send to Gemini in full-context mode: every long number is cut to its last four digits ("••3141"), anything
     * shaped like an API key or a Google sign-in token is removed, each of [secrets] (the Gemini key, statement passwords) is removed
     * wherever it appears, and the text is cut to [MAX_TEXT] characters, so no statement text or email body can ride along in a field.
     * Pure; applied to every request at the one place it is sent ([AskAgent]).
     */
    fun redact(text: String, secrets: Collection<String> = emptyList()): String {
        val t = redactLong(text, secrets)
        return if (t.length > MAX_TEXT) t.take(MAX_TEXT - 1) + "…" else t
    }

    /** [redact] applied to every text in [json], keys kept as they are; numbers and flags are left alone. Returns a new object. */
    fun redact(json: org.json.JSONObject, secrets: Collection<String> = emptyList(), long: Set<String> = LONG): org.json.JSONObject {
        val out = org.json.JSONObject()
        // Gemini's own opaque token for its reasoning is handed back exactly as it came; it holds nothing of the owner's.
        for (k in json.keys()) out.put(k, if (k in OPAQUE) json.opt(k) else redactValue(json.opt(k), secrets, k in long, long))
        return out
    }

    private val OPAQUE = setOf("thoughtSignature", "thought_signature")

    fun redact(json: org.json.JSONArray, secrets: Collection<String> = emptyList(), long: Set<String> = LONG): org.json.JSONArray =
        org.json.JSONArray().also { a -> for (i in 0 until json.length()) a.put(redactValue(json.opt(i), secrets, false, long)) }

    /**
     * Fields whose text is the conversation itself (the owner's question, the model's own words, the instructions): numbers and keys are
     * still cut from them, but not their length.
     */
    val LONG = setOf("text", "said", "counted", "how", "needs_choice", "note", "coverage", "detail", "not_found")

    private fun redactValue(v: Any?, secrets: Collection<String>, longOk: Boolean, long: Set<String>): Any? = when (v) {
        is String -> if (longOk) redactLong(v, secrets) else redact(v, secrets)
        is org.json.JSONObject -> redact(v, secrets, long)
        is org.json.JSONArray -> redact(v, secrets, long)
        else -> v
    }

    /** As [redact], without the cut to [MAX_TEXT]. */
    fun redactLong(text: String, secrets: Collection<String> = emptyList()): String {
        var t = text
        for (s in secrets) if (s.length >= 4) t = t.replace(s, REMOVED)
        t = apiKey.replace(t, REMOVED)
        t = oauth.replace(t, REMOVED)
        return longNumber.replace(t) { m -> "••" + m.value.filter(Char::isDigit).takeLast(4) }
    }

    fun line(cloudOn: Boolean, onDevice: Boolean, fullContext: Boolean = false): String = when {
        fullContext -> "Full context is on: your question and the parts of your records needed to answer it go to Google's Gemini with your key. Figures are worked out on this phone."
        cloudOn -> "Figures are always worked out on this phone. A question it can't read may go to a cloud model, words only."
        onDevice -> "Read and worked out on this phone, by fixed rules or the on-device model. Nothing leaves it."
        else -> "Read and worked out on this phone, from your own records. Nothing leaves it."
    }
}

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

    /** What a reading of the question comes to, run on [ledger]. */
    fun outcome(r: Interpreter.Result, ledger: Ledger, previous: AskQuery?): Outcome = when (r) {
        is Interpreter.Read -> Executor.run(r.query, ledger)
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
        is Interpreter.Unsupported -> Outcome.CantAnswer(CANT, (listOf(Help.WHAT_CAN_YOU_DO) + Suggest.near(previous)).take(3), "${if (r.source == Source.Nano) "On-device Gemini" else "Gemini cloud"} read it as something your records do not hold.")
        is Interpreter.NotRead -> Outcome.CantAnswer(CANT, (listOf(Help.WHAT_CAN_YOU_DO) + if (previous != null) Suggest.near(previous) else Suggest.general).take(3), r.notes.distinct().joinToString(" ").ifEmpty { null })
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

/** The one quiet line on Ask's opening page about where questions are read, true to the switches as they are. */
object AskPrivacy {
    fun line(cloudOn: Boolean, onDevice: Boolean): String = when {
        cloudOn -> "Figures are always worked out on this phone. A question it can't read may go to a cloud model, words only."
        onDevice -> "Read and worked out on this phone, by fixed rules or the on-device model. Nothing leaves it."
        else -> "Read and worked out on this phone, from your own records. Nothing leaves it."
    }
}

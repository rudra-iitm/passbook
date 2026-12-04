package app.passbook.ask

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate

/** The stages a question really goes through, in order. Only the ones that happen are shown. */
enum class StepKind { Read, Match, Tool, Run, Compose, Check }

/**
 * One stage as the page shows it. [live] is true while it is still going on (a model reading the question, the ledger being run),
 * false once [detail] says what came of it. A later step with the same [key] replaces it: one per kind, except a full-context answer's
 * tool calls, which are each their own.
 */
data class Step(val kind: StepKind, val title: String, val detail: String?, val live: Boolean, val key: String = kind.name)

sealed interface AskEvent {
    /** A stage began or ended; a later event for the same [Step.kind] replaces the earlier one. */
    data class Stage(val step: Step) : AskEvent
    /** The end: what the question came to, how it was read, and how the page sets it out. */
    data class Finished(val outcome: Outcome, val source: Source?, val blocks: List<Block>) : AskEvent
}

/**
 * A question from words to answer, as a flow of what is happening. Nothing is staged: each event is sent when the work it names
 * starts or ends, so a question the rules read on the phone sends them all within milliseconds, and one a model reads waits on the
 * model at "Reading your question". Cancelling the collector cancels the model call.
 */
object AskPipeline {
    const val READ = "Reading your question"
    const val MATCH = "Matching names"
    fun runTitle(n: Int) = "Running it over $n transaction${if (n == 1) "" else "s"}"
    const val CHECK = "Checking against statements"

    /** Who reads a question, in the page's words: no product names, only where it happens. */
    fun reader(s: Source): String = when (s) {
        Source.Rules -> "On this phone"
        Source.Nano -> "On-device model"
        Source.Cloud -> "Cloud model · only the words are sent"
        Source.Agent -> "Gemini · full context"
    }

    fun run(text: String, previous: AskQuery?, today: LocalDate, ledger: Ledger, interpreter: Interpreter, known: Rules.Known = Rules.Known.of(ledger),
        /** The clarifying question still open, if the last turn asked one: a typed reply belongs to it first. */
        pending: Outcome.Clarify? = null,
        /** Told the payee keys a reply said are one person, to remember ([PayeeAliases]). */
        samePerson: (Set<String>) -> Unit = { PayeeAliases.add(null, it) },
        /** A refusal may offer to turn on full context ([AskFlow.FULL_CONTEXT]); the page offers it once a session. */
        offerFullContext: Boolean = false): Flow<AskEvent> = flow {
        if (pending != null) {
            // Matched here, against the question's own choices; never sent to a model as a fresh question.
            when (val reply = ClarifyReply.of(text, pending) { Rules.parse(it, today, known) is Rules.Understood }) {
                is ClarifyReply.Picked -> {
                    reply.choice.samePerson?.let(samePerson)
                    emit(AskEvent.Stage(Step(StepKind.Read, READ, "On this phone · your reply picked “${reply.choice.label}”", live = false)))
                    answer(reply.choice.query, ledger, known)
                    return@flow
                }
                ClarifyReply.Unclear -> {
                    emit(AskEvent.Stage(Step(StepKind.Read, READ, "On this phone · a reply to the question above", live = false)))
                    emit(AskEvent.Finished(Outcome.Clarify(ClarifyReply.AGAIN, pending.choices), Source.Rules, emptyList()))
                    return@flow
                }
                ClarifyReply.NewQuestion -> {}
            }
        }
        emit(AskEvent.Stage(Step(StepKind.Read, READ, reader(Source.Rules), live = true)))
        val r = interpreter.interpret(text, previous, today, known) { s -> emit(AskEvent.Stage(Step(StepKind.Read, READ, reader(s), live = true))) }
        val source = (r as? Interpreter.Read)?.source ?: (r as? Interpreter.Unsupported)?.source ?: Source.Rules.takeIf { r is Interpreter.Talk || r is Interpreter.AskedBack }
        emit(AskEvent.Stage(Step(StepKind.Read, READ, when (r) {
            is Interpreter.Read -> reader(r.source)
            is Interpreter.Unsupported -> reader(r.source) + " · not something your records hold"
            is Interpreter.AdviceAsked -> reader(Source.Rules) + " · asks for advice"
            is Interpreter.Talk -> reader(Source.Rules) + " · a question about Ask"
            is Interpreter.AskedBack -> reader(Source.Rules) + " · leaves out something it does not name"
            is Interpreter.NotRead -> "Could not be read"
        }, live = false)))
        if (r is Interpreter.Read) {
            match(r.query, ledger)?.let { emit(AskEvent.Stage(Step(StepKind.Match, MATCH, it, live = false))) }
            emit(AskEvent.Stage(Step(StepKind.Run, runTitle(ledger.rows.size), null, live = true)))
        }
        val outcome = AskFlow.outcome(r, ledger, previous, offerFullContext)
        if (r is Interpreter.Read) emit(AskEvent.Stage(Step(StepKind.Run, runTitle(ledger.rows.size), "With the same rules as every page", live = false)))
        val answer = (outcome as? Outcome.Answered)?.answer ?: (outcome as? Outcome.Advice)?.facts
        check(answer)?.let { emit(AskEvent.Stage(Step(StepKind.Check, CHECK, it, live = false))) }
        emit(AskEvent.Finished(outcome, source, blocks(outcome, ledger, known)))
    }

    /**
     * A question that is already a query (a tapped chip, a row, a choice): nothing to read, so the first stage says so, and the rest
     * run as for a typed question.
     */
    fun chosen(q: AskQuery, ledger: Ledger, known: Rules.Known = Rules.Known.of(ledger)): Flow<AskEvent> = flow {
        emit(AskEvent.Stage(Step(StepKind.Read, READ, "Picked by a tap · nothing to read", live = false)))
        answer(q, ledger, known)
    }

    /** A query already settled, run to its answer: matched, run and checked, as for a typed question. */
    private suspend fun kotlinx.coroutines.flow.FlowCollector<AskEvent>.answer(q: AskQuery, ledger: Ledger, known: Rules.Known) {
        match(q, ledger)?.let { emit(AskEvent.Stage(Step(StepKind.Match, MATCH, it, live = false))) }
        emit(AskEvent.Stage(Step(StepKind.Run, runTitle(ledger.rows.size), null, live = true)))
        val outcome = Executor.ask(q, ledger)
        emit(AskEvent.Stage(Step(StepKind.Run, runTitle(ledger.rows.size), "With the same rules as every page", live = false)))
        check((outcome as? Outcome.Answered)?.answer)?.let { emit(AskEvent.Stage(Step(StepKind.Check, CHECK, it, live = false))) }
        emit(AskEvent.Finished(outcome, Source.Rules, blocks(outcome, ledger, known)))
    }

    /** The blocks of an outcome: an answer's own; for advice, its facts' only. */
    fun blocks(o: Outcome, ledger: Ledger, known: Rules.Known): List<Block> = when (o) {
        is Outcome.Answered -> Present.blocks(o.answer, ledger, known)
        is Outcome.Advice -> o.facts?.let { Present.blocks(it, ledger, known) }.orEmpty()
        // Gemini's checked words stand above, so the headline keeps its figure and drops the app's own sentence, unless that sentence is the answer.
        // With no result named as the answer, no figure is put up and no callout drawn: the words stand alone, with what was worked out.
        is Outcome.Composed -> o.answer?.let { a -> Present.blocks(a, ledger, known).map { b -> if (b is Block.Headline && o.grounded) b.copy(sentence = "") else b } }
            ?: listOfNotNull(o.used.takeIf { it.isNotEmpty() }?.let { Block.Used(it) })
        else -> emptyList()
    }

    /**
     * A question in full-context mode: Gemini with the owner's context and the app's tools ([AskAgent]). When Gemini cannot be asked at
     * all (no connection, the key refused, a limit), the question is read on this phone instead by [onPhone], and the page says why.
     */
    fun agent(text: String, ledger: Ledger, known: Rules.Known, agent: AskAgent, memory: AgentMemory, owner: String?, onPhone: () -> Flow<AskEvent>): Flow<AskEvent> = flow {
        val outcome = try { agent.answer(text, ledger, known, memory, owner) { emit(AskEvent.Stage(it)) } }
        catch (e: AgentFailed) {
            emit(AskEvent.Stage(Step(StepKind.Compose, "Gemini could not answer", (e.message ?: "") + " Read on this phone instead.", live = false)))
            onPhone().collect { ev -> emit(ev) }
            return@flow
        }
        emit(AskEvent.Finished(outcome, Source.Agent, blocks(outcome, ledger, known)))
    }

    /** What the question's words were matched to on the phone, or null when it named no payee, tag, routine or title. */
    fun match(q: AskQuery, ledger: Ledger): String? {
        val f = q.filters
        // A title the owner gave: matched on the phone, said with how many payments carry it.
        val title = f.text?.let { t -> ledger.titles.values.firstOrNull { it.equals(t, ignoreCase = true) } }
        val titled = title?.let { t -> "title $t → ${ledger.titles.count { (id, v) -> v.equals(t, ignoreCase = true) && ledger.rows.any { it.id == id } }.let { n -> "$n payment${if (n == 1) "" else "s"}" }}" }
        if (f.payees.isEmpty() && f.tags.isEmpty() && f.routine == null) return titled
        val r = (Resolver.resolve(q, ledger) { emptyList() } as? Resolver.Ok)?.r ?: return titled
        fun list(names: List<String>) = if (names.size <= 3) names.joinToString(", ") else names.take(2).joinToString(", ") + " and ${names.size - 2} more"
        return listOfNotNull(
            if (r.payeeNames.isNotEmpty() && !f.payeeExact) "${f.payees.joinToString(" or ")} → ${list(r.payeeNames)}" else if (r.payeeNames.isNotEmpty()) list(r.payeeNames) else null,
            if (r.tagNames.isEmpty()) null
            else if (r.tagNames.map { it.lowercase() } == f.tags.map { it.lowercase() }) "tag ${list(r.tagNames)}"
            else "tag ${f.tags.joinToString(" or ")} → ${list(r.tagNames)}",
            r.routineName?.let { "routine $it → ${r.routineIds?.size ?: 0} payments it filed" },
            titled,
        ).joinToString("; ").ifEmpty { null }
    }

    /** How many of an answer's rows a statement holds, or null when it has no rows to check. */
    fun check(a: Answer?): String? {
        val rows = a?.rows?.filter { it.amountMinor != 0L } ?: return null
        if (rows.isEmpty()) return null
        val held = rows.count { it.inStatement }
        return "$held of ${rows.size} in a bank or card statement"
    }
}

/**
 * The only pause the page adds: when stages arrive faster than the eye can follow, each is held back at most [GAP_MS] after the one
 * before, never more than [CAP_MS] over a whole question, and not at all with animations off. A stage that took longer than the gap
 * on its own (a model reading) is shown the moment it arrives.
 */
class Pace(private val reduced: Boolean) {
    companion object { const val GAP_MS = 70L; const val CAP_MS = 350L }
    private var last: Long? = null
    private var added = 0L

    /** How long to wait before showing an event that arrived at [now] (milliseconds, any clock). */
    fun wait(now: Long): Long {
        val prev = last
        val w = if (reduced || prev == null) 0L else (GAP_MS - (now - prev)).coerceIn(0L, CAP_MS - added)
        added += w
        last = now + w
        return w
    }
}

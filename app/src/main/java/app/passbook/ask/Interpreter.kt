package app.passbook.ask

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * How a question was read, said quietly under its answer: [footer] in full where there is room, [short] at the end of an answer's
 * row of buttons, where only the start of it fits.
 */
enum class Source(val short: String, val footer: String = short) {
    Rules("Understood on this phone"),
    Nano("Understood by on-device Gemini"),
    Cloud("Understood by Gemini cloud", "Understood by Gemini cloud: only your question was sent"),
    /** Full context: Gemini answered with the parts of the records it asked for; every figure was worked out and checked on this phone. */
    Agent("Answered by Gemini with full context", "Answered by Gemini with full context: figures worked out on this phone"),
}

/**
 * A language model that can turn a question into query JSON. Only [Prompt] text is ever given to one; tests use a fake.
 * [unavailable] is null when it can be asked now, otherwise why not, in plain words.
 */
interface QueryModel {
    val source: Source
    val timeoutMs: Long
    suspend fun unavailable(): String?
    /** The model's raw answer to [prompt]. Throws [ModelFailed] with a plain reason when it gives none. */
    suspend fun complete(prompt: String): String
}

class ModelFailed(message: String) : Exception(message)

/**
 * The one prompt both models get. It holds the question, today's date, the fixed schema with the category names and account kinds,
 * invented examples, and for a follow-up the previous query with every payee, tag, account and search word replaced by a
 * placeholder. Nothing from the ledger is ever put in it: it is built without access to the ledger at all.
 */
object Prompt {
    data class Built(val text: String, val placeholders: Map<String, String>, val question: String)

    private fun schema(today: LocalDate): String {
        val march = monthBefore(today, 3)
        return """
You turn one question about the user's own money records into one JSON query. You never answer the question, never calculate anything and never give advice. Reply with JSON only.
Today is $today (${today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}), in India. A financial year runs 1 April to 31 March; a week starts on Monday.

Query fields (version 1):
"v": 1 (always)
"intent": total | list | count | top | compare | average | largest | smallest | trend | balance | bills | holdings | review | coverage | when | recurring
"measure": spending | income | money_out | invested | refunds | net | exchange (only for total, list, count, top, compare, average, largest, smallest, trend, when; money_out only when the question says "money out" or "outflow": it is cash flow's figure, not spending; exchange is money both ways with one payee, for total or list, and needs filters.payee)
"period": {"named": "today|yesterday|this_week|last_week|this_month|last_month|this_year|last_year|this_fy|last_fy|all"} or {"last_days": N} or {"last_months": N} or {"month": "YYYY-MM"} or {"fy": "2025-26"} or {"year": YYYY} or {"from": "YYYY-MM-DD", "to": "YYYY-MM-DD"}
"compare_to": a second period, only for compare
"filters": {"category": [names], "payee": "as the user wrote it", "tag": "as written", "account": "bank" or "card" or words naming one, "mode": ["UPI"], "direction": "in|out", "min": rupees, "max": rupees, "text": "words", "statement": "in|not_in", "time": ["HH:MM-HH:MM"], "weekdays": ["mon".."sun"], "routine": "ROUTINE_1"}
A routine is one of the user's own named rules; the question names one only as a placeholder such as ROUTINE_1, which goes in "routine" exactly as written.
A tag is the user's own label for payments; the question names one only as a placeholder such as TAG_1, which goes in "tag" exactly as written.
A title is the user's own words for what a payment was for; the question names one only as a placeholder such as TITLE_1, which goes in "text" exactly as written.
"exclude": {"payee": "as written", "amount": rupees, "category": [names], "tag": "as written", "title": "TITLE_1"} — what the question leaves out ("except", "excluding", "without", "apart from", "chhod ke", "ke alawa"); "amount" (or "min" and "max") only with "payee", for just that payee's payments of that size. Never put what is left out in "filters".
top: "by": payees|categories|subcategories|tags, "rank": total|count, "n": 1-50. list: "sort": newest|oldest|largest|smallest, "limit": 1-500. average: "per": day|week|month. largest, smallest: "n".
when: "which": first|last, and needs a payee, tag, category or text. balance: "balance": all|net_worth|card_owed|account (account needs filters.account). bills: "bills": next|paid|overdue (filters.payee may name a bill). holdings: "holdings": value|by_fund|gain. recurring: "flow": out|in.
Categories: ${Vocab.categories.joinToString(", ")}.
Account kinds: ${Vocab.accountKinds.joinToString(", ")}. Modes: ${Vocab.modes.joinToString(", ")}.
Copy names of shops, people, payees and tags exactly as the user wrote them; never invent one. Leave out anything the user did not say. "Around 11 am" is 10:30-11:30. Amounts are rupees: "2k" is 2000, "1 lakh" is 100000.
If these fields cannot express the question, reply {"v":1,"unsupported":"short reason"}.

Examples:
Q: How much did I spend at Northstar Bakery in March?
A: {"v":1,"intent":"total","measure":"spending","period":{"month":"$march"},"filters":{"payee":"Northstar Bakery"}}
Q: auto fares paid around 9 am on weekdays this month, 80 to 250 rupees
A: {"v":1,"intent":"total","measure":"spending","period":{"named":"this_month"},"filters":{"time":["08:30-09:30"],"weekdays":["mon","tue","wed","thu","fri"],"min":80,"max":250}}
Q: which 3 shops did I pay most often last quarter
A: {"v":1,"intent":"top","measure":"spending","period":{"last_months":3},"by":"payees","rank":"count","n":3}
Q: kitna kharcha hua groceries pe pichle mahine
A: {"v":1,"intent":"total","measure":"spending","period":{"named":"last_month"},"filters":{"category":["Groceries"]}}
Q: did my money in go up compared with the year before
A: {"v":1,"intent":"compare","measure":"income","period":{"named":"this_year"},"compare_to":{"named":"last_year"}}
Q: how much money went between me and Ravi Kumar last month
A: {"v":1,"intent":"total","measure":"exchange","period":{"named":"last_month"},"filters":{"payee":"Ravi Kumar"}}
Q: except 3500 sent to Ravi how much did I spend this month, without rent
A: {"v":1,"intent":"total","measure":"spending","period":{"named":"this_month"},"exclude":{"payee":"Ravi","amount":3500,"category":["Rent"]}}
Q: what is the price of gold tomorrow
A: {"v":1,"unsupported":"a prediction about prices, not the user's records"}
""".trim()
    }

    /** The March (or other month) most recently begun before [today], so the example matches the date it is given with. */
    private fun monthBefore(today: LocalDate, month: Int): String {
        val ym = java.time.YearMonth.of(today.year, month)
        return (if (ym.isAfter(java.time.YearMonth.from(today))) ym.minusYears(1) else ym).toString()
    }

    /** The previous query with the owner's own names swapped for placeholders, and the map that puts them back. */
    fun scrub(q: AskQuery): Pair<AskQuery, Map<String, String>> {
        val map = LinkedHashMap<String, String>()
        fun hold(prefix: String, v: String): String = map.entries.firstOrNull { it.value == v && it.key.startsWith(prefix) }?.key ?: "${prefix}_${map.keys.count { it.startsWith(prefix) } + 1}".also { map[it] = v }
        val f = q.filters
        val scrubbed = q.copy(filters = f.copy(
            payees = f.payees.map { hold("PAYEE", it) }, tags = f.tags.map { hold("TAG", it) },
            account = f.account?.let { if (it == "bank" || it == "card") it else hold("ACCOUNT", it) }, text = f.text?.let { hold("TEXT", it) },
            routine = f.routine?.let { hold("ROUTINE", it) },
            // The owner's own category names; the built-in ones are the schema's own words and stay as they are.
            categories = f.categories.map { if (Vocab.category(it) != null) it else hold("CATEGORY", it) },
        ), exclude = q.exclude.let { x -> x.copy(payees = x.payees.map { hold("PAYEE", it) }, tags = x.tags.map { hold("TAG", it) }, titles = x.titles.map { hold("TEXT", it) },
            categories = x.categories.map { if (Vocab.category(it) != null) it else hold("CATEGORY", it) }) })
        return scrubbed to map
    }

    /**
     * [routines] and [tags]: the names of the owner's routines and tags, each replaced by a placeholder wherever the question says it,
     * so neither ever reaches a model. A routine wins over a tag of the same name, as the resolver has it.
     */
    fun build(question: String, today: LocalDate, previous: AskQuery?, routines: List<String> = emptyList(), tags: List<String> = emptyList(), titles: List<String> = emptyList(),
        /** The owner's own category and subcategory names: each becomes CATEGORY_n, after routines and before tags, as the rules parser reads them. */
        categories: List<String> = emptyList(),
        /** The shape of the records, with no name or amount ([Rules.Hints]), so a model maps more questions right. Only for the on-device model. */
        hints: Rules.Hints = Rules.Hints()): Built {
        var q = question.trim().take(300)
        val (prev, scrubbed) = previous?.let { scrub(it) } ?: (null to emptyMap())
        val map = LinkedHashMap(scrubbed)
        val names = routines.map { "ROUTINE" to it.trim() } +
            categories.map { "CATEGORY" to it.trim() }.filter { (_, t) -> routines.none { it.trim().equals(t, ignoreCase = true) } } + tags.map { "TAG" to it.trim() }.filter { (_, t) -> routines.none { it.trim().equals(t, ignoreCase = true) } } +
            titles.map { "TITLE" to it.trim() }.filter { (_, t) -> (routines + tags).none { it.trim().equals(t, ignoreCase = true) } }
        for ((kind, name) in names.filter { it.second.isNotEmpty() }.sortedByDescending { it.second.length }) {
            val re = Regex("(?i)(?<![\\p{L}\\p{N}_])" + Regex.escape(name) + "(?![\\p{L}\\p{N}_])")
            if (!re.containsMatchIn(q)) continue
            val ph = map.entries.firstOrNull { it.key.startsWith("${kind}_") && it.value.equals(name, ignoreCase = true) }?.key
                ?: "${kind}_${map.keys.count { it.startsWith("${kind}_") } + 1}".also { map[it] = name }
            q = re.replace(q, ph)
        }
        val text = buildString {
            append(schema(today)).append("\n\n")
            about(hints, map)?.let { append(it).append("\n") }
            if (prev != null) append("The question may follow on from this earlier query; keep what it does not change (placeholders stand for names, keep them as they are):\n").append(QueryJson.encode(prev)).append("\n")
            append("Q: ").append(q).append("\nA:")
        }
        return Built(text, map, q)
    }

    /**
     * A few lines on the shape of the records, none naming or adding up anything: the days they cover, the kinds of account, and for
     * each placeholder in the question what it stands for and how many payments carry it. Null when nothing is known.
     */
    fun about(h: Rules.Hints, placeholders: Map<String, String>): String? {
        if (h.empty && placeholders.isEmpty()) return null
        val lines = mutableListOf<String>()
        if (h.firstDay != null && h.lastDay != null) lines += "The user's records run from ${h.firstDay} to ${h.lastDay}; a question about another time has nothing to count."
        if (h.accountKinds.isNotEmpty()) lines += "Their accounts: " + h.accountKinds.entries.sortedBy { it.key }.joinToString(", ") { (k, n) -> "$n $k" } + "."
        val kinds = mapOf("TAG" to "one of their tags", "TITLE" to "one of their titles for a payment (search it as text)", "ROUTINE" to "one of their routines", "CATEGORY" to "one of their own categories")
        for ((ph, name) in placeholders) {
            val kind = kinds[ph.substringBefore('_')] ?: continue
            val n = h.counts[name.lowercase()]
            lines += "$ph is $kind" + (n?.let { ", on $it payment${if (it == 1) "" else "s"}" } ?: "") + "."
        }
        return if (lines.isEmpty()) null else "About the user's records (no names or amounts):\n" + lines.joinToString("\n")
    }

    fun repair(b: Built, answer: String, errors: List<String>): String =
        b.text + " " + answer.take(600) + "\nThat JSON does not fit the query fields: " + errors.take(6).joinToString("; ") + ".\nReply with the corrected JSON only.\nA:"
}

/** Finds the JSON object in what a model said: inside a code fence, after some words, or alone. */
object JsonText {
    fun extract(text: String): String? {
        val t = text.replace("```json", "```").let { s -> if ("```" in s) s.substringAfter("```").substringBefore("```") else s }
        val start = t.indexOf('{'); if (start < 0) return null
        var depth = 0; var inString = false; var escaped = false
        for (i in start until t.length) {
            val c = t[i]
            if (inString) { if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false; continue }
            when (c) { '"' -> inString = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return t.substring(start, i + 1) } }
        }
        return null
    }
}

/**
 * Reads a question: advice first, then a follow-up of the last question, then the rules parser, then each model in turn (on-device
 * Gemini before the cloud). A model's JSON is checked strictly; an invalid answer gets one repair try, then the question is given up
 * honestly. Names a model returns must be words of the question itself.
 */
class Interpreter(private val models: List<QueryModel>) {
    sealed interface Result
    data class Read(val query: AskQuery, val source: Source) : Result
    data class AdviceAsked(val topic: Rules.AdviceTopic) : Result
    /** A question about Ask itself, answered by fixed rules ([Help]). */
    data class Talk(val kind: Help.Kind) : Result
    data class Unsupported(val reason: String, val source: Source) : Result
    /** The question leaves something out but names nothing to leave out: asked back on the phone ([Rules.AskBack]). [plain] asks the rest of it. */
    data class AskedBack(val message: String, val plain: String?) : Result
    /** Nothing could read it. [notes] says plainly why the models were not used or failed. */
    data class NotRead(val notes: List<String>) : Result

    /** [onModel] is told, just before, each time a model is asked: the rules could not read the question and [Source] is reading it now. */
    suspend fun interpret(text: String, previous: AskQuery?, today: LocalDate, known: Rules.Known = Rules.Known(), onModel: suspend (Source) -> Unit = {}): Result {
        val routines = known.routines
        // About Ask itself: answered here, before anything else, and never by a model.
        Help.kind(text)?.let { return Talk(it) }
        val norm = Rules.normalise(text)
        Rules.adviceTopic(norm)?.let { return AdviceAsked(it) }
        if (previous != null) Rules.followUp(text, previous, today, known)?.let { return Read(it, Source.Rules) }
        when (val p = Rules.parse(text, today, known)) {
            is Rules.Understood -> return Read(p.query, Source.Rules)
            is Rules.Advice -> return AdviceAsked(p.topic)
            is Rules.AskBack -> return AskedBack(p.message, p.plain)
            Rules.NotUnderstood -> {}
        }
        if (text.isBlank()) return NotRead(emptyList())
        // "All are same", "ok", "that one" with no question open: nothing to count, and nothing for a model to guess at.
        if (Guard.contentless(text)) return NotRead(listOf(Guard.NOTHING_ASKED))
        val notes = mutableListOf<String>()
        for (m in models) {
            val why = m.unavailable()
            if (why != null) { notes += why; continue }
            onModel(m.source)
            when (val r = ask(m, text, previous, today, routines, known.tags, known.titles, known.categories, known)) {
                is Read, is Unsupported -> return r
                is NotRead -> notes += r.notes
                is AdviceAsked, is Talk, is AskedBack -> return r
            }
        }
        return NotRead(notes)
    }

    private fun name(s: Source) = if (s == Source.Nano) "On-device Gemini" else "Gemini cloud"

    private suspend fun call(m: QueryModel, prompt: String): Pair<String?, String?> = try {
        val out = withTimeoutOrNull(m.timeoutMs) { m.complete(prompt) }
        if (out == null) null to "${name(m.source)} took too long to answer." else out to null
    } catch (e: CancellationException) { throw e } catch (e: ModelFailed) { null to e.message } catch (e: Exception) { null to "${name(m.source)} could not be reached." }

    private suspend fun ask(m: QueryModel, text: String, previous: AskQuery?, today: LocalDate, routines: List<String>, tags: List<String> = emptyList(), titles: List<String> = emptyList(), categories: List<String> = emptyList(), known: Rules.Known = Rules.Known()): Result {
        // The shape of the records goes only to the model on this phone. Gemini cloud's consent says the words of the question and today's
        // date are all it is sent, so it gets neither the days the records cover, nor the kinds of account, nor how many payments carry a name.
        val built = Prompt.build(text, today, previous, routines, tags, titles, categories, if (m.source == Source.Nano) known.hints else Rules.Hints())
        val (first, fail) = call(m, built.text)
        if (first == null) return NotRead(listOfNotNull(fail))
        when (val d = guarded(check(first, built), text, previous, known)) {
            is QueryJson.Ok -> return Read(d.query, m.source)
            is QueryJson.Unsupported -> return Unsupported(d.reason, m.source)
            is QueryJson.Invalid -> {
                val (second, fail2) = call(m, Prompt.repair(built, first, d.errors))
                if (second == null) return NotRead(listOfNotNull(fail2))
                return when (val d2 = guarded(check(second, built), text, previous, known)) {
                    is QueryJson.Ok -> Read(d2.query, m.source)
                    is QueryJson.Unsupported -> Unsupported(d2.reason, m.source)
                    is QueryJson.Invalid -> NotRead(listOf(if (d2.errors.any { it.startsWith(Guard.NAMES) }) COULD_NOT else "${name(m.source)} could not turn it into a question Passbook can run."))
                }
            }
        }
    }

    /**
     * A model's reading made safe to run: on a follow-up, applied as a change to the previous query so nothing the owner asked about
     * is silently dropped ([Guard.amend]); then refused if it leaves out a name the question says ([Guard.uncovered]).
     */
    private fun guarded(d: QueryJson.Decoded, text: String, previous: AskQuery?, known: Rules.Known): QueryJson.Decoded {
        if (d !is QueryJson.Ok) return d
        val q = previous?.let { Guard.amend(it, d.query, text, known.categories) } ?: d.query
        val missing = Guard.uncovered(text, q, known)
        return if (missing.isEmpty()) QueryJson.Ok(q) else QueryJson.Invalid(missing)
    }

    companion object { const val COULD_NOT = "I couldn't work that out without leaving out something you asked about." }

    /** Decodes, puts the owner's names back for placeholders, and refuses any name that is not in the question or the earlier query. */
    fun check(answer: String, b: Prompt.Built): QueryJson.Decoded {
        val json = JsonText.extract(answer) ?: return QueryJson.Invalid(listOf("no JSON object found"))
        // The owner's own categories reach a model only as CATEGORY_n; only those it was given are accepted back.
        val d = QueryJson.decode(json, b.placeholders.keys.filter { it.startsWith("CATEGORY_") })
        if (d !is QueryJson.Ok) return d
        val f0 = d.query.filters
        fun back(v: String) = b.placeholders[v] ?: v
        fun routineHolder(v: String) = v.startsWith("ROUTINE_") && v in b.placeholders
        fun tagHolder(v: String) = v.startsWith("TAG_") && v in b.placeholders
        // A routine's placeholder put under payee or tag is still the routine; a tag's put under payee is still the tag.
        val misplaced = (f0.payees + f0.tags).firstOrNull(::routineHolder)
        fun titleHolder(v: String) = v.startsWith("TITLE_") && v in b.placeholders
        // A title's placeholder put under payee or tag is still the title, and is searched for as words.
        val titleAt = f0.text ?: (f0.payees + f0.tags).firstOrNull(::titleHolder)
        val f = f0.copy(payees = f0.payees.filterNot { routineHolder(it) || tagHolder(it) || titleHolder(it) }, tags = (f0.tags + f0.payees.filter(::tagHolder)).filterNot { routineHolder(it) || titleHolder(it) }.distinct(),
            routine = f0.routine ?: misplaced, text = titleAt)
        val payees = f.payees.map(::back); val tags = f.tags.map(::back)
        val restored = f.copy(categories = f.categories.map(::back), payees = payees, payeeExact = f.payeeExact && f.payees.all { it in b.placeholders }, tags = tags,
            tagExact = f.tagExact && f.tags.all { it in b.placeholders }, account = f.account?.let(::back), text = f.text?.let(::back),
            routine = f.routine?.let(::back), routineExact = f.routineExact && f.routine?.let(::routineHolder) == true)
        val question = Rules.normalise(b.question)
        val errors = mutableListOf<String>()
        // A routine is known to a model only by its placeholder; a name it wrote itself is not believed.
        f.routine?.let { if (!routineHolder(it)) errors += "routine \"$it\" must be a ROUTINE_n placeholder from the question" }
        fun said(v: String) = v in b.placeholders.values || Rules.normalise(v).trim().split(' ').filter { it.isNotEmpty() }.all { w -> question.contains(w) }
        (f.payees.zip(payees) + f.tags.zip(tags)).forEach { (raw, v) -> if (raw !in b.placeholders && !said(v)) errors += "\"$v\" is not a name in the question" }
        restored.account?.let { if (it != "bank" && it != "card" && !said(it)) errors += "account \"$it\" is not in the question" }
        restored.text?.let { if (!said(it)) errors += "text \"$it\" is not in the question" }
        // What is left out: placeholders put back, and every name must be the question's own, as for the filters.
        val x0 = d.query.exclude
        val xTitles = (x0.titles + x0.payees.filter(::titleHolder) + x0.tags.filter(::titleHolder)).map(::back)
        val xPayees = x0.payees.filterNot { tagHolder(it) || titleHolder(it) }
        val xTags = (x0.tags + x0.payees.filter(::tagHolder)).filterNot(::titleHolder)
        (xPayees + xTags).forEach { raw -> if (raw !in b.placeholders && !said(back(raw))) errors += "\"${back(raw)}\" is not a name in the question" }
        xTitles.forEach { if (it !in b.placeholders.values && !said(it)) errors += "title \"$it\" is not in the question" }
        val exclude = x0.copy(payees = xPayees.map(::back), payeeExact = x0.payeeExact && xPayees.all { it in b.placeholders }, tags = xTags.map(::back).distinct(),
            tagExact = x0.tagExact && xTags.all { it in b.placeholders }, titles = xTitles.distinct(), categories = x0.categories.map(::back))
        if (errors.isNotEmpty()) return QueryJson.Invalid(errors)
        return QueryJson.Ok(d.query.copy(filters = restored, exclude = exclude))
    }
}

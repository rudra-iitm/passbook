package app.passbook.ask

import app.passbook.data.TxnRow
import app.passbook.ui.Masked
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * The tools Gemini may call in full-context mode. Each is a thin wrapper over the app's own query engine ([Executor], which shares its
 * definitions with the screens), so every figure the model is given was worked out on the phone. Arguments are checked strictly: a
 * tool's own fields first, then the query they make through [QueryJson.decode], so a dropped or misspelt filter is an error the model is
 * told about, never a silently different question. Results are compact JSON with ids, in rupees.
 */
object AgentTools {
    /** The most rows any one result carries. */
    const val MAX_ROWS = 25
    const val MAX_ITEMS = 20

    /**
     * One call as the model made it and what came of it. [words] says it in plain words for "How I got this". [offer]: what only the owner
     * may decide, put in front of them to tap (that several spellings are one person, when the model picked an option that says so).
     */
    data class Result(val name: String, val args: JSONObject, val json: JSONObject, val words: String, val answer: Answer? = null, val clarify: Outcome.Clarify? = null,
        val offer: Outcome.Clarify? = null) {
        val ok: Boolean get() = json.optBoolean("ok", false)
    }

    /**
     * What lasts between calls in one conversation: the options of a question back ("which Sushant?"), by id, so the model can pick one.
     * Nothing a model picks is remembered: that several spellings are one person ([PayeeAliases]) is kept only when the owner taps it.
     */
    class State {
        internal val options = LinkedHashMap<String, Choice>()
        private var next = 1
        internal fun hold(c: Choice): String = "o${next++}".also { options[it] = c }
        private var results = 0
        internal fun resultId(): String = "r${++results}"
    }

    // ---- declarations ----

    // Kept terse: the period and filter schemas are repeated in every tool and sent with every request; what they mean is said once,
    // in the instructions ([GUIDE]).
    private fun JSONObject.described(desc: String) = also { if (desc.isNotEmpty()) it.put("description", desc) }
    private fun str(desc: String = "", enum: List<String>? = null) = JSONObject().put("type", "STRING").described(desc).also { if (enum != null) it.put("enum", JSONArray(enum)) }
    private fun int(desc: String = "") = JSONObject().put("type", "INTEGER").described(desc)
    private fun num(desc: String = "") = JSONObject().put("type", "NUMBER").described(desc)
    private fun arr(items: JSONObject, desc: String = "") = JSONObject().put("type", "ARRAY").described(desc).put("items", items)
    private fun obj(desc: String, props: Map<String, JSONObject>, required: List<String> = emptyList()) = JSONObject().put("type", "OBJECT").described(desc)
        .put("properties", JSONObject().also { p -> props.forEach { (k, v) -> p.put(k, v) } }).also { if (required.isNotEmpty()) it.put("required", JSONArray(required)) }

    private val measures = listOf("spending", "income", "money_out", "invested", "refunds", "net")
    private fun measure() = str("", measures)
    private fun period(desc: String = "") = obj(desc, linkedMapOf(
        "named" to str("", NamedPeriod.entries.map { it.key }), "last_days" to int(), "last_months" to int(), "month" to str("YYYY-MM"),
        "fy" to str("2025-26"), "year" to int(), "from" to str("YYYY-MM-DD"), "to" to str("YYYY-MM-DD"),
    ))
    private fun filters() = obj("", linkedMapOf(
        "category" to arr(str()), "payee" to arr(str()), "tag" to arr(str()), "account" to str(), "mode" to arr(str("", Vocab.modes)),
        "direction" to str("", listOf("in", "out")), "min" to num(), "max" to num(), "text" to str(), "statement" to str("", listOf("in", "not_in")),
        "routine" to str(), "weekdays" to arr(str("", listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"))), "time" to arr(str("HH:MM-HH:MM")),
    ))

    private fun exclude() = obj("", linkedMapOf(
        "payee" to arr(str()), "amount" to num(), "id" to arr(int()), "category" to arr(str()), "tag" to arr(str()), "title" to arr(str()),
    ))

    /** The call that ends a turn: the answer's words, and which one result is the answer ([AskAgent]). Never run as a query. */
    const val FINAL = "final_answer"

    /** What the shared arguments mean, said once in the instructions rather than in every tool. */
    const val GUIDE = """Tool arguments:
- measure: spending (default; payments out with refunds netted, as Home counts it), income (money in), money_out (Home's "Money out", cash flow's figure: use it only when asked for money out or outflow by name), invested, refunds, net (in minus out).
- period: exactly one of named, last_days (today included), last_months (this month and the N-1 before), month, fy (Indian financial year), year, or from+to. Default: this month (query_trend: the last 6 months; query_exchange and search_transactions: all time).
- filters: category (built-in or the owner's own; a category includes its subcategories), payee (names or words of them; list every spelling of one person together), tag, account (bank, card, or an account's name or last 4 digits), mode, direction, min and max (rupees, either way), text (words in the payee, the owner's title or note), statement (in: rows a bank statement holds; not_in: not yet), routine (the owner's routine by name), weekdays, time (Indian time windows). Names are matched on the phone, so write them as the context has them.
- exclude: what to leave out of the figure, in the same call: payee (with amount, to leave out only that payee's payments of that amount: "except 30000 sent to Mammy" is {"payee":["Mammy"],"amount":30000}), id (transaction ids from a result), category, tag, title. To leave things out, pass them in exclude; never call twice and subtract numbers yourself.
- Results are in rupees, with ids (r1, r2, …); rows carry only the last 4 digits of accounts.
- Finish with final_answer: your words in text, and in result the id of the one result whose figure your words give as the answer. Leave result out when no single result is the answer."""

    /** The tools, as Gemini's functionDeclarations. */
    fun declarations(): JSONArray {
        fun fn(name: String, desc: String, params: JSONObject?) = JSONObject().put("name", name).put("description", desc).also { if (params != null) it.put("parameters", params) }
        val base = linkedMapOf("measure" to measure(), "period" to period(), "filters" to filters(), "exclude" to exclude())
        return JSONArray()
            .put(fn("query_total", "Adds up money over a period: the total and how many payments. Use for 'how much did I spend on X', 'how much came in', 'how much except X' (X in exclude).", obj("", base)))
            .put(fn("query_list", "Lists the transactions that match, with ids. Use to show or check individual payments.", obj("", base + linkedMapOf(
                "sort" to str("Order", Sort.entries.map { it.key }), "limit" to int("How many to return, 1-$MAX_ROWS")))))
            .put(fn("query_breakdown", "Ranks totals by payee, category, subcategory or tag: 'where did my money go', 'top shops'.", obj("", base + linkedMapOf(
                "by" to str("Group by", GroupBy.entries.map { it.key }), "rank" to str("Rank by total or count", Rank.entries.map { it.key }), "n" to int("How many, 1-50")), listOf("by"))))
            .put(fn("query_trend", "Month by month totals over a period (default the last 6 months).", obj("", base)))
            .put(fn("query_compare", "Compares two periods, with the categories that changed most. Use for 'why is this month higher', 'what changed'.", obj("", linkedMapOf(
                "measure" to measure(), "period" to period("The period asked about"), "compare_to" to period("The period to compare with"), "filters" to filters(), "exclude" to exclude()), listOf("period", "compare_to"))))
            .put(fn("query_average", "The average per day, week or month over a period.", obj("", base + linkedMapOf("per" to str("Per", Per.entries.map { it.key })))))
            .put(fn("query_exchange", "Money both ways with one person or shop: sent, received and the net.", obj("", linkedMapOf(
                "payee" to arr(str(), "The person's names or spellings"), "period" to period(), "exclude" to exclude()), listOf("payee"))))
            .put(fn("search_transactions", "Finds transactions by words, amount or dates, newest first.", obj("", linkedMapOf(
                "text" to str(), "payee" to arr(str()), "min" to num(), "max" to num(),
                "from" to str("YYYY-MM-DD"), "to" to str("YYYY-MM-DD"), "category" to arr(str()), "account" to str(),
                "limit" to int("1-$MAX_ROWS")))))
            .put(fn("get_transaction", "One transaction in full, by its id from another result.", obj("", linkedMapOf("id" to int("The transaction id")), listOf("id"))))
            .put(fn("get_balance", "Account balances as the app knows them: all accounts, one account, or what the cards owe.", obj("", linkedMapOf(
                "account" to str("An account's name or last 4 digits; leave out for all"), "cards_owed" to JSONObject().put("type", "BOOLEAN").put("description", "true for what credit cards owe")))))
            .put(fn("get_net_worth", "Net worth: bank balances plus investments minus card debt, as the Net worth page has it.", null))
            .put(fn("get_bills", "Bills the owner tracks: next due, paid this cycle, or overdue.", obj("", linkedMapOf("show" to str("Which", BillsShow.entries.map { it.key }), "payee" to str("One bill's name")))))
            .put(fn("get_holdings", "Investments: value, by fund, or gain.", obj("", linkedMapOf("show" to str("Which", HoldingsShow.entries.map { it.key })))))
            .put(fn("get_recurring", "Regular payments (subscriptions, rent, SIPs) or regular income, as the Regular money page finds them.", obj("", linkedMapOf("flow" to str("out or in", listOf("out", "in"))))))
            .put(fn("get_coverage", "Which days the bank statements vouch for, account by account, and any gaps.", null))
            .put(fn(FINAL, "Gives the owner your answer and ends the turn. Always finish with it.", obj("", linkedMapOf(
                "text" to str("Your answer, one to three short sentences"), "result" to str("The id of the one result (like r2) whose figure your text gives as the answer; leave out if none")), listOf("text"))))
            .put(fn("choose_option", "Picks one of the options a tool offered when a name fitted several things (ids like o1). Use once the owner has said which; 'all are same' means the option that takes them all.", obj("", linkedMapOf(
                "option" to str("The option id")), listOf("option"))))
    }

    val names: Set<String> by lazy { declarations().let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("name") }.toSet() } }

    // ---- running ----

    private val allowed = mapOf(
        "query_total" to setOf("measure", "period", "filters", "exclude"),
        "query_list" to setOf("measure", "period", "filters", "sort", "limit", "exclude"),
        "query_breakdown" to setOf("measure", "period", "filters", "by", "rank", "n", "exclude"),
        "query_trend" to setOf("measure", "period", "filters", "exclude"),
        "query_compare" to setOf("measure", "period", "compare_to", "filters", "exclude"),
        "query_average" to setOf("measure", "period", "filters", "per", "exclude"),
        "query_exchange" to setOf("payee", "period", "exclude"),
        "search_transactions" to setOf("text", "payee", "min", "max", "from", "to", "category", "account", "limit"),
        "get_transaction" to setOf("id"),
        "get_balance" to setOf("account", "cards_owed"),
        "get_net_worth" to emptySet(),
        "get_bills" to setOf("show", "payee"),
        "get_holdings" to setOf("show"),
        "get_recurring" to setOf("flow"),
        "get_coverage" to emptySet(),
        "choose_option" to setOf("option"),
        FINAL to setOf("text", "result"),
    )

    private fun error(name: String, args: JSONObject, why: List<String>, state: State) =
        Result(name, args, JSONObject().put("id", state.resultId()).put("ok", false).put("error", JSONArray(why.take(8))), "${verb(name)} · not run: ${why.first()}")

    /** Runs the call [name] with [args] on [ledger]. Never throws for anything the model sent: a bad call comes back as an error result. */
    fun run(name: String, args: JSONObject, ledger: Ledger, known: Rules.Known, state: State): Result {
        val keys = allowed[name] ?: return error(name, args, listOf("there is no tool called $name"), state)
        val unknown = args.keys().asSequence().filter { it !in keys }.toList()
        if (unknown.isNotEmpty()) return error(name, args, unknown.map { "unknown argument \"$it\"" }, state)
        return try {
            when (name) {
                "get_transaction" -> transaction(args, ledger, state)
                "choose_option" -> choose(args, ledger, state)
                FINAL -> error(name, args, listOf("final_answer ends a reply; it is not run as a query"), state)
                else -> {
                    val q = when (val d = query(name, args, ledger)) {
                        is QueryJson.Ok -> d.query
                        is QueryJson.Invalid -> return error(name, args, d.errors, state)
                        is QueryJson.Unsupported -> return error(name, args, listOf(d.reason), state)
                    }
                    result(name, args, q, Executor.ask(q, ledger), ledger, state, limitOf(name, args))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error(name, args, listOf("could not be run (${e.javaClass.simpleName})"), state) }
    }

    private fun limitOf(name: String, args: JSONObject): Int = when (name) {
        "query_list", "search_transactions" -> args.optInt("limit", 10).coerceIn(1, MAX_ROWS)
        else -> 5
    }

    /** The query a call makes, decoded strictly by the same code a model's query JSON goes through. */
    internal fun query(name: String, args: JSONObject, ledger: Ledger): QueryJson.Decoded {
        val o = JSONObject().put("v", QueryJson.VERSION)
        fun copy(vararg k: String) { for (x in k) if (args.has(x) && !args.isNull(x)) o.put(x, args.get(x)) }
        val errors = mutableListOf<String>()
        when (name) {
            "query_total" -> { o.put("intent", "total"); copy("measure", "period", "filters", "exclude") }
            "query_list" -> {
                o.put("intent", "list"); copy("measure", "period", "filters", "sort", "exclude")
                if (args.has("limit")) { val l = args.optInt("limit", -1); if (l !in 1..MAX_ROWS) errors += "limit: must be 1 to $MAX_ROWS" else o.put("limit", l) }
            }
            "query_breakdown" -> { o.put("intent", "top"); copy("measure", "period", "filters", "by", "rank", "n", "exclude"); if (!o.has("n")) o.put("n", 10) }
            "query_trend" -> { o.put("intent", "trend"); copy("measure", "period", "filters", "exclude"); if (!o.has("period")) o.put("period", JSONObject().put("last_months", 6)) }
            "query_compare" -> { o.put("intent", "compare"); copy("measure", "period", "compare_to", "filters", "exclude") }
            "query_average" -> { o.put("intent", "average"); copy("measure", "period", "filters", "per", "exclude") }
            "query_exchange" -> {
                o.put("intent", "total").put("measure", "exchange"); copy("period", "exclude")
                if (!o.has("period")) o.put("period", JSONObject().put("named", "all"))
                o.put("filters", JSONObject().put("payee", args.opt("payee") ?: JSONArray()))
            }
            "search_transactions" -> {
                o.put("intent", "list").put("sort", "newest")
                val f = JSONObject()
                for ((k, to) in listOf("text" to "text", "payee" to "payee", "min" to "min", "max" to "max", "category" to "category", "account" to "account")) if (args.has(k) && !args.isNull(k)) f.put(to, args.get(k))
                if (f.length() > 0) o.put("filters", f)
                val from = args.optString("from").takeIf { it.isNotEmpty() }; val to = args.optString("to").takeIf { it.isNotEmpty() }
                if (from != null || to != null) o.put("period", JSONObject().put("from", from ?: (ledger.firstDay ?: ledger.today).toString()).put("to", to ?: ledger.today.toString()))
                else o.put("period", JSONObject().put("named", "all"))
                if (f.length() == 0 && from == null && to == null) errors += "give at least one of text, payee, min, max, from, to, category or account"
                if (args.has("limit")) { val l = args.optInt("limit", -1); if (l !in 1..MAX_ROWS) errors += "limit: must be 1 to $MAX_ROWS" else o.put("limit", l) }
            }
            "get_balance" -> {
                val account = args.optString("account").trim()
                when {
                    // With a card named as well, it is that card's debt, not every card's.
                    args.optBoolean("cards_owed", false) -> o.put("intent", "balance").put("balance", "card_owed").also { if (account.isNotEmpty()) it.put("filters", JSONObject().put("account", account)) }
                    account.isNotEmpty() -> o.put("intent", "balance").put("balance", "account").put("filters", JSONObject().put("account", account))
                    else -> o.put("intent", "balance").put("balance", "all")
                }
            }
            "get_net_worth" -> o.put("intent", "balance").put("balance", "net_worth")
            "get_bills" -> { o.put("intent", "bills"); args.optString("show").takeIf { it.isNotEmpty() }?.let { o.put("bills", it) }; args.optString("payee").takeIf { it.isNotEmpty() }?.let { o.put("filters", JSONObject().put("payee", it)) } }
            "get_holdings" -> { o.put("intent", "holdings"); args.optString("show").takeIf { it.isNotEmpty() }?.let { o.put("holdings", it) } }
            "get_recurring" -> { o.put("intent", "recurring"); args.optString("flow").takeIf { it.isNotEmpty() }?.let { o.put("flow", it) } }
            "get_coverage" -> o.put("intent", "coverage")
            else -> errors += "there is no tool called $name"
        }
        // A list in the model's arguments where the schema takes one word ("payee": ["Asha"]), or one word where it takes a list, both mean the same.
        if (errors.isNotEmpty()) return QueryJson.Invalid(errors)
        return QueryJson.decode(o, ledger.categories.own.map { it.name })
    }

    private val dayTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    /** One row as a result carries it: id, Indian date and time, payee, signed rupees, category, account (last 4 only), tags and title. */
    fun row(r: TxnRow, ledger: Ledger): JSONObject = JSONObject().put("id", r.id)
        .put("when", Instant.ofEpochMilli(r.postedAt).atZone(ledger.zone).toLocalDateTime().format(dayTime))
        .put("payee", r.payee ?: JSONObject.NULL).put("rupees", ContextPack.rupees(r.amountMinor))
        .put("category", r.categoryName ?: "Uncategorised")
        .put("account", r.accountName + Masked.digits(r.masked).takeLast(4).let { if (it.isEmpty()) "" else " ••$it" })
        .also { j ->
            ledger.tags[r.id]?.takeIf { it.isNotEmpty() }?.let { j.put("tags", JSONArray(it)) }
            ledger.titles[r.id]?.takeIf { it.isNotEmpty() }?.let { j.put("title", it) }
            if (!r.inStatement) j.put("in_statement", false)
        }

    private fun figure(f: Figure): JSONObject = when (f) {
        is Figure.Money -> JSONObject().put("rupees", ContextPack.rupees(f.minor))
        is Figure.Count -> JSONObject().put("count", f.n).put("of", f.noun)
        is Figure.Words -> JSONObject().put("words", f.text)
    }

    private fun result(name: String, args: JSONObject, q: AskQuery, o: Outcome, ledger: Ledger, state: State, limit: Int): Result {
        val id = state.resultId()
        val words = verb(name) + " · " + plain(q, ledger)
        return when (o) {
            is Outcome.Answered -> {
                val a = o.answer
                val j = JSONObject().put("id", id).put("ok", true).put("said", a.sentence).put("figure", figure(a.figure)).put("counted", a.restatement)
                val span = (a.query.period ?: Periods.default(a.query))?.let { Periods.resolve(it, ledger.today) }
                span?.let { s -> j.put("period", JSONObject().put("label", s.label).also { p -> s.from?.let { p.put("from", it.toString()) }; s.to?.let { p.put("to", it.toString()) } }) }
                if (q.intent in QueryJson.rowIntents) j.put("count", Measures.counted(a.query.measure, a.rows).size)
                if (a.items.isNotEmpty()) j.put("items", JSONArray().also { arr -> a.items.take(MAX_ITEMS).forEach { arr.put(JSONObject().put("label", it.label).put("rupees", it.minor?.let(ContextPack::rupees) ?: JSONObject.NULL).also { x -> it.detail?.let { d -> x.put("detail", d) } }) } })
                if (a.rows.isNotEmpty()) {
                    j.put("rows", JSONArray().also { arr -> a.rows.take(limit).forEach { arr.put(row(it, ledger)) } })
                    if (a.rows.size > limit) j.put("rows_left_out", a.rows.size - limit)
                }
                a.note?.let { j.put("note", it) }
                // The other sums its words state (a difference, a sum, what was left out), as figures: the check reads no figure out of words.
                if (a.stated.isNotEmpty()) j.put("also_stated", JSONArray().also { arr -> a.stated.forEach { s -> arr.put(JSONObject().put("rupees", ContextPack.rupees(kotlin.math.abs(s.minor))).also { o -> s.count?.let { o.put("count", it) } }) } })
                if (q.intent == Intent.Compare && (q.measure ?: Measure.Spending) == Measure.Spending) changes(q, ledger)?.let { j.put("changes_by_category", it) }
                Result(name, args, j, "$words → ${shortFigure(a.figure)}", answer = a)
            }
            is Outcome.Clarify -> {
                val opts = JSONArray().also { arr -> o.choices.forEach { c -> arr.put(JSONObject().put("id", state.hold(c)).put("label", c.label)) } }
                Result(name, args, JSONObject().put("id", id).put("ok", false).put("needs_choice", o.question).put("options", opts)
                    .put("how", "Ask the owner which they meant, listing the options in words; once they say, call choose_option. If they already said (e.g. 'all are same'), call choose_option now."),
                    "$words → asked which one", clarify = o)
            }
            is Outcome.CantAnswer -> Result(name, args, JSONObject().put("id", id).put("ok", false).put("not_found", o.message), "$words → ${o.message}")
            else -> Result(name, args, JSONObject().put("id", id).put("ok", false).put("not_found", "Nothing to show."), "$words → nothing")
        }
    }

    /**
     * For a comparison of spending: each category's total in both periods and the change, biggest change first. Worked out by the executor
     * on the same question, what it leaves out included, so a category left out of the comparison is never among its changes.
     */
    private fun changes(q: AskQuery, ledger: Ledger): JSONArray? {
        fun by(p: Period?) = (Executor.run(AskQuery(Intent.Top, Measure.Spending, p, filters = q.filters, by = GroupBy.Category, n = 50, exclude = q.exclude), ledger) as? Outcome.Answered)?.answer?.items.orEmpty().associate { it.label to (it.minor ?: 0L) }
        val now = by(q.period); val before = by(q.compareTo)
        val lines = (now.keys + before.keys).map { k -> Triple(k, now[k] ?: 0L, before[k] ?: 0L) }.filter { it.second != it.third }.sortedByDescending { kotlin.math.abs(it.second - it.third) }.take(8)
        if (lines.isEmpty()) return null
        return JSONArray().also { a -> lines.forEach { (k, x, y) -> a.put(JSONObject().put("category", k).put("now", ContextPack.rupees(x)).put("before", ContextPack.rupees(y)).put("change", ContextPack.rupees(x - y))) } }
    }

    private fun transaction(args: JSONObject, ledger: Ledger, state: State): Result {
        val id = args.opt("id").let { (it as? Number)?.toLong() ?: (it as? String)?.toLongOrNull() }
            ?: return error("get_transaction", args, listOf("id: must be a transaction id from a result"), state)
        val r = ledger.rows.firstOrNull { it.id == id } ?: ledger.notCounted.firstOrNull { it.id == id }
            ?: return error("get_transaction", args, listOf("no transaction has id $id"), state)
        val j = row(r, ledger).put("mode", r.mode).put("in_statement", r.inStatement).put("counted", !r.excluded).put("cash_flow_month", r.cashflowMonth)
        r.payeeRaw?.takeIf { it != r.payee }?.let { j.put("bank_wrote", it) }
        val sentence = "${Executor.rs(kotlin.math.abs(r.amountMinor))} ${if (r.amountMinor < 0) "to" else "from"} ${r.payee ?: "an unknown payee"} on ${app.passbook.ui.Dates.longDate(r.postedAt)}."
        val answer = Answer(AskQuery(Intent.List, filters = Filters()), Figure.Money(kotlin.math.abs(r.amountMinor)), sentence, "One transaction", heroLabel = r.payee, rows = listOf(r))
        return Result("get_transaction", args, JSONObject().put("id", state.resultId()).put("ok", true).put("transaction", j), "Opened one transaction · ${r.payee ?: "unknown payee"}", answer = answer)
    }

    private fun choose(args: JSONObject, ledger: Ledger, state: State): Result {
        val key = args.optString("option").trim()
        val c = state.options[key] ?: return error("choose_option", args, listOf("no option $key is open; options are ${state.options.keys.joinToString().ifEmpty { "none" }}"), state)
        val r = result("choose_option", args, c.query, Executor.ask(c.query, ledger), ledger, state, 5)
        // An option that says several spellings are one person answers this question with them together, and nothing more: words the
        // model read (or were slipped into what it read) never merge someone's payments into a payee for good. The owner is offered it.
        val offer = c.samePerson?.let { Outcome.Clarify("Remember these as one person?", listOf(Choice("Remember as one person · ${c.label}", c.query, samePerson = it))) }
        return r.copy(words = "Picked “${c.label}” · " + r.words.substringAfter(" · "), offer = offer)
    }

    private fun shortFigure(f: Figure): String = when (f) {
        is Figure.Money -> Executor.rs(f.minor)
        is Figure.Count -> "${f.n} ${f.noun}"
        is Figure.Words -> f.text
    }

    fun verb(name: String): String = when (name) {
        "query_total" -> "Added up"; "query_list" -> "Listed"; "query_breakdown" -> "Ranked"; "query_trend" -> "Month by month"
        "query_compare" -> "Compared"; "query_average" -> "Averaged"; "query_exchange" -> "Both ways"; "search_transactions" -> "Searched"
        "get_transaction" -> "Opened"; "get_balance" -> "Balances"; "get_net_worth" -> "Net worth"; "get_bills" -> "Bills"; "get_holdings" -> "Investments"
        "get_recurring" -> "Regular payments"; "get_coverage" -> "Statements"; "choose_option" -> "Picked"; FINAL -> "Answered"; else -> name
    }

    /** A query in a few plain words, as "How I got this" lists it. */
    fun plain(q: AskQuery, ledger: Ledger): String = QueryWords.lines(q, ledger.today).filter { it.first != "Asked for" }.joinToString(" · ") { (k, v) -> "${k.lowercase()} $v" }
}

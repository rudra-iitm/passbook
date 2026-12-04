package app.passbook.ask

/**
 * What keeps a model's reading honest about whose money was asked about. Pure, so it is tested.
 */
object Guard {
    private val contentless = Regex("^(?:all|all of them|all \\d+|all are same|all are the same|all same|same|same person|same one|they are (?:all )?the same|both|both of them|everyone|ok|okay|ok ok|k|yes|yeah|yep|y|no|nope|that one|this one|that|this|sure|fine|right|correct|hmm+|sab|sab ek hi hai|dono|haan|ha|nahi|theek hai|thik hai)$")

    /** A reply that says nothing on its own ("all are same", "ok", "that one"): with no question open, it never yields a figure. */
    fun contentless(text: String): Boolean = contentless.matches(text.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim())

    /** How a coverage error starts, so it can be told from a schema one. */
    const val NAMES = "the question names"
    const val NOTHING_ASKED = "That doesn't ask about anything on its own."

    /**
     * A follow-up as a model read it, applied as a change to [prev]: what [next] sets replaces, and every filter of [prev] it leaves out
     * is kept, unless the owner's words take it away ("all payees", "overall", "any category", "without the tag"). Null when the result
     * is not a query the schema allows; the caller then keeps the model's own.
     */
    fun amend(prev: AskQuery, next: AskQuery, text: String, ownCategories: Collection<String> = emptyList()): AskQuery? {
        val norm = Rules.normalise(text)
        fun says(re: String) = Regex(re).containsMatchIn(norm)
        val everyone = says("\\b(all payees|every payee|everyone|everybody|overall|in total|across all|anyone|all people|all merchants|all shops)\\b")
        val noTag = says("\\b(without (?:the |any )?tags?|any tag|all tags|untagged|no tag)\\b") || everyone
        val anyCategory = says("\\b(any category|all categories|every category|overall|in total|everything)\\b")
        val anyAccount = says("\\b(all accounts|every account|any account|all my accounts)\\b")
        val anyTime = says("\\b(any time|all day|whole day)\\b")
        val f = prev.filters; val n = next.filters
        val filters = n.copy(
            payees = n.payees.ifEmpty { if (everyone) emptyList() else f.payees },
            payeeExact = if (n.payees.isNotEmpty()) n.payeeExact else !everyone && f.payeeExact,
            tags = n.tags.ifEmpty { if (noTag) emptyList() else f.tags },
            tagExact = if (n.tags.isNotEmpty()) n.tagExact else !noTag && f.tagExact,
            routine = n.routine ?: f.routine.takeIf { !everyone }, routineExact = if (n.routine != null) n.routineExact else !everyone && f.routineExact,
            text = n.text ?: f.text.takeIf { !everyone },
            categories = n.categories.ifEmpty { if (anyCategory) emptyList() else f.categories },
            account = n.account ?: f.account.takeIf { !anyAccount },
            modes = n.modes.ifEmpty { f.modes }, direction = n.direction ?: f.direction,
            minMinor = n.minMinor ?: f.minMinor, maxMinor = n.maxMinor ?: f.maxMinor,
            inStatement = n.inStatement ?: f.inStatement,
            times = n.times.ifEmpty { if (anyTime) emptyList() else f.times }, weekdays = n.weekdays.ifEmpty { f.weekdays },
        )
        val measured = next.intent in QueryJson.measured
        // What the question before left out stays left out, unless the owner takes it back ("include it", "everything").
        val include = says("\\b(include|including|everything|count it|add it back)\\b")
        val q = next.copy(filters = filters, exclude = if (next.exclude.empty && !include) prev.exclude else next.exclude, period = next.period ?: prev.period.takeIf { next.intent in QueryJson.rowIntents },
            measure = next.measure ?: prev.measure.takeIf { measured && it != Measure.Exchange || measured && filters.payees.isNotEmpty() })
        return (QueryJson.decode(QueryJson.encode(q), ownCategories.toList()) as? QueryJson.Ok)?.query
    }

    /**
     * Words of [text] that name something on this phone (a payee, a tag, a title, a routine, one of the owner's categories) that
     * [q] does not narrow by. A reading that drops one answers a different question, so it is refused. Empty when all is covered.
     */
    fun uncovered(text: String, q: AskQuery, known: Rules.Known): List<String> {
        val norm = Rules.normalise(text)
        val f = q.filters
        val x = q.exclude
        // A name the question leaves out is covered by the exclusion: it is not dropped.
        val inQuery = (f.payees + f.tags + f.categories + listOfNotNull(f.text, f.routine, f.account) + x.payees + x.tags + x.categories + x.titles).map { it.lowercase() }
        fun covered(name: String) = inQuery.any { it.contains(name.lowercase()) || name.lowercase().contains(it) }
        val out = mutableListOf<String>()
        fun named(name: String) = Regex("(?<![\\p{L}\\p{N}_])" + Regex.escape(Rules.normalise(name).trim()) + "(?![\\p{L}\\p{N}_])").containsMatchIn(norm)
        for (n in known.routines + known.tags + known.titles + known.categories) if (n.isNotBlank() && named(n) && !covered(n)) out += "the question names \"$n\" but the query leaves it out"
        // A payee's own word ("sushant") with no payee in the query.
        if (f.payees.isEmpty() && x.payees.isEmpty()) for (w in norm.trim().split(' ').filter { it in known.payeeWords }.distinct()) {
            if (!covered(w)) out += "the question names the payee \"$w\" but the query has no payee"
        }
        return out
    }
}

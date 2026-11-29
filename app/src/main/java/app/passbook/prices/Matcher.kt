package app.passbook.prices

/**
 * Decides which AMFI scheme a held scheme name refers to.
 *
 * The rule is "one confident match or none". A wrong price is worse than no price, so:
 *  - Direct vs Regular must agree, and both sides must actually say which they are.
 *  - Growth vs IDCW (dividend) vs Bonus must agree, and both sides must say.
 *  - The remaining words of the name must be the same set of words, apart from punctuation, case, spacing
 *    ("Mid Cap" = "Midcap") and filler ("Fund", "Plan", "Option"). A very small tolerance exists for
 *    a few words that fund houses add or drop without it being a different fund (see [SOFT]).
 *  - If two different AMFI schemes fit equally well and their NAVs differ, nothing is matched.
 */
object Matcher {
    enum class Plan { DIRECT, REGULAR }
    enum class Option { GROWTH, IDCW, BONUS }

    /** A name reduced to what identifies the fund. Null plan/option means the name does not say. */
    data class Described(val plan: Plan?, val option: Option?, val core: Set<String>)

    data class Candidate(val code: String, val name: String, val planText: String, val optionText: String, val nav: String, val navDate: String) {
        val label: String get() = listOf(name, planText, optionText).filter { it.isNotBlank() }.joinToString(" - ")
    }

    sealed interface Outcome {
        data class Matched(val candidate: Candidate, val exact: Boolean) : Outcome
        /** Several schemes fit equally well and are priced differently. */
        data class Ambiguous(val count: Int) : Outcome
        data object None : Outcome
    }

    /** Words that carry no identity. */
    private val NOISE = setOf("fund", "funds", "plan", "option", "scheme", "the", "a", "an", "of", "and", "mutual", "mf")
    /** Words a fund house may add or drop without it being another fund. Deliberately tiny. */
    private val SOFT = setOf("equity", "opportunities", "india")
    private val IDCW_WORDS = setOf("idcw", "payout", "reinvestment", "reinvest")
    private val RENAMED = Regex("""\((?:formerly|erstwhile|earlier)[^)]*\)""", RegexOption.IGNORE_CASE)
    private const val FUZZY_MIN = 0.8

    fun tokens(text: String): List<String> {
        val t = text.lowercase()
            .replace(RENAMED, " ")
            .replace("&", " and ")
            .replace(Regex("""income\s+distribution\s+cum\s+capital\s+withdrawal"""), " idcw ")
            .replace(Regex("""dividend\s+yield"""), "divyield")            // a kind of fund, not a payout option
            .replace("dividend", " idcw ")
            .replace(Regex("""['’`]"""), "")                              // children's = childrens
            .replace(Regex("""(?<=[a-z])(?=[0-9])|(?<=[0-9])(?=[a-z])"""), " ") // nifty50 = nifty 50
            .replace(Regex("""[^a-z0-9]+"""), " ")
        val raw = t.split(' ').filter { it.isNotEmpty() }
        // "mid cap" = "midcap", "flexi cap" = "flexicap"
        val out = ArrayList<String>(raw.size)
        for (w in raw) {
            if (w == "cap" && out.isNotEmpty() && out.last().all { it.isLetter() }) out[out.lastIndex] = out.last() + "cap" else out.add(w)
        }
        return out
    }

    private fun planOf(words: List<String>): Plan? = when {
        "direct" in words && "regular" in words -> null
        "direct" in words -> Plan.DIRECT
        "regular" in words -> Plan.REGULAR
        else -> null
    }

    private fun optionOf(words: List<String>): Option? = when {
        words.any { it in IDCW_WORDS } -> Option.IDCW
        "bonus" in words -> Option.BONUS
        "growth" in words -> Option.GROWTH
        else -> null
    }

    private fun MutableList<String>.dropLast(word: String) { val i = lastIndexOf(word); if (i >= 0) removeAt(i) }

    /** A free-text name such as "Acme Flexi Cap Fund Direct Growth" or "Acme Flexi Cap Fund - Direct Plan - Growth Option". */
    fun describe(text: String): Described {
        val words = tokens(text).toMutableList()
        // "Direct" wins over a "Regular" that is part of the fund's own name ("Regular Savings Fund - Direct Plan").
        val plan = when { "direct" in words -> Plan.DIRECT; "regular" in words -> Plan.REGULAR; else -> null }
        if (plan != null) words.dropLast(if (plan == Plan.DIRECT) "direct" else "regular")
        val option = optionOf(words)
        // Only the last "growth" is the option; an earlier one belongs to the name ("Growth Opportunities Fund - Growth").
        if (option == Option.GROWTH) words.dropLast("growth")
        return Described(plan, option, words.filterNot { it in NOISE }.toSet())
    }

    /** An AMFI row. Newer files give plan and option in their own columns; older ones put them in the name. */
    fun describe(c: Candidate): Described {
        if (c.planText.isBlank() && c.optionText.isBlank()) return describe(c.name)
        val planWords = tokens(c.planText)
        val optionWords = tokens(c.optionText).toMutableList()
        val nameWords = tokens(c.name).toMutableList()
        val fromPlan = planOf(planWords)
        val fromOption = planOf(optionWords)
        val plan = when {
            // The source contradicts itself for a few rows; such a row can never be a confident match.
            fromPlan != null && fromOption != null && fromPlan != fromOption -> return Described(null, null, emptySet())
            fromPlan != null || fromOption != null -> fromPlan ?: fromOption
            else -> describe(c.name).plan.also { p -> if (p != null) nameWords.dropLast(if (p == Plan.DIRECT) "direct" else "regular") }
        }
        optionWords.removeAll(setOf("direct", "regular"))
        val option: Option?
        if (optionWords.isNotEmpty()) {
            option = optionOf(optionWords)
            if (option == Option.GROWTH) optionWords.dropLast("growth")
        } else {
            option = optionOf(nameWords)
            if (option == Option.GROWTH) nameWords.dropLast("growth")
        }
        // Whatever else the option says (e.g. "monthly", "payout") is part of the identity: those are separate NAVs.
        return Described(plan, option, (nameWords + optionWords).filterNot { it in NOISE }.toSet())
    }

    /**
     * 1.0 = same fund words. Between [FUZZY_MIN] and 1.0 = one side has a few extra [SOFT] words only.
     * 0.0 = not this fund (plan or option disagree or are not stated, or the names differ in a word that matters).
     */
    fun score(held: Described, cand: Described): Double {
        if (held.plan == null || held.option == null || held.plan != cand.plan || held.option != cand.option) return 0.0
        if (held.core.isEmpty() || cand.core.isEmpty()) return 0.0
        if (held.core == cand.core) return 1.0
        val extra = (held.core - cand.core) + (cand.core - held.core)
        if (!extra.all { it in SOFT }) return 0.0
        val common = held.core.intersect(cand.core).size.toDouble()
        val jaccard = common / (held.core.size + cand.core.size - common)
        return if (jaccard >= FUZZY_MIN) jaccard else 0.0
    }

    /** Picks the single scheme for [held] from candidates that already scored above zero. */
    fun decide(scored: List<Pair<Candidate, Double>>): Outcome {
        val best = scored.maxOfOrNull { it.second } ?: return Outcome.None
        if (best <= 0.0) return Outcome.None
        val top = scored.filter { it.second == best }.map { it.first }.distinctBy { it.code }
        // A near match is only trusted when it is the only near match at all.
        if (best < 1.0 && scored.map { it.first.code }.distinct().size > 1) return Outcome.Ambiguous(scored.size)
        if (top.size == 1) return Outcome.Matched(top[0], best == 1.0)
        // The same fund is sometimes listed under two codes. That is harmless only if they are priced identically.
        val nav = top[0].nav.toBigDecimalOrNull()
        val sameNav = nav != null && top.all { it.navDate == top[0].navDate && it.nav.toBigDecimalOrNull()?.compareTo(nav) == 0 }
        return if (sameNav) Outcome.Matched(top.minBy { it.code }, best == 1.0) else Outcome.Ambiguous(top.size)
    }

    fun match(held: String, candidates: Sequence<Candidate>): Outcome {
        val h = describe(held)
        return decide(candidates.mapNotNull { c -> score(h, describe(c)).takeIf { it > 0.0 }?.let { c to it } }.toList())
    }
}

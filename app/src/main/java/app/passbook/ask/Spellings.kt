package app.passbook.ask

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * One person under several spellings. Banks cut names short, so the same person is "Asha", "Asha V", "Asha Verma Ra" and "Asha Verma
 * Rao". Pure, so every rule is tested.
 */
object Spellings {
    fun words(name: String): List<String> = name.lowercase().replace("'", "").replace("’", "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    /** [a] is [b] cut short word by word: every word but its last is [b]'s, and its last begins [b]'s word in that place. */
    fun truncates(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || a.size > b.size) return false
        for (i in 0 until a.size - 1) if (a[i] != b[i]) return false
        return b[a.size - 1].startsWith(a.last())
    }

    private fun related(a: List<String>, b: List<String>) = truncates(a, b) || truncates(b, a)

    /**
     * Two fuller names cut by a bank's character limit: one ends part-way through a word of the other ("Asha Verma Ra", "Asha Verma Rao").
     * A whole word missing at the end ("Tamarind Kitchen", "Tamarind Kitchen Express") is as likely another shop, and is asked about.
     */
    private fun cut(a: List<String>, b: List<String>): Boolean {
        fun one(x: List<String>, y: List<String>) = truncates(x, y) && (x.size == y.size || x.last() != y[x.size - 1])
        return one(a, b) || one(b, a)
    }

    /** A bare first name, or a first name and an initial: too little to say whose it is on its own. */
    fun short(w: List<String>): Boolean = w.size == 1 || (w.size == 2 && w[1].length == 1)

    /**
     * The payees in [found] grouped by person. Names where one is the other cut short are one person; a bare first name or first name and
     * initial joins the one group it fits, and stays apart when it fits two (it could be either). [aliases] are sets of payee keys the
     * owner has said are one person; they join whatever they touch.
     */
    fun group(found: List<Resolver.Payee>, aliases: List<Set<String>> = emptyList(), apart: List<Set<String>> = emptyList()): List<List<Resolver.Payee>> {
        val n = found.size
        val parent = IntArray(n) { it }
        fun root(i: Int): Int { var x = i; while (parent[x] != x) x = parent[x]; return x }
        fun join(a: Int, b: Int) { val ra = root(a); val rb = root(b); if (ra != rb) parent[maxOf(ra, rb)] = minOf(ra, rb) }
        // Names the owner split apart are never joined by spelling again.
        fun kept(a: Int, b: Int) = apart.any { found[a].key in it && found[b].key in it }
        val w = found.map { words(it.name).ifEmpty { it.key.split(' ') } }
        // A shop's names are not a person's: "Swiggy" and "Swiggy Instamart" are two services, so a known brand is never grouped by spelling.
        val branded = found.map { app.passbook.ui.Brands.merchant(it.name) != null }
        val long = (0 until n).filter { !short(w[it]) && !branded[it] }
        for (i in long) for (j in long) if (i < j && cut(w[i], w[j]) && !kept(i, j)) join(i, j)
        // Each short name joins the single group it fits, if there is one.
        for (s in (0 until n).filter { short(w[it]) && !branded[it] }) {
            val fits = long.filter { related(w[s], w[it]) && !kept(s, it) }.map { root(it) }.toSet()
            if (fits.size == 1) join(s, fits.first())
        }
        // What the owner said is one person, is.
        for (set in aliases) {
            val members = (0 until n).filter { found[it].key in set }
            for (i in members.drop(1)) join(members[0], i)
        }
        return (0 until n).groupBy { root(it) }.values.map { idx -> idx.map { found[it] } }
    }

    /** The name a group is said by: its longest spelling, the fullest the bank wrote. */
    fun nameOf(group: List<Resolver.Payee>): String = group.maxBy { it.name.length }.name
}

/**
 * The payees the owner has said are one person, as sets of payee keys. Kept like the owner's other data: in settings on this phone,
 * carried in backups, gone with "Delete all my data"; the sample ledger keeps its own. Used by Ask only: the ledger itself is unchanged.
 */
object PayeeAliases {
    const val PREFS = "passbook-payee-aliases"
    const val SAMPLE_PREFS = "passbook-payee-aliases-sample"
    private const val KEY = "sets"
    private const val APART = "apart"
    val all = MutableStateFlow<List<Set<String>>>(emptyList())
    /** Payee keys the owner split apart ("Split" under an answer): never grouped by spelling again. */
    val apart = MutableStateFlow<List<Set<String>>>(emptyList())

    private fun prefs(context: Context) = context.getSharedPreferences(
        if ((context.applicationContext as? app.passbook.PassbookApp)?.demo == true) SAMPLE_PREFS else PREFS, Context.MODE_PRIVATE)

    /** One set per line, keys separated by a tab. */
    internal fun encode(sets: List<Set<String>>): String = sets.joinToString("\n") { it.sorted().joinToString("\t") }
    internal fun decode(text: String?): List<Set<String>> = text.orEmpty().split('\n').map { l -> l.split('\t').filter { it.isNotBlank() }.toSet() }.filter { it.size > 1 }

    /** [sets] with [keys] said to be one person: any set they touch is folded into one. Pure. */
    internal fun added(sets: List<Set<String>>, keys: Set<String>): List<Set<String>> {
        if (keys.size < 2) return sets
        val (touch, rest) = sets.partition { it.any { k -> k in keys } }
        return rest + listOf(touch.flatten().toSet() + keys)
    }

    /** [sets] with [keys] no longer one person. Pure. */
    internal fun removed(sets: List<Set<String>>, keys: Set<String>): List<Set<String>> = sets.filter { s -> s.none { it in keys } }

    fun load(context: Context) { val p = prefs(context); all.value = decode(p.getString(KEY, null)); apart.value = decode(p.getString(APART, null)) }
    private fun save(context: Context?) { context?.let { prefs(it).edit().putString(KEY, encode(all.value)).putString(APART, encode(apart.value)).apply() } }
    /** [keys] are one person, from now on. */
    fun add(context: Context?, keys: Set<String>) { all.value = added(all.value, keys); apart.value = removed(apart.value, keys); save(context) }
    /** [keys] are not one person: forgotten as one, and never grouped by spelling again. */
    fun split(context: Context?, keys: Set<String>) { all.value = removed(all.value, keys); apart.value = added(removed(apart.value, keys), keys); save(context) }
}

/**
 * A typed reply while a clarifying question is open. It belongs to that question: it is matched here, on the phone, against the
 * choices, and never sent to a model as a question of its own. Pure.
 */
object ClarifyReply {
    sealed interface Reply
    /** The reply picked [choice] (or all of them). */
    data class Picked(val choice: Choice) : Reply
    /** It is a whole question of its own, which the rules can read: the clarification is closed and it is asked. */
    data object NewQuestion : Reply
    /** Neither: ask again, briefly, with the same choices. */
    data object Unclear : Reply

    const val AGAIN = "Tap one, or say “all”."

    private val allWords = Regex("^(?:all|all of them|all of these|all \\d+|all are same|all are the same|all same|all the same|same|same person|same one|they are (?:all )?the same|they are same|they re the same|theyre the same|its the same person|it is the same person|both|both of them|both are same|everyone|every one|sab|sab ek hi hai|sab ek hai|sab same hai|sab same|dono|dono same|dono ek hi hai)$")
    private val ordinals = listOf(
        Regex("^(?:the )?(?:first|1st|1|one|pehla|pehle wala)(?: one)?$") to 0, Regex("^(?:the )?(?:second|2nd|2|two|dusra)(?: one)?$") to 1,
        Regex("^(?:the )?(?:third|3rd|3|three|teesra)(?: one)?$") to 2, Regex("^(?:the )?(?:fourth|4th|4|four)(?: one)?$") to 3,
    )
    private val filler = setOf("the", "one", "wala", "vala", "wali", "i", "mean", "meant", "it", "is", "its", "please", "pls", "that", "only", "just", "ka", "ki")

    private fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Whether [c] stands for every choice ("All 4 · same person", "Both"). */
    fun isAll(c: Choice): Boolean = c.label.startsWith("All ") || c.label == "Both"

    fun of(text: String, clarify: Outcome.Clarify, isQuestion: (String) -> Boolean): Reply {
        val t = norm(text)
        val all = clarify.choices.firstOrNull(::isAll)
        val one = clarify.choices.filterNot(::isAll)
        if (t.isEmpty()) return Unclear
        if (allWords.matches(t)) return all?.let { Picked(it) } ?: if (one.size == 1) Picked(one[0]) else Unclear
        if (t == "last" || t == "the last one" || t == "last one") return one.lastOrNull()?.let { Picked(it) } ?: Unclear
        ordinals.firstOrNull { it.first.matches(t) }?.let { (_, i) -> return one.getOrNull(i)?.let { Picked(it) } ?: Unclear }
        // A chip's label, or a clear piece of it ("sushant s", "the wayal one"): every word begins a word of exactly one choice.
        val said = t.split(' ').filter { it !in filler }
        if (said.isNotEmpty()) {
            one.firstOrNull { norm(it.label) == said.joinToString(" ") }?.let { return Picked(it) }
            val fits = one.filter { c -> val w = norm(c.label).split(' '); said.all { s -> w.any { it.startsWith(s) } } }
            if (fits.size == 1) return Picked(fits[0])
            // The most specific: a fragment fitting several is the one whose words it fills exactly, if only one does.
            val exact = fits.filter { c -> norm(c.label).split(' ').filter { it !in filler }.size == said.size }
            if (exact.size == 1) return Picked(exact[0])
        }
        return if (isQuestion(text)) NewQuestion else Unclear
    }
}

package app.passbook.statements

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The proper name of each holding, by ISIN. A demat statement prints cramped abbreviations ("KOTAK ARBFD DP GROW");
 * AMFI's daily file gives the scheme's real name for the same ISIN, and Gemini expands the few AMFI does not list.
 * Kept in preferences, so the statements database is untouched and names survive a re-read.
 */
object HoldingNames {
    private const val PREFS = "passbook-holding-names"
    /** ISIN to display name. Empty until loaded. */
    val names = MutableStateFlow<Map<String, String>>(emptyMap())

    fun load(context: Context) {
        names.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    }

    fun put(context: Context, found: Map<String, String>) {
        if (found.isEmpty()) return
        val e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        found.forEach { (isin, name) -> e.putString(isin, name) }
        e.apply()
        names.value = names.value + found
    }

    /** The printed name made readable when no proper name is known: "KOTAK ARBFD DP GROW" becomes "Kotak Arbfd DP Grow". */
    fun tidy(printed: String): String = printed.lowercase().split(" ").joinToString(" ") { w -> if (w.length <= 3 || w.any(Char::isDigit)) w.uppercase() else w.replaceFirstChar(Char::uppercase) }

    fun of(h: Holding, known: Map<String, String> = names.value): String = known[h.isin] ?: tidy(h.name)

    /**
     * Whether an expansion suggested by a model is believable for the printed name: it must be a name-sized string and
     * begin the same way, so "NATIONAL STOCK EX-EQ" can become "National Stock Exchange of India" but not something unrelated.
     */
    fun plausible(printed: String, suggested: String): Boolean {
        val s = suggested.trim()
        if (s.length !in 3..70 || s.any { it == '\n' }) return false
        val first = printed.trim().split(Regex("[^A-Za-z0-9]+")).firstOrNull { it.length >= 3 }?.lowercase() ?: return false
        return s.lowercase().split(Regex("[^a-z0-9]+")).firstOrNull()?.let { it.startsWith(first.take(4)) || first.startsWith(it.take(4)) } == true
    }
}

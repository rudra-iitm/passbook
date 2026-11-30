package app.passbook.sync

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Gmail accounts read in addition to the first one. The first account is whichever Google account approved Passbook; it needs no
 * entry here and nothing about it changes. Each extra account is approved separately and read after the first on every sync.
 * A failure in an extra account never fails the sync: it is noted in the activity log and the others carry on.
 */
object GmailAccounts {
    private const val PREFS = "passbook-sync"
    private const val KEY = "extraAccounts"
    val extra = MutableStateFlow<List<String>>(emptyList())

    /** Set by the open screen: starts Google's account chooser. Null when no screen is there to show it. */
    @Volatile var ask: (() -> Unit)? = null

    /** An address as it is kept: trimmed and lower case. Null for anything that is not one address. */
    internal fun clean(email: String?): String? = email?.trim()?.lowercase()?.takeIf { Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(it) }

    fun load(context: Context) { extra.value = list(context) }
    fun list(context: Context): List<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty().mapNotNull(::clean).sorted()
    fun add(context: Context, email: String) { clean(email)?.let { save(context, list(context) + it) } }
    fun remove(context: Context, email: String) = save(context, list(context) - email)
    private fun save(context: Context, all: List<String>) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY, all.toSet()).apply(); load(context) }
}

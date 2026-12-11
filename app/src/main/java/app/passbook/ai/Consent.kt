package app.passbook.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the owner agreed may go to Google's Gemini service once a key is saved. Alert email text goes whenever there is a key (the
 * owner is told so before the key is saved); statement text with every row (its account, card, PAN and phone numbers taken out first, [app.passbook.statements.StatementRedact]) and the names of holdings go only
 * when "Send statements to Gemini cloud" is on. Kept on this phone with the key and never in a backup.
 */
object GeminiConsent {
    private const val PREFS = "passbook-secrets"
    private const val STATEMENTS = "sendStatements"
    val statements = MutableStateFlow(false)

    /**
     * The setting's first value, decided once. An install that already had a key saved was already sending statements, and keeps
     * doing so rather than having its working setup quietly stop; a new install starts with it off.
     */
    fun firstStatements(keySaved: Boolean): Boolean = keySaved

    /** Called when the app starts, before any sync can run. */
    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.contains(STATEMENTS)) p.edit().putBoolean(STATEMENTS, firstStatements(Secrets(context).geminiKey != null)).commit()
        statements.value = p.getBoolean(STATEMENTS, false)
    }

    /** Read from disk, so a background sync in a process with no screen gets the owner's latest choice. */
    fun sendStatements(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(STATEMENTS, false)

    fun setStatements(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(STATEMENTS, on).commit()
        statements.value = on
    }
}

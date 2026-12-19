package app.passbook.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether statements go to Google's Gemini service to be read: whenever a Gemini key is saved, as alert emails and questions do. One
 * rule for all of it, so there is no switch: with a key Gemini reads everything, without one everything is read on this phone.
 * (Statement text has its account, card, PAN and phone numbers taken out first, [app.passbook.statements.StatementRedact].)
 */
object GeminiConsent {
    val statements = MutableStateFlow(false)

    /** Called when the app starts and whenever the key is saved or removed. */
    fun load(context: Context) { statements.value = sendStatements(context) }

    /** Read from the key itself, so a background sync in a process with no screen is right too. */
    fun sendStatements(context: Context): Boolean = runCatching { Secrets(context).geminiKey != null }.getOrDefault(false)
}

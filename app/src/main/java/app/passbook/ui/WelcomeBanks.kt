package app.passbook.ui

import app.passbook.gmail.Institutions
import app.passbook.statements.Statements

/**
 * What the welcome page says about which banks work, before the owner is asked for Gmail access. Built from the readers' own lists,
 * so it can never claim a bank the code does not read: a bank someone cannot use should be clear before they connect, not after.
 */
object WelcomeBanks {
    /** The short line under the button. */
    fun line(): String = "Works best with ${listing(Institutions.exactly)}. ${Institutions.generally.size} more banks and card issuers are read with care."

    /** The sheet behind "Which banks work?". */
    fun lines(): List<String> = listOf(
        "Read word for word: ${listing(Institutions.exactly)}. Their alerts are read by rules written for each one's own wording.",
        "Read with care: ${listing(Institutions.generally)}. A general reader takes the amount and direction; anything it is unsure of waits in Review for you.",
        "Checked against the statement on this phone: ${listing(Statements.onPhoneBanks)}. Other banks' statements are checked only if you add your own Gemini key and allow statements to be sent to it; until then their alerts are counted, unchecked.",
        "Only what your bank emails can be seen. Payments a bank announces only by SMS or in its own app do not reach Passbook.",
    )

    internal fun listing(names: List<String>): String = when (names.size) {
        0 -> "none yet"
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }
}

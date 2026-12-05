package app.passbook.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Where beta testers reach the developer. Both are empty until the owner fills them in (`docs/launch/PRIVACY_POLICY.md` asks for the
 * same two things). With no [EMAIL], feedback opens the share sheet so the tester picks how to send it; with no [POLICY_URL], the
 * Privacy policy row is not listed, since there is nothing to open.
 */
object Support {
    const val EMAIL = ""
    const val POLICY_URL = ""
}

/** The messages a tester sends: feedback in their own words, and the coverage report. Nothing is sent without their own tap on Send. */
object Feedback {
    fun subject(version: String) = "Passbook feedback ($version)"

    /** The tester writes above the line; under it, only what identifies the build. */
    fun body(version: String, android: String) = "What happened, and what did you expect?\n\n\n—\nPassbook $version · Android $android"

    /** An email to [email] when one is set, else plain text for any app the tester picks. */
    fun intent(email: String, subject: String, text: String): Intent =
        if (email.isNotEmpty()) Intent(Intent.ACTION_SENDTO, "mailto:".toUri())
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(email)).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        else Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text), null)

    /** Opens [intent]; a phone with no email app falls back to the share sheet, so the tap is never lost. */
    fun open(context: Context, intent: Intent, subject: String, text: String) {
        val opened = runCatching { context.startActivity(intent) }.isSuccess
        if (!opened) runCatching { context.startActivity(intent("", subject, text)) }
    }
}

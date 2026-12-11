package app.passbook.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Where beta testers reach the developer. Both are empty until the owner fills them in (`docs/launch/PRIVACY_POLICY.md` asks for the
 * same two things). With no [EMAIL], feedback opens the share sheet so the tester picks how to send it, and the page says first that
 * nobody is filled in on it; with no [POLICY_URL], the Privacy policy row is not listed, since there is nothing to open.
 */
object Support {
    const val EMAIL = ""
    const val POLICY_URL = ""
}

/** The messages a tester sends: feedback in their own words, and the coverage report. Nothing is sent without their own tap on Send. */
object Feedback {
    fun subject(version: String) = "Passbook feedback, version $version"

    /**
     * Blank space for the tester's own words, then only what identifies the build. Nothing is written in for them: a question put
     * there reads, to whoever receives it, as something the tester said.
     */
    fun body(version: String, android: String) = "\n\n\n\nPassbook version: $version\nAndroid version: $android\n"

    /** The two lines [body] ends with, for showing on the page: what goes with the tester's words, and all that does. */
    fun details(version: String, android: String) = body(version, android).trim()

    /** What the page says before anything opens: where the note goes, and that it is the tester who sends it. */
    fun about(email: String): String =
        if (email.isNotEmpty()) "This opens your email app with a note to $email. Write what happened and what you expected, then send it. Passbook sends nothing by itself."
        else "This opens your phone's share sheet with a note to write in. This build has no feedback address in it, so pick the app you use to reach the person who gave you this build, and send it to them. Passbook sends nothing by itself."

    /** What the page says when the tap opened nothing ([open] returned false). */
    const val NO_APP = "No app on this phone could open the note. Tell the person who gave you this build what happened, and give them the two lines above."

    /** An email to [email] when one is set, else plain text for any app the tester picks. */
    fun intent(email: String, subject: String, text: String): Intent =
        if (email.isNotEmpty()) Intent(Intent.ACTION_SENDTO, "mailto:".toUri())
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(email)).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text)
        else Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text), null)

    /**
     * Opens [intent]; a phone with no email app falls back to the share sheet. Returns whether anything opened, so the page can say
     * so when nothing did instead of leaving the tap without an answer. (When the share sheet opens with no app in it, Android says
     * that itself.)
     */
    fun open(context: Context, intent: Intent, subject: String, text: String): Boolean {
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
        // The share sheet was what failed: there is nothing further to fall back to.
        if (intent.action == Intent.ACTION_CHOOSER) return false
        return runCatching { context.startActivity(intent("", subject, text)) }.isSuccess
    }
}

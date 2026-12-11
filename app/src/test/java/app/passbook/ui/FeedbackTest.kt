package app.passbook.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Feedback reaches the developer by the tester's own app and their own tap; with no address set yet, they pick where it goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FeedbackTest {
    @Test fun withNoAddressTheTesterPicksTheApp() {
        val i = Feedback.intent("", "Passbook feedback, version 0.1 (1)", "body")
        assertEquals(Intent.ACTION_CHOOSER, i.action)
        @Suppress("DEPRECATION") val inner = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("text/plain", inner.type)
        assertEquals("body", inner.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("Passbook feedback, version 0.1 (1)", inner.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test fun withAnAddressItIsAnEmailToIt() {
        val i = Feedback.intent("support@example.com", "s", "t")
        assertEquals(Intent.ACTION_SENDTO, i.action)
        assertEquals("mailto:", i.dataString)
        assertArrayEquals(arrayOf("support@example.com"), i.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals("t", i.getStringExtra(Intent.EXTRA_TEXT))
    }

    /**
     * Only what identifies the build goes in by itself, under blank space for the tester's own words. Regression: the note opened with
     * "What happened, and what did you expect?" already written in it, as if the tester had said it.
     */
    @Test fun theBodyLeavesRoomForTheTestersWordsAboveTheBuildLines() {
        val body = Feedback.body("0.1 (1)", "16")
        assertTrue("blank space comes first", body.startsWith("\n\n\n"))
        assertEquals(listOf("Passbook version: 0.1 (1)", "Android version: 16"), body.trim().lines())
        assertFalse(body.contains("@")); assertFalse(body.contains("\u2014"))
    }

    @Test fun theSubjectSaysWhatItIsAndWhichBuild() {
        assertEquals("Passbook feedback, version 0.1 (1)", Feedback.subject("0.1 (1)"))
    }

    /** With no address built in, the tap opens a share sheet with nobody on it; the page says so, and who to send it to. */
    @Test fun thePageSaysWhereTheNoteGoes() {
        val none = Feedback.about("")
        assertTrue(none.contains("no feedback address")); assertTrue(none.contains("the person who gave you this build")); assertTrue(none.contains("sends nothing by itself"))
        val set = Feedback.about("support@example.com")
        assertTrue(set.contains("support@example.com")); assertFalse(set.contains("no feedback address"))
    }

    /** A phone where nothing can open the note: every way is tried, and the caller is told so it can say so. */
    private class Refusing(base: Context, val refuse: (Intent) -> Boolean) : ContextWrapper(base) {
        val asked = ArrayList<String?>()
        override fun startActivity(intent: Intent) { asked += intent.action; if (refuse(intent)) throw ActivityNotFoundException() }
    }

    @Test fun whenNothingCanOpenTheNoteTheTapSaysSo() {
        val phone = Refusing(ApplicationProvider.getApplicationContext()) { true }
        assertFalse(Feedback.open(phone, Feedback.intent("support@example.com", "s", "t"), "s", "t"))
        assertEquals(listOf(Intent.ACTION_SENDTO, Intent.ACTION_CHOOSER), phone.asked)
        assertFalse(Feedback.open(phone, Feedback.intent("", "s", "t"), "s", "t"))
    }

    @Test fun withNoEmailAppTheShareSheetOpensInstead() {
        val phone = Refusing(ApplicationProvider.getApplicationContext()) { it.action == Intent.ACTION_SENDTO }
        assertTrue(Feedback.open(phone, Feedback.intent("support@example.com", "s", "t"), "s", "t"))
        assertEquals(listOf(Intent.ACTION_SENDTO, Intent.ACTION_CHOOSER), phone.asked)
    }

    @Test fun thePolicyRowWaitsForAWebAddress() {
        fun about(policy: Boolean) = Places.settings(debuggable = false, demo = false, policy = policy).single { it.title == "About" }.places
        assertEquals(listOf(Place.Version, Place.Coverage, Place.Feedback), about(false))
        assertEquals(listOf(Place.Version, Place.Coverage, Place.Feedback, Place.Policy), about(true))
        assertEquals(Support.POLICY_URL.isNotEmpty(), Place.Policy in Places.settings(debuggable = false, demo = false).flatMap { it.places })
        // No page shows the same icon twice, with every row listed.
        val glyphs = Places.settings(debuggable = true, demo = false, policy = true).flatMap { it.places }.map { it.glyph } + Glyph.Back
        assertEquals(glyphs.size, glyphs.toSet().size)
    }
}

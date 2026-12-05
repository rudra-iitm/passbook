package app.passbook.ui

import android.content.Intent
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
        val i = Feedback.intent("", "Passbook feedback (0.1 (1))", "body")
        assertEquals(Intent.ACTION_CHOOSER, i.action)
        @Suppress("DEPRECATION") val inner = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("text/plain", inner.type)
        assertEquals("body", inner.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("Passbook feedback (0.1 (1))", inner.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test fun withAnAddressItIsAnEmailToIt() {
        val i = Feedback.intent("support@example.com", "s", "t")
        assertEquals(Intent.ACTION_SENDTO, i.action)
        assertEquals("mailto:", i.dataString)
        assertArrayEquals(arrayOf("support@example.com"), i.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals("t", i.getStringExtra(Intent.EXTRA_TEXT))
    }

    /** Only what identifies the build goes in by itself; the rest is the tester's own words. */
    @Test fun theBodyCarriesTheBuildAndNothingElse() {
        val body = Feedback.body("0.1 (1)", "16")
        assertTrue(body.startsWith("What happened, and what did you expect?"))
        assertTrue(body.endsWith("Passbook 0.1 (1) · Android 16"))
        assertFalse(body.contains("@"))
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

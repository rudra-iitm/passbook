package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Ask's "How questions are read" sheet says what is true for the switches as they are, and each answer says when it was worked out
 * once it is no longer fresh. Regression: the sheet said "No model sees them" one line above a switch that lets Gemini answer with
 * the owner's records, and an answer from another day stood in the conversation with no date on it.
 */
class AskReadingTest {
    private fun said(onDevice: Boolean = false, cloudOn: Boolean = false, hasKey: Boolean = false, fullOn: Boolean = false, scripted: Boolean = false) =
        AskReading.lines(onDevice, cloudOn, hasKey, fullOn, scripted).joinToString("\n")

    @Test fun neverClaimsNoModelSeesTheRecordsWhileFullContextIsOn() {
        for (bits in 0 until 16) {
            fun bit(i: Int) = bits and (1 shl i) != 0
            val t = said(bit(0), bit(1), bit(2), fullOn = true, scripted = bit(3))
            assertFalse("with $bits: $t", t.contains("No model", ignoreCase = true))
        }
    }

    @Test fun withFullContextOnAndAKeyItSaysTheRecordsGoToGoogle() {
        val t = said(onDevice = true, cloudOn = true, hasKey = true, fullOn = true)
        assertTrue(t.contains("Full context is on")); assertTrue(t.contains("Google's Gemini")); assertTrue(t.contains("parts of your records"))
        // Nothing meant for the other ways of reading is left standing beside it.
        assertFalse(t.contains("Nothing leaves", ignoreCase = true)); assertFalse(t.contains("only the words"))
        assertTrue("the figures are still the phone's own", t.contains("worked out on this phone"))
        assertTrue("what happens when Google cannot be reached", t.contains("read on this phone instead"))
    }

    @Test fun fullContextOnWithNoKeySendsNothingAndSaysWhy() {
        val t = said(fullOn = true)
        assertTrue(t.contains("no Gemini key is saved")); assertTrue(t.contains("nothing is sent"))
        assertFalse(t.contains("goes to Google"))
    }

    @Test fun theDebugStandInIsSaidToSendNothing() {
        val t = said(hasKey = true, fullOn = true, scripted = true)
        assertTrue(t.contains("debug")); assertTrue(t.contains("Nothing is sent"))
        assertFalse(t.contains("goes to Google"))
    }

    /**
     * With the stand-in answering, a reply to a question Ask asked back, and a question the script fails on, are read as they are with
     * full context off. With Gemini cloud on and a key saved, the words of such a question can go to Google, so the sheet must
     * not say that nothing is sent. Regression: it said so whatever the cloud switch was set to.
     */
    @Test fun theDebugStandInDoesNotSayNothingIsSentWhenAQuestionsWordsCanGo() {
        val t = said(cloudOn = true, hasKey = true, fullOn = true, scripted = true)
        assertFalse(t, t.contains("Nothing is sent", ignoreCase = true))
        assertTrue(t, t.contains("None of your records are sent")); assertTrue(t, t.contains("only the words of your question and today's date"))
        assertTrue(t.contains("debug")); assertFalse(t.contains("goes to Google"))
        // With the cloud switch off, or with no key, nothing can go, and it says so.
        assertTrue(said(cloudOn = true, fullOn = true, scripted = true).contains("Nothing is sent"))
        assertTrue(said(hasKey = true, fullOn = true, scripted = true).contains("Nothing is sent"))
        assertFalse(said(hasKey = true, fullOn = true, scripted = true).contains("only the words"))
    }

    @Test fun withFullContextOffEachReaderIsSaidAsItIsNow() {
        said().let {
            assertTrue(it.contains("fixed rules")); assertTrue(it.contains("On-device Gemini is not ready on this phone")); assertTrue(it.contains("Gemini cloud is off"))
            assertTrue(it.contains("No model is given your transactions, balances or payees"))
        }
        said(onDevice = true, cloudOn = true, hasKey = true).let {
            assertTrue(it.contains("on-device Gemini")); assertTrue(it.contains("only the words of your question and today's date"))
            assertTrue(it.contains("No model is given your transactions, balances or payees"))
        }
        assertTrue(said(cloudOn = true).contains("no Gemini key is saved, so nothing is sent"))
    }

    /** The cloud switch for a question's words is the owner's own; on sample data it shows how it is set and is not changed. */
    @Test fun theWordsSwitchIsNotChangedOnSampleData() {
        assertFalse(AskReading.canSwitchWords(on = false, hasKey = true, sample = true)); assertFalse(AskReading.canSwitchWords(on = true, hasKey = true, sample = true))
        assertTrue(AskReading.canSwitchWords(on = false, hasKey = true, sample = false))
        // Without a key it can be turned off but not on.
        assertFalse(AskReading.canSwitchWords(on = false, hasKey = false, sample = false)); assertTrue(AskReading.canSwitchWords(on = true, hasKey = false, sample = false))
        assertTrue(AskReading.SAMPLE_SWITCH.contains("sample data"))
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun anAnswerFromAnotherDaySaysWhenItWasWorkedOut() {
        val now = at(14, 8, 5)
        assertEquals("Worked out yesterday, 9:40 pm", AskStamp.label(at(13, 21, 40), now, zone))
        assertEquals("Worked out 2 Nov, 9:40 pm", AskStamp.label(at(2, 21, 40), now, zone))
    }

    @Test fun anAnswerFromEarlierTodaySaysItsTimeAndAFreshOneSaysNothing() {
        val now = at(14, 21, 40)
        assertEquals("Worked out 8:05 am", AskStamp.label(at(14, 8, 5), now, zone))
        assertNull("just answered: the answer is what was asked for a moment ago", AskStamp.label(now - 59 * 60_000L, now, zone))
        // Midnight has passed: it is yesterday's, however few minutes ago.
        assertEquals("Worked out yesterday, 11:58 pm", AskStamp.label(at(13, 23, 58), at(14, 0, 3), zone))
    }
}

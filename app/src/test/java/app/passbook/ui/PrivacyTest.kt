package app.passbook.ui

import app.passbook.ui.Privacy.Switches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The "What leaves this phone" sheet: what goes out now, for the switches as they are, and what each switch still off would add.
 * Regression: Gmail, AMFI and the bank's website were listed even with nothing connected, Ask's full context was never listed, and
 * nothing said what turning a switch on would start sending.
 */
class PrivacyTest {
    private fun now(s: Switches) = Privacy.now(s).joinToString("\n")
    private fun wouldAdd(s: Switches) = Privacy.wouldAdd(s).joinToString("\n")

    @Test fun withNothingConnectedNothingLeavesAndEverySwitchSaysWhatItWouldAdd() {
        val s = Switches()
        assertEquals(emptyList<String>(), Privacy.now(s))
        val off = wouldAdd(s)
        listOf("Connect Gmail", "AMFI", "Gemini key", "Send statements to Gemini cloud", app.passbook.ask.AskSettings.TITLE, "Full context", "Drive backup", "Merchant logos")
            .forEach { assertTrue("$it is not offered", off.contains(it)) }
    }

    /**
     * Sample data stores no mail, so Gmail always counts as not connected there. The list must not then read as if the owner's own
     * Gmail were not connected: it says no mail is fetched while sample data is open, and what starts again on leaving it. Sources
     * offers no Connect button on sample data either, so the line does not point to one.
     */
    @Test fun onSampleDataTheGmailLineSaysWhatLeavingItWouldStart() {
        val off = wouldAdd(Switches(sample = true))
        assertFalse(off.contains("Connect Gmail, on Sources"))
        assertTrue(off.contains("no mail is fetched while sample data is open"))
        assertTrue(off.contains("With your own ledger open and Gmail connected, Passbook asks Google for your bank emails"))
        assertTrue(off.contains("bank's own website"))
        // The other lines are about switches that act the same on sample data, so they stay as they are.
        assertEquals(Privacy.wouldAdd(Switches()).drop(1), Privacy.wouldAdd(Switches(sample = true)).drop(1))
    }

    /**
     * No mail is fetched while sample data is open, so with a Gemini key saved no alert email and no statement is read by Gemini
     * there. Regression: the sheet still listed "the text of your bank alert emails ... on every sync" as going now. It is what
     * leaving sample data starts again, and is listed as that.
     */
    @Test fun onSampleDataWithAKeyNoMailIsSaidToGoToGeminiNow() {
        val s = Switches(gemini = true, statements = true, sample = true)
        assertFalse(now(s).contains("bank alert emails")); assertFalse(now(s).contains("each statement")); assertFalse(now(s).contains("every sync"))
        assertEquals(emptyList<String>(), Privacy.now(s))
        val leaving = Privacy.wouldAdd(s).single { it.contains("bank alert emails") }
        assertTrue(leaving, leaving.startsWith("Leaving sample data")); assertTrue(leaving.contains("Gemini")); assertTrue(leaving.contains("each statement"))
        // With statements switched off, that line says so, and the switch itself is still offered once.
        val off = Privacy.wouldAdd(s.copy(statements = false))
        assertTrue(off.single { it.contains("bank alert emails") }.contains("Statements are not sent"))
        assertEquals(1, off.count { it.contains("each statement") })
        // A question asked on sample data is read as any other is, so what Ask sends is still listed as going now.
        val asking = now(Switches(gemini = true, askCloud = true, fullContext = true, sample = true))
        assertTrue(asking.contains("the words of a question")); assertTrue(asking.contains("parts of your records"))
        assertFalse(asking.contains("bank alert emails"))
        // With your own ledger open nothing changes.
        assertTrue(now(Switches(gemini = true)).contains("bank alert emails, to be read, on every sync"))
    }

    @Test fun eachDestinationIsNamedAsOnOnlyWhenItIsInUse() {
        assertTrue(now(Switches(gmail = true)).contains("Gmail")); assertTrue(now(Switches(gmail = true)).contains("bank's own website"))
        assertFalse(now(Switches(gmail = true)).contains("Gemini service"))
        assertTrue(now(Switches(funds = true)).contains("AMFI"))
        assertTrue(now(Switches(drive = true)).contains("Google Drive"))
        assertTrue(now(Switches(logos = true)).contains("icon service"))
        assertTrue(now(Switches(gemini = true)).contains("bank alert emails"))
        assertFalse(now(Switches(gemini = true)).contains("each statement"))
        assertTrue(now(Switches(gemini = true, statements = true)).contains("each statement"))
    }

    @Test fun nothingGoesToGeminiWithoutAKeyWhateverIsSwitchedOn() {
        val s = Switches(statements = true, askCloud = true, fullContext = true)
        assertFalse(now(s).contains("Gemini"))
        // The key is then the one switch standing between those choices and Google, and it says so.
        val key = Privacy.wouldAdd(s).single { it.contains("Gemini key") }
        assertTrue(key.contains("each statement")); assertTrue(key.contains("question")); assertTrue(key.contains("parts of your records"))
    }

    @Test fun questionsAreNamedOnlyWhenTheCloudSwitchIsOnWithAKey() {
        assertFalse(now(Switches(gemini = true)).contains("question"))
        assertTrue(now(Switches(gemini = true, askCloud = true)).contains("the words of a question"))
        assertTrue(now(Switches(gemini = true, askCloud = true)).contains("Nothing from your records"))
    }

    @Test fun fullContextIsListedWithWhatItSendsOnceItIsOnWithAKey() {
        val on = now(Switches(gemini = true, fullContext = true))
        assertTrue(on.contains("full context")); assertTrue(on.contains("parts of your records")); assertTrue(on.contains("balances"))
        assertFalse(now(Switches(gemini = true)).contains("parts of your records"))
        assertTrue(wouldAdd(Switches(gemini = true)).contains("Full context"))
        assertFalse(wouldAdd(Switches(gemini = true, fullContext = true)).contains("Full context"))
    }

    /** Whatever the switches, each thing that can leave is said in exactly one of the two lists: as going now, or as what a switch would add. */
    @Test fun everyDestinationIsEitherOnNowOrOfferedNeverBothNorNeither() {
        val marks = mapOf("gmail" to "bank emails", "funds" to "AMFI", "gemini" to "bank alert emails", "statements" to "each statement",
            "askCloud" to "question Ask", "fullContext" to "parts of your records", "drive" to "backup file", "logos" to "icon service")
        for (bits in 0 until 512) {
            fun bit(i: Int) = bits and (1 shl i) != 0
            val s = Switches(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6), bit(7), sample = bit(8))
            if (s.sample && s.gmail) continue   // sample data stores no mail, so Gmail never counts as connected there
            for ((what, mark) in marks) {
                val a = now(s).contains(mark); val b = wouldAdd(s).contains(mark)
                assertTrue("$what in neither list for $s", a || b)
                assertFalse("$what in both lists for $s", a && b)
            }
        }
    }

    @Test fun theSheetSaysWhatTheGoogleLibraryCanDoAndThatItsReportingIsCutOut() {
        val also = Privacy.also().joinToString("\n")
        assertTrue(also.contains("no analytics")); assertTrue(also.contains("store and send"))
        assertTrue("what the owner shares themselves is said", also.contains("you tap Share"))
    }

    /**
     * The on-device Gemini library (ML Kit) brings Google's usage reporting with it: events stored in a database on the phone and a job
     * that uploads them to firebaselogging.googleapis.com. The three components that make that possible are taken out of the merged
     * manifest. Without the first no backend is registered, so an event is dropped before it is stored; the other two are the only
     * callers of the uploader.
     */
    @Test fun theUsageReportingOfTheGoogleLibraryIsRemovedFromTheManifest() {
        val manifest = File("src/main/AndroidManifest.xml").readText().replace(Regex("\\s+"), " ")
        listOf(
            "<service android:name=\"com.google.android.datatransport.runtime.backends.TransportBackendDiscovery\" tools:node=\"remove\" />",
            "<service android:name=\"com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService\" tools:node=\"remove\" />",
            "<receiver android:name=\"com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver\" tools:node=\"remove\" />",
        ).forEach { assertTrue("not removed: $it", manifest.contains(it)) }
    }

    @Test fun webLogosStartOffOnANewInstallAndStayAsTheyWereOnAnOldOne() {
        assertFalse(Profile.firstWebLogos(existingInstall = false))
        assertTrue(Profile.firstWebLogos(existingInstall = true))
    }
}

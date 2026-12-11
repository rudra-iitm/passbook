package app.passbook.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Whether the "What leaves this phone" sheet lists Gmail as on. Regression: only stored mail counted, so with access given and no
 * email stored yet (the first fetch still going, or an inbox with no bank mail) the sheet said "Nothing. As it is set up now,
 * nothing leaves this phone." while Google was being asked for mail.
 */
class GmailInUseTest {
    private fun on(emails: Int = 0, otherAccounts: Int = 0, lastFetchAt: Long? = null, status: GmailStatus = GmailStatus.Idle, sample: Boolean = false) =
        GmailInUse.of(emails, otherAccounts, lastFetchAt, status, sample)

    @Test fun withNothingConnectedGmailIsOff() {
        assertFalse(on())
        // Asked for and not given: nothing was fetched and nothing will be.
        assertFalse(on(status = GmailStatus.Failed("Access was not granted.", "Gmail stays unread until you allow it.")))
    }

    @Test fun storedMailMeansItIsOn() { assertTrue(on(emails = 1)) }

    @Test fun theFirstFetchCountsWhileItIsStillGoing() {
        assertTrue("access was just given and Google is being asked", on(status = GmailStatus.Connecting))
        assertTrue(on(status = GmailStatus.Syncing(0, 0)))
        assertTrue(on(status = GmailStatus.Syncing(3, 40)))
    }

    @Test fun anInboxWithNoBankMailStillCounts() {
        assertTrue("the fetch has just ended with nothing found", on(status = GmailStatus.Done(0, 0)))
        assertTrue("on a later day: a fetch was completed, and the next sync asks Google again", on(lastFetchAt = 1_780_000_000_000L))
    }

    @Test fun aFurtherAccountCounts() { assertTrue(on(otherAccounts = 1)) }

    /** No mail is fetched while sample data is open, whatever the owner's own ledger is connected to ([Privacy.Switches.sample]). */
    @Test fun onSampleDataItIsNeverOn() {
        assertFalse(on(emails = 5, otherAccounts = 1, lastFetchAt = 1_780_000_000_000L, status = GmailStatus.Syncing(3, 40), sample = true))
    }

    @Test fun theSheetIsGivenThisAnswerAndNotTheCountOfStoredMail() {
        val text = File("src/main/java/app/passbook/ui/SettingsScreen.kt").readText()
        assertTrue(text.contains("Privacy.Switches(gmail = gmailOn,"))
        assertTrue(Regex("val gmailOn = GmailInUse\\.of\\(emails, [^\\n]*sample = host\\.demo\\)").containsMatchIn(text))
    }
}

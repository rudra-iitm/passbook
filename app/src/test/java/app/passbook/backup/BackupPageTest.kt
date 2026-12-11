package app.passbook.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Backup page is drawn by Compose and is not run here. These read its source for the few things that must stay true of it:
 * what it offers, in what order it asks, and what it never shows.
 */
class BackupPageTest {
    private val page = File("src/main/java/app/passbook/ui/BackupScreen.kt").readText()

    /** The way back from a restore is a row on the page, and nothing is put back until the owner has been asked and said yes. */
    @Test fun theWayBackIsARowThatAsksBeforeItDoesAnything() {
        assertTrue(page.contains("ListRow(\"Put back what was here before the restore\""))
        // The row says what is kept, in the words that are tested (BeforeRestoreTest), and only opens the question.
        assertTrue(page.contains("BeforeRestore.line(k, Dates.dayMonth(k.madeAt))"))
        assertTrue(page.contains("onClick = { if (!busy) { putBackError = null; askPutBack = true } }"))
        // The one place it is put back is the question's own button, which says what will be replaced first.
        assertEquals(1, Regex("BeforeRestore\\.putBack\\(app\\)").findAll(page).count())
        val asked = page.indexOf("if (askPutBack && keptNow != null)")
        val said = page.indexOf("BeforeRestore.question(keptNow, Dates.dayMonth(keptNow.madeAt))")
        val done = page.indexOf("BeforeRestore.putBack(app)")
        assertTrue(asked in 0 until said && said < done)
    }

    /** Putting back closes the databases under the running app exactly as a restore does, so both end in the same restart. */
    @Test fun puttingBackEndsInTheSameRestartAsARestore() {
        assertEquals("one way to restart", 1, Regex("getLaunchIntentForPackage").findAll(page).count())
        fun after(call: String) = page.substring(page.indexOf(call) + call.length).trimStart().lines().first().trim()
        assertEquals("restart()", after("BackupRunner.restore(app, uri, filePassword)"))
        assertEquals("restart()", after("BeforeRestore.putBack(app)"))
        // Each also restarts when the swap failed and the earlier data was put back: the databases are closed by then.
        assertEquals(2, Regex("catch \\(e: BackupRunner\\.RolledBack\\) \\{[^}]*restart\\(\\)", RegexOption.DOT_MATCHES_ALL).findAll(page).count())
    }

    /** Over sample data the page says why nothing is offered, and offers nothing: no backup, no restore, no way back. */
    @Test fun overSampleDataThePageSaysWhyAndOffersNothing() {
        val start = page.indexOf("if (app.demo) {", page.indexOf("Screen(c.toneNeutral"))
        val end = page.indexOf("return@Screen", start)
        assertTrue(start >= 0 && end > start)
        val shown = page.substring(start, end)
        assertTrue(shown.contains("what is open now is the sample"))
        assertTrue(shown.contains("nothing can be backed up, restored or put back here"))
        assertEquals("one thing is shown", 1, Regex("item\\(").findAll(shown).count())
        // Every other part of the page comes after the page has returned.
        for (key in listOf("save", "drive", "restore", "before", "note")) assertTrue(key, page.indexOf("item(key = \"$key\")") > end)
    }

    @Test fun theSheetTitleIsAHeadingAndTheDailySwitchIsTheSharedRow() {
        assertTrue(page.contains("Heading(\"Backups in Google Drive\")"))
        assertTrue(page.contains("ToggleRow(\"Back up every day\", driveAuto"))
        assertFalse("a switch built by hand", page.contains("material3.Switch("))
    }

    /** A backup of sample data is refused before the question is ever shown, and the page is not shown over sample data: the words for either were never seen. */
    @Test fun theRestoreQuestionSaysNothingThatCanNeverShow() {
        assertFalse(page.contains("made from demo data"))
        assertFalse(page.contains("this is the demo copy"))
        assertFalse(page.contains("m.demo"))
    }

    /** The restore question tells the owner the step can be taken back, and for how long. */
    @Test fun theRestoreQuestionSaysWhatIsKeptAndForHowLong() {
        assertTrue(page.contains("What is on the phone now is kept for \${BeforeRestore.KEEP_DAYS} days, and you can put it back from this page."))
    }

    @Test fun theWordsAreSetWithoutLongDashes() {
        assertFalse(page.contains('—'))
    }
}

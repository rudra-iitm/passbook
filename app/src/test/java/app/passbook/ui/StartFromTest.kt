package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * "Start from" on Sources: what is read while no day is chosen, said as the sync does it, and offered as one of the choices.
 * Regression: the row said "the last four months of mail" while the sheet offered 1, 3, 6 or 12 months with 3 already picked, so
 * the words named something that was not among the choices and Save changed it without saying so.
 */
class StartFromTest {
    private val today = LocalDate.of(2026, 3, 18)

    /** The numbers in the words are the sync's own defaults. If those change, this fails until the words follow. */
    @Test fun theWordsUseTheWindowsTheSyncUsesWhenNoDayIsChosen() {
        val gmail = File("src/main/java/app/passbook/gmail/Gmail.kt").readText()
        assertTrue(gmail.contains("suspend fun sync(token: String, dao: PassbookDao, days: Int = ${StartFrom.ALERT_DAYS}, max: Int = ${StartFrom.ALERT_MAX},"))
        // The constant the mail-reach note counts with is the same window (it and the default were once two numbers).
        assertEquals(StartFrom.ALERT_DAYS, app.passbook.gmail.Gmail.DAYS)
        assertTrue(gmail.contains("suspend fun statementMails(token: String, known: Set<String>, days: Int = ${StartFrom.STATEMENT_DAYS},"))
        // Holdings statements are looked for over a shorter window of their own, so the words name it too.
        assertTrue(gmail.contains("suspend fun holdingMails(token: String, known: Set<String>, days: Int = ${StartFrom.HOLDINGS_DAYS},"))
        assertTrue(gmail.contains("suspend fun linkedStatementMails(token: String, known: Set<String>, days: Int = ${StartFrom.STATEMENT_DAYS},"))
        // With no day chosen the sync calls both with their defaults.
        assertTrue(File("src/main/java/app/passbook/sync/Sync.kt").readText().contains("if (back == null) Gmail.sync(t, dao)"))
        assertTrue(File("src/main/java/app/passbook/statements/Statements.kt").readText().contains("if (days == null) Gmail.statementMails(token, known)"))
    }

    @Test fun notChosenSaysTheRealWindowAndAChosenDayIsShownAsItIs() {
        assertEquals("Not chosen: bank alerts from the last 120 days", StartFrom.value(null))
        assertEquals("1 Oct 2025", StartFrom.value("1 Oct 2025"))
        // Before Gmail is first connected nothing is in use yet: the day is asked for as part of connecting.
        assertEquals("Asked when you connect Gmail", StartFrom.value(null, connecting = true))
        val row = StartFrom.unchosen()
        assertFalse(row.contains("four months"))
        assertTrue(row.contains("last 120 days")); assertTrue(row.contains("400 emails")); assertTrue(row.contains("last 400 days"))
        // "Statements from the last 400 days" alone would be wrong for holdings statements, which are looked for over 200.
        assertTrue(row.contains("Bank statements from the last 400 days")); assertTrue(row.contains("holdings statements from the last 200"))
    }

    @Test fun whatIsInUseIsOneOfTheChoicesAndStaysPickedUntilAnotherIs() {
        // Connected long ago and never chose: the sheet opens on "Not chosen", so Save with nothing touched changes nothing.
        assertTrue(StartFrom.offersUnchosen(current = null, connecting = false))
        assertNull(StartFrom.first(current = null, connecting = false, today))
        // Connecting for the first time: a day is asked for, with the last three months picked to begin with.
        assertFalse(StartFrom.offersUnchosen(current = null, connecting = true))
        assertEquals(LocalDate.of(2026, 1, 1), StartFrom.first(current = null, connecting = true, today))
        // A day once chosen cannot be unchosen (the sync keeps no way back), so the row is not offered.
        val day = LocalDate.of(2025, 10, 1)
        assertFalse(StartFrom.offersUnchosen(current = day, connecting = false))
        assertEquals(day, StartFrom.first(current = day, connecting = false, today))
    }
}

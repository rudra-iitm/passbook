package app.passbook.sync

import app.passbook.ErrorLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailAccountsTest {
    @Test fun anAddressIsKeptTrimmedAndInLowerCase() {
        assertEquals("asha.rao@example.com", GmailAccounts.clean("  Asha.Rao@Example.com "))
    }

    @Test fun whatIsNotOneAddressIsRefused() {
        assertNull(GmailAccounts.clean(null)); assertNull(GmailAccounts.clean("asha")); assertNull(GmailAccounts.clean("a@b")); assertNull(GmailAccounts.clean("a@b.com, c@d.com")); assertNull(GmailAccounts.clean("a b@c.com"))
    }

    @Test fun aLogEntrySaysWhereAndWhatKindButNotTheMessage() {
        val e = IllegalStateException("payee Vikram Nair paid 4,500")
        val text = ErrorLog.entry(0, "Statement fetch stopped", e)
        assertTrue(text.contains("Statement fetch stopped")); assertTrue(text.contains("IllegalStateException"))
        assertFalse(text.contains("Vikram")); assertFalse(text.contains("4,500"))
        assertTrue(text.endsWith("\n"))
    }
}

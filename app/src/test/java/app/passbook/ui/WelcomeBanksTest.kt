package app.passbook.ui

import app.passbook.gmail.Institutions
import app.passbook.gmail.Readers
import app.passbook.statements.Statements
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The welcome page names only banks the code reads, and says which are read word for word, before Gmail access is asked for. */
class WelcomeBanksTest {
    @Test fun everyBankSaidToBeReadWordForWordHasItsOwnReader() {
        val senders = mapOf("HDFC Bank" to "alerts@hdfcbank.net", "Axis Bank" to "alerts@axisbank.com", "Canara Bank" to "alerts@canarabank.com", "Groww" to "noreply@groww.in")
        assertEquals(senders.keys, Institutions.exactly.toSet())
        senders.forEach { (bank, sender) -> assertEquals(bank, Institutions.of(sender)); assertTrue(bank, Readers.exact(sender)) }
    }

    @Test fun banksReadWithCareAreKnownButHaveNoReaderOfTheirOwn() {
        assertTrue("State Bank of India" in Institutions.generally)
        assertTrue("ICICI Bank" in Institutions.generally)
        assertFalse(Institutions.generally.any { it in Institutions.exactly })
        assertFalse(Readers.exact("alerts@icicibank.com"))
        assertFalse(Readers.exact("someone@example.com"))
    }

    @Test fun theSheetSaysWhichStatementsAreCheckedOnThePhoneAndWhatIsNotSeen() {
        val text = WelcomeBanks.lines().joinToString("\n")
        Statements.onPhoneBanks.forEach { assertTrue(it, text.contains(it)) }
        assertTrue(text.contains("Gemini key"))
        assertTrue(text.contains("SMS"))
        assertEquals("Read-only. Works best with HDFC Bank, Axis Bank, Canara Bank and Groww.", WelcomeBanks.line())
    }

    @Test fun listsReadAsASentence() {
        assertEquals("none yet", WelcomeBanks.listing(emptyList()))
        assertEquals("A", WelcomeBanks.listing(listOf("A")))
        assertEquals("A and B", WelcomeBanks.listing(listOf("A", "B")))
        assertEquals("A, B and C", WelcomeBanks.listing(listOf("A", "B", "C")))
    }
}

package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrivacyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun text(gemini: Boolean = false, statements: Boolean = false, drive: Boolean = false, logos: Boolean = false, askCloud: Boolean = false) =
        Privacy.destinations(gemini = gemini, statements = statements, drive = drive, logos = logos, askCloud = askCloud).joinToString("\n")

    @Test fun theListAlwaysNamesGmailFundPricesAndBankLinks() {
        val t = text()
        assertTrue(t.contains("Gmail")); assertTrue(t.contains("AMFI")); assertTrue(t.contains("bank's own website"))
        assertFalse(t.contains("Gemini")); assertFalse(t.contains("Drive")); assertFalse(t.contains("icon"))
    }

    @Test fun eachOptionalDestinationIsNamedOnlyWhenItIsInUse() {
        assertTrue(text(gemini = true).contains("bank alert emails"))
        assertFalse(text(gemini = true).contains("statement text"))
        assertTrue(text(gemini = true, statements = true).contains("statement text"))
        assertFalse("statements go nowhere without a key", text(statements = true).contains("Gemini"))
        assertTrue(text(drive = true).contains("Google Drive"))
        assertTrue(text(logos = true).contains("icon service"))
    }

    @Test fun questionsAreNamedOnlyWhenTheCloudSwitchIsOnWithAKey() {
        assertFalse(text(gemini = true).contains("your questions"))
        assertTrue(text(gemini = true, askCloud = true).contains("your questions"))
        assertFalse("nothing goes without a key", text(askCloud = true).contains("your questions"))
    }

    @Test fun webLogosStartOffOnANewInstallAndStayAsTheyWereOnAnOldOne() {
        assertFalse(Profile.firstWebLogos(existingInstall = false))
        assertTrue(Profile.firstWebLogos(existingInstall = true))
    }
}

package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The backup password is typed into a hidden field and kept on the phone, so it is never typed again until a restore on another
 * phone. Regression: it was typed once, so a slip of the finger locked every later backup with a password nobody knew.
 */
class NewPasswordTest {
    @Test fun itIsSavedOnlyWhenTypedTwiceAlike() {
        assertTrue(NewPassword.ok("correct horse", "correct horse"))
        assertFalse(NewPassword.ok("correct horse", "correct hose"))
        assertFalse(NewPassword.ok("correct horse", ""))
    }

    @Test fun itIsAtLeastEightCharacters() {
        assertFalse(NewPassword.ok("short", "short"))
        assertEquals("Use at least 8 characters.", NewPassword.problem("short", ""))
    }

    @Test fun whatIsWrongIsSaidOnlyOnceThereIsSomethingToSayItAbout() {
        assertNull(NewPassword.problem("", ""))
        // The second one is still being typed: nothing is wrong yet.
        assertNull(NewPassword.problem("correct horse", "correct"))
        assertEquals("The two do not match.", NewPassword.problem("correct horse", "correct hose!"))
        assertEquals("The two do not match.", NewPassword.problem("correct horse", "xorrect horse"))
        assertNull(NewPassword.problem("correct horse", "correct horse"))
    }

    @Test fun secretFieldsUseThePasswordKeyboardSoNothingTypedIsLearned() {
        val text = java.io.File("src/main/java/app/passbook/ui/Components.kt").readText()
        assertTrue(text.contains("if (secret) androidx.compose.ui.text.input.KeyboardType.Password"))
    }
}

package app.passbook.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the owner copies from Passbook is marked sensitive, so Android 13's copy preview and keyboards' clipboard suggestions do not
 * show it. Regression: copies went through Compose's plain clipboard and were shown to anything that previews the clipboard.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SensitiveCopyTest {
    @Test fun aCopyIsMarkedSensitive() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        copySensitive(context, "Reference", "412345678901")
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!
        assertEquals("412345678901", clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
    }

    @Test fun noScreenCopiesThroughThePlainClipboard() {
        val plain = java.io.File("src/main/java/app/passbook").walkTopDown().filter { it.extension == "kt" && it.readText().contains("LocalClipboardManager") }.map { it.name }.toList()
        assertFalse("still copying without the sensitive mark: $plain", plain.any { it != "AskScreen.kt" })
    }
}

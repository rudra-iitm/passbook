package app.passbook.ask

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Agreeing to full context while trying the sample ledger is agreeing for the sample ledger only: the consent is kept apart, as
 * routines, categories and payee aliases are, so the real ledger is never sent anywhere on a "yes" given to invented data. (The app
 * itself cannot start here, so whether this run is on sample data is passed in, as [AskSettings] works it out from the app.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SampleConsentTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    @After fun off() { AskSettings.setFullContext(context, false, sample = true); AskSettings.setFullContext(context, false, sample = false) }

    @Test fun fullContextAgreedOnSampleDataStaysOffForTheRealLedger() {
        AskSettings.setFullContext(context, true, now = 1_000L, sample = true)
        // The real ledger's consent is not given by it.
        AskSettings.loadFull(context, sample = false)
        assertFalse(AskSettings.fullContext.value)
        assertNull(AskSettings.fullContextAt.value)
        assertFalse(context.getSharedPreferences(AskSettings.fullPrefsName(sample = false), Context.MODE_PRIVATE).getBoolean("fullContext", false))
        // The sample ledger's own consent is read back as it was given.
        AskSettings.loadFull(context, sample = true)
        assertTrue(AskSettings.fullContext.value)
        assertEquals(1_000L, AskSettings.fullContextAt.value)
    }

    @Test fun turningItOffOnSampleDataLeavesTheRealLedgersChoiceAlone() {
        AskSettings.setFullContext(context, true, now = 2_000L, sample = false)
        AskSettings.setFullContext(context, false, sample = true)
        AskSettings.loadFull(context, sample = false)
        assertTrue(AskSettings.fullContext.value)
        assertEquals(2_000L, AskSettings.fullContextAt.value)
    }
}

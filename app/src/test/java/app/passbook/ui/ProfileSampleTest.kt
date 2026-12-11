package app.passbook.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.passbook.PassbookApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * What the owner types on Profile or switches on Settings while sample data is open belongs to the sample: it is kept in a file of
 * its own, never reaches the real profile, and is gone from the screen once sample data is left. Regression: a name saved while
 * looking around the sample was written into the real `passbook-profile` file, the one place sample data wrote to the owner's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ProfileSampleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The app object as Android builds it, on this test's own files; its onCreate is not run (see [SampleModeTest]). */
    private fun app() = PassbookApp().also {
        ReflectionHelpers.callInstanceMethod<Any?>(it, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context))
    }
    private fun real() = context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE)
    private fun sample() = context.getSharedPreferences("passbook-profile-sample", Context.MODE_PRIVATE)

    @After fun asNew() {
        real().edit().clear().commit(); sample().edit().clear().commit()
        Profile.load(context)
    }

    @Test fun aNameSavedOnSampleDataIsNotInTheRealFileAndIsGoneOnLeaving() {
        val app = app()
        Profile.load(app)
        assertTrue(app.useDemo())
        Profile.load(app)
        Profile.setName(app, "Asha Verma")
        assertEquals("Asha Verma", Profile.name.value)
        assertFalse("the real profile was written while sample data was open", real().contains("name"))
        assertEquals("Asha Verma", sample().getString("name", null))
        // Leaving sample data: the page is back on the owner's own profile, which has no name.
        assertFalse(app.useDemo(false))
        Profile.load(app)
        assertEquals("", Profile.name.value)
    }

    @Test fun theOwnersOwnNameIsNotShownOnSampleDataAndIsBackAfterIt() {
        val app = app()
        Profile.load(app)
        Profile.setName(app, "Meera Pillai")
        app.useDemo(); Profile.load(app)
        assertEquals("nothing of the owner's shows on the sample", "", Profile.name.value)
        Profile.setName(app, "Asha Verma")
        app.useDemo(false); Profile.load(app)
        assertEquals("Meera Pillai", Profile.name.value)
        assertEquals("Meera Pillai", real().getString("name", null))
    }

    /** The debug launch flag switches to sample data after the profile was loaded; the first page drawn puts the profile right. */
    @Test fun theProfileOnScreenFollowsTheLedgerThatIsOpen() {
        val app = app()
        Profile.load(app)
        Profile.setName(app, "Meera Pillai")
        app.useDemo()
        Profile.ensure(app)
        assertEquals("", Profile.name.value)
        app.useDemo(false)
        Profile.ensure(app)
        assertEquals("Meera Pillai", Profile.name.value)
    }

    @Test fun theNameSheetSaysTheNameGoesWithTheSample() {
        assertTrue(Profile.nameNote(sample = true).contains("gone when you leave it"))
        assertFalse(Profile.nameNote(sample = false).contains("sample", ignoreCase = true))
        assertEquals("passbook-profile-sample", Profile.ownFile(sample = true)); assertEquals("passbook-profile", Profile.ownFile(sample = false))
    }

    /** Starting on sample data does not decide, for the real ledger, whether logos come from the web. */
    @Test fun nothingIsWrittenToTheRealProfileByReadingItOnSampleData() {
        val app = app()
        app.useDemo()
        Profile.load(app)
        assertTrue(real().all.isEmpty())
    }

    @Test fun logosSwitchedOnOverSampleMerchantsStayOffForTheRealLedger() {
        val app = app()
        Profile.load(app)
        assertFalse(Profile.webLogos.value)
        app.useDemo(); Profile.load(app)
        // A yes given over invented merchants is not a yes to asking Google about real ones.
        Profile.setWebLogos(app, true)
        assertTrue(Profile.webLogos.value)
        assertFalse(real().getBoolean("webLogos", false))
        app.useDemo(false); Profile.load(app)
        assertFalse(Profile.webLogos.value)
    }

    @Test fun theLookAndTheLockAreThePhonesAndStayAsSetEitherWay() {
        val app = app()
        Profile.load(app)
        Profile.setTheme(app, "dark")
        app.useDemo(); Profile.load(app)
        assertEquals("dark", Profile.theme.value)
        Profile.setTheme(app, "light"); Profile.setLock(app, true)
        app.useDemo(false); Profile.load(app)
        assertEquals("light", Profile.theme.value)
        assertTrue("a lock set while sample data was open still guards the real ledger", Profile.lock.value)
    }
}

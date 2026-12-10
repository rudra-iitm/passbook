package app.passbook.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.passbook.PassbookApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * Sample data chosen by the launch flag (`--ez demo true`, debuggable builds only) is written down as the welcome page's button
 * writes it, so a process the system closes and starts again opens on sample data and not on the real, empty ledger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SampleModeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The app object as Android builds it, on this test's own files. Its onCreate (the sync, the schedules) is not run. */
    private fun app() = PassbookApp().also {
        ReflectionHelpers.callInstanceMethod<Any?>(it, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context))
    }

    /** What [PassbookApp.onCreate] reads on the next start of the process. */
    private fun writtenDown() = context.getSharedPreferences("passbook-app", Context.MODE_PRIVATE).getBoolean("demo", false)

    @Test fun sampleDataChosenByTheFlagIsWrittenDownForTheNextStart() {
        val app = app()
        assertEquals(false, app.demo); assertEquals(false, writtenDown())
        assertEquals(true, app.useDemo())
        assertEquals(true, app.demo)
        assertEquals(true, writtenDown())
    }

    @Test fun theFlagsOtherValueGoesBackToYourOwnDataAndWritesThatDownToo() {
        val app = app()
        app.useDemo()
        assertEquals(false, app.useDemo(false))
        assertEquals(false, app.demo)
        assertEquals(false, writtenDown())
    }

    @Test fun askingForTheDataAlreadyInUseWritesNothing() {
        // The flag absent or false on an app that is on its own data: the choice on disk is left exactly as it was.
        context.getSharedPreferences("passbook-app", Context.MODE_PRIVATE).edit().putBoolean("demo", true).commit()
        val app = app()                       // built, but onCreate not run: still on its own data in memory
        assertEquals(false, app.useDemo(false))
        assertEquals(true, writtenDown())
    }
}

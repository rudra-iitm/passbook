package app.passbook.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.passbook.PassbookApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // ---- the flag's branch of the first screen ----

    private val said = mutableListOf<String>()
    private fun flag(app: PassbookApp, asked: Boolean?, debuggable: Boolean = true) = app.demoFlag(asked, debuggable) { said += it }

    @Test fun theFlagIsFollowedWhileNoDatabaseIsOpen() {
        val app = app()
        assertEquals(PassbookApp.DemoFlag.InUse, flag(app, true))
        assertEquals(true, app.demo); assertEquals(true, writtenDown())
        assertEquals("sample data is really open, so its pretend sync states may be shown", true, app.pretendAllowed(true, debuggable = true))
        assertEquals(PassbookApp.DemoFlag.InUse, flag(app, false))
        assertEquals(false, app.demo); assertEquals(false, writtenDown())
        assertEquals(emptyList<String>(), said)
    }

    @Test fun aLaunchWithNoFlagChangesNothing() {
        val app = app()
        assertEquals(PassbookApp.DemoFlag.Ignored, flag(app, null))
        assertEquals(false, app.demo); assertEquals(false, writtenDown())
        assertEquals(false, app.pretendAllowed(null, debuggable = true))
        assertEquals(emptyList<String>(), said)
    }

    @Test fun askingForTheDataAlreadyInUseIsNoChangeAndNoRestart() {
        val app = app()
        app.db                                // your own ledger, open
        try {
            assertEquals(PassbookApp.DemoFlag.InUse, flag(app, false))
            assertEquals(false, writtenDown()); assertEquals(emptyList<String>(), said)
        } finally { app.db.close() }
    }

    // A sync worker, the widget or an earlier screen has the real ledger open. The flag used to be dropped without a word, and the
    // pretend sync states it came with were laid over the real ledger all the same.
    @Test fun onceYourOwnLedgerIsOpenTheFlagCannotSwapTheFilesAndAsksForARestart() {
        val app = app()
        app.db
        try {
            assertEquals("the guard: nothing changes under a running app", false, app.useDemo(true))
            assertEquals(PassbookApp.DemoFlag.Restart, flag(app, true))
            assertEquals(false, app.demo); assertEquals("passbook.db", app.ledgerFile)
            assertEquals("not written down by the refusal; the restart writes it", false, writtenDown())
            assertTrue(said.single(), said.single().contains("already open") && said.single().contains("Restarting on sample data"))
            assertEquals("no pretend states over the real ledger", false, app.pretendAllowed(true, debuggable = true))
        } finally { app.db.close() }
    }

    // `--ez demo false` is one of the two ways out of sample data. With the sample files open it did nothing until a force-stop.
    @Test fun leavingSampleDataByTheFlagRestartsOnceTheSampleFilesAreOpen() {
        val app = app()
        app.useDemo()
        app.db                                // the sample ledger, open
        try {
            assertEquals("passbook-demo.db", app.ledgerFile)
            assertEquals(PassbookApp.DemoFlag.Restart, flag(app, false))
            assertEquals(true, app.demo); assertEquals(true, writtenDown())
            assertTrue(said.single(), said.single().contains("Restarting on your own data"))
        } finally { app.db.close() }
    }

    // Any app on the phone can start Passbook with this flag. A build that ignores it used to say so in the activity log each
    // time, so another app could write there, as often as it liked, in a build the owner's own records are in.
    @Test fun aBuildThatIsNotDebuggableIgnoresTheFlagAndWritesNothingForIt() {
        val app = app()
        for (asked in listOf(true, false)) assertEquals(PassbookApp.DemoFlag.Ignored, flag(app, asked, debuggable = false))
        assertEquals(false, app.demo); assertEquals(false, writtenDown())
        assertEquals(false, app.pretendAllowed(true, debuggable = false))
        assertEquals("the flag was written about in a build that ignores it", emptyList<String>(), said)
    }
}

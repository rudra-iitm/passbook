package app.passbook.ui

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Looper
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.passbook.PassbookApp
import app.passbook.R
import app.passbook.data.Account
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The home-screen widget shows the owner's figures or none. Regression: it drew from whichever ledger was open, so with sample
 * data open the system's half-hourly redraw, a lock toggle or a budget save put the sample's spending and bank total on the home
 * screen as if they were the owner's, and nothing redrew it when sample data was left. Every name and amount is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WidgetSampleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = AppWidgetManager.getInstance(context)
    private val opened = mutableListOf<PassbookApp>()

    /** The app object as Android builds it, on this test's own files; its onCreate is not run (see [SampleModeTest]). */
    private fun app() = PassbookApp().also {
        ReflectionHelpers.callInstanceMethod<Any?>(it, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context))
    }
    /** A context as the widget is handed one: its application is the app object. */
    private fun within(app: PassbookApp): Context = object : android.content.ContextWrapper(context) { override fun getApplicationContext(): Context = app }

    /** One bank account with a balance in the ledger [app] has open, so a widget drawn from it shows a figure. */
    private fun bank(app: PassbookApp, name: String, balance: Long) {
        opened += app
        runBlocking { app.db.dao().insertAccounts(listOf(Account(1, name, "bank", "4821", balance, 0, "statement", 0))) }
    }

    /** A widget on the home screen, showing [figure] as one drawn earlier would. */
    private fun placed(figure: String = "₹12,000"): Int {
        val id = shadowOf(manager).createWidget(PassbookWidget::class.java, R.layout.widget)
        manager.updateAppWidget(id, RemoteViews(context.packageName, R.layout.widget).apply { setTextViewText(R.id.widget_figure, figure) })
        return id
    }
    private fun text(id: Int, view: Int) = shadowOf(manager).getViewFor(id).findViewById<TextView>(view).text.toString()
    private fun all(id: Int) = listOf(R.id.widget_label, R.id.widget_figure, R.id.widget_line).joinToString(" ") { text(id, it) }
    /** Waits for a redraw that reads the ledger: it is done off the main thread. */
    private fun redrawn(id: Int, from: String = "₹12,000"): Boolean {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (text(id, R.id.widget_figure) != from) return true
            Thread.sleep(20)
        }
        return false
    }

    @After fun asNew() {
        opened.forEach { runCatching { it.db.close() } }
        listOf("passbook.db", "passbook-demo.db").forEach { context.deleteDatabase(it) }
        listOf("passbook-app", "passbook-profile").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        Profile.load(context)
    }

    @Test fun withSampleDataOpenARedrawShowsNoFigure() {
        val app = app(); app.useDemo(); bank(app, "Kaveri Bank Savings", 5_00_000_00)
        val id = placed()
        PassbookWidget.refresh(within(app))
        assertTrue("the widget was not redrawn", redrawn(id))
        assertEquals(WidgetText.sample.figure, text(id, R.id.widget_figure))
        assertEquals("Sample data", text(id, R.id.widget_figure))
        assertFalse("a figure from the sample ledger is on the home screen: " + all(id), all(id).any(Char::isDigit))
    }

    @Test fun withTheAppLockOnItSaysLockedOnSampleDataToo() {
        val app = app(); app.useDemo()
        context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE).edit().putBoolean("lock", true).commit()
        val id = placed()
        PassbookWidget.refresh(within(app))
        assertEquals(WidgetText.locked.figure, text(id, R.id.widget_figure))
    }

    @Test fun withTheOwnersLedgerOpenItShowsTheirFiguresAsBefore() {
        val app = app(); bank(app, "Kaveri Bank Savings", 5_00_000_00)
        val id = placed()
        PassbookWidget.refresh(within(app))
        assertTrue("the widget was not redrawn", redrawn(id))
        assertEquals("Spent this month", text(id, R.id.widget_label))
        assertTrue(all(id), text(id, R.id.widget_line).startsWith("In bank") && text(id, R.id.widget_line).contains("5,00,000"))
    }

    @Test fun onEnteringSampleDataTheOwnersFiguresComeOffTheHomeScreenAtOnce() {
        val app = app()
        val id = placed()
        // As the app does just before it restarts on the sample files: the ledger still open is the owner's.
        PassbookWidget.switching(within(app), toSample = true)
        assertEquals("Sample data", text(id, R.id.widget_figure))
        assertFalse(all(id), all(id).any(Char::isDigit))
    }

    @Test fun onLeavingSampleDataTheNextStartDrawsTheOwnersFigures() {
        val sample = app(); sample.useDemo()
        val id = placed("Sample data")
        // Leaving: the ledger open here is the sample, so the owner's figures cannot be read. The start that follows draws them.
        PassbookWidget.switching(within(sample), toSample = false)
        assertEquals("nothing is drawn from the sample ledger on the way out", "Sample data", text(id, R.id.widget_figure))
        context.getSharedPreferences("passbook-app", Context.MODE_PRIVATE).edit().putBoolean("demo", false).commit()
        val own = app(); bank(own, "Kaveri Bank Savings", 5_00_000_00)
        PassbookWidget.afterSwitch(within(own))
        assertTrue("the widget still says sample data after it was left", redrawn(id, from = "Sample data"))
        assertEquals("Spent this month", text(id, R.id.widget_label))
        assertTrue(all(id), text(id, R.id.widget_line).contains("5,00,000"))
    }

    @Test fun aStartThatFollowsNoSwitchRedrawsNothing() {
        val app = app()
        val id = placed()
        PassbookWidget.afterSwitch(within(app))
        shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(200); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("₹12,000", text(id, R.id.widget_figure))
    }

    @Test fun sampleWordsCarryNoFigure() {
        val s = WidgetText.sample
        assertEquals("Passbook", s.label); assertEquals("Sample data", s.figure); assertEquals("Your own figures are not shown", s.line)
        assertFalse((s.label + s.figure + s.line).any(Char::isDigit))
        assertEquals("the lock comes first: it says nothing about which data is open", WidgetText.locked, WidgetText.withheld(locked = true, sample = true))
        assertEquals(WidgetText.sample, WidgetText.withheld(locked = false, sample = true))
        assertEquals("the owner's ledger, unlocked, is read", null, WidgetText.withheld(locked = false, sample = false))
    }

    /** The two places the data is switched, and the start that follows a switch, each tell the widget. */
    @Test fun theWidgetIsToldWhereverTheDataIsSwitched() {
        val text = java.io.File("src/main/java/app/passbook/MainActivity.kt").readText()
        fun body(of: String): String { val start = text.indexOf(of); assertTrue(of, start >= 0); return text.substring(start, text.indexOf("\n    }\n", start)) }
        val restart = body("fun restartWithDemo(")
        assertTrue("a restart into or out of sample data leaves the widget as it was", restart.contains("PassbookWidget.switching(this, on)"))
        assertTrue("the widget is told after the app has ended", restart.indexOf("PassbookWidget.switching(this, on)") < restart.indexOf("Runtime.getRuntime().exit(0)"))
        assertTrue("the start after a switch does not redraw the widget", body("override fun onCreate() {").contains("PassbookWidget.afterSwitch(this)"))
        assertTrue("the launch flag's switch leaves the widget as it was", body("fun useDemo(").contains("PassbookWidget.refresh(this)"))
    }
}

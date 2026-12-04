package app.passbook.ui

import android.appwidget.AppWidgetManager
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.passbook.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The home-screen widget never shows a figure while the app lock is on, and stops showing one the moment the lock is turned on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WidgetLockTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    @After fun off() { Profile.setLock(context, false) }

    @Test fun lockedItShowsTheAppNameAndHowToOpenIt() {
        val s = WidgetText.of(true, 1_200_000, null, 5_000_000, LocalDate.of(2026, 4, 21))
        assertEquals("Passbook", s.label)
        assertEquals("Locked", s.figure); assertEquals("Open Passbook to see your figures", s.line)
        assertEquals(s, WidgetText.locked)
        assertFalse((s.label + s.figure + s.line).any(Char::isDigit))
    }

    @Test fun turningTheLockOnRedrawsAPlacedWidgetAtOnce() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidget(PassbookWidget::class.java, R.layout.widget)
        // As a widget drawn before the lock: a figure on the home screen.
        manager.updateAppWidget(id, android.widget.RemoteViews(context.packageName, R.layout.widget).apply { setTextViewText(R.id.widget_figure, "₹12,000") })
        Profile.setLock(context, true)
        val shown = shadowOf(manager).getViewFor(id)
        assertEquals("Locked", shown.findViewById<TextView>(R.id.widget_figure).text.toString())
        assertEquals("Passbook", shown.findViewById<TextView>(R.id.widget_label).text.toString())
    }

    /** Regression: "Delete all my data" ended the app without redrawing the widget, so the deleted figures stayed on the home screen. */
    @Test fun afterEverythingIsDeletedThePlacedWidgetShowsNoFigure() {
        val manager = AppWidgetManager.getInstance(context)
        val id = shadowOf(manager).createWidget(PassbookWidget::class.java, R.layout.widget)
        manager.updateAppWidget(id, android.widget.RemoteViews(context.packageName, R.layout.widget).apply { setTextViewText(R.id.widget_figure, "₹12,000") })
        PassbookWidget.blank(context)
        val shown = shadowOf(manager).getViewFor(id)
        val all = listOf(R.id.widget_label, R.id.widget_figure, R.id.widget_line).joinToString(" ") { shown.findViewById<TextView>(it).text.toString() }
        assertEquals(WidgetText.empty.figure, shown.findViewById<TextView>(R.id.widget_figure).text.toString())
        assertFalse(all, all.any(Char::isDigit))
    }

    @Test fun wipeBlanksTheWidgetBeforeTheAppRestarts() {
        val text = java.io.File("src/main/java/app/passbook/ui/Wipe.kt").readText()
        val blank = text.indexOf("PassbookWidget.blank(app)")
        assertFalse("Wipe does not blank the widget", blank < 0)
        assertFalse("the widget is blanked after the restart", blank > text.indexOf("Runtime.getRuntime().exit(0)"))
    }
}

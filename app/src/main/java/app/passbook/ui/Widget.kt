package app.passbook.ui

import app.passbook.data.Categories
import app.passbook.data.rolledSpend
import android.app.PendingIntent
import app.passbook.data.MoneyTime
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.passbook.MainActivity
import app.passbook.PassbookApp
import app.passbook.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/** What the home-screen widget says, worked out apart from Android so it is tested. */
object WidgetText {
    data class Shown(val label: String, val figure: String, val line: String)
    /** With the app lock on: the app's name and how to see the figures, and no figure at all. */
    val locked = Shown("Passbook", "Locked", "Open Passbook to see your figures")
    /** After "Delete all my data": nothing is left to show, and the figures drawn before must not stay on the home screen. */
    val empty = Shown("Passbook", "No data", "Open Passbook to start")
    /**
     * With sample data open: no figure. The sample's are nobody's, and a home screen does not say whose figures it shows. The
     * owner's own cannot be read while the sample's files are the ones open; they are drawn again once sample data is left.
     */
    val sample = Shown("Passbook", "Sample data", "Your own figures are not shown")

    /**
     * What is drawn in place of figures, decided before any ledger is read; null when the owner's figures may be shown. The lock
     * comes first: it is the phone's, whichever data is open ([Profile]).
     */
    fun withheld(locked: Boolean, sample: Boolean): Shown? = when { locked -> WidgetText.locked; sample -> WidgetText.sample; else -> null }

    /**
     * With a monthly limit: what is left of it and what that is per day. Without one: what has been spent this month.
     * [bankMinor] is the bank balances known, as Home's "In bank" reads ([NetWorthShown]), or null when none is. With the app lock on, no figure is shown at all:
     * a home screen is seen by anyone who picks the phone up.
     */
    fun of(locked: Boolean, spentMinor: Long, limitMinor: Long?, bankMinor: Long?, today: LocalDate): Shown {
        if (locked) return WidgetText.locked
        val bank = bankMinor?.let { "In bank " + Money.plain(it) }
        if (limitMinor == null) return Shown("Spent this month", Money.plain(spentMinor), bank ?: "No bank balance known yet")
        val p = Budgets.pace(spentMinor, limitMinor, today)
        return if (p.left >= 0) Shown("Left this month", Money.plain(p.left), Money.plain(p.perDay) + " a day" + (bank?.let { " · $it" } ?: ""))
        else Shown("Over this month's limit by", Money.plain(-p.left), Money.plain(spentMinor) + " spent of " + Money.plain(limitMinor))
    }
}

/**
 * The home-screen widget: one figure and a line beneath, from the owner's ledger on the phone. It is redrawn after every sync,
 * when a budget changes, when sample data is entered or left, and about every half hour by the system. Tapping it opens the app.
 *
 * It never draws from the sample ledger ([WidgetText.sample]). It used to draw from whichever ledger was open, so any redraw
 * while sample data was open put the sample's spending and bank total on the home screen as if they were the owner's.
 */
class PassbookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { draw(context, manager, ids) } catch (e: Exception) { android.util.Log.w("Passbook", "Widget not drawn: ${e.javaClass.simpleName}") } finally { pending.finish() }
        }
    }

    companion object {
        /** The app's own file, where the choice between sample data and the owner's is written down ([PassbookApp.restartWithDemo]). */
        private const val APP_PREFS = "passbook-app"
        private const val REDRAW = "widgetRedraw"

        /** The lock, read straight from the phone's file ([Profile]) with no page open. */
        private fun locked(context: Context): Boolean = context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE).getBoolean("lock", false)
        /** The app object: asked directly when it is the context, since its own applicationContext is not itself until Android has finished creating it. */
        private fun host(context: Context): PassbookApp? = (context as? PassbookApp) ?: (context.applicationContext as? PassbookApp)

        /** Asks every placed widget to redraw. Safe to call when none is placed. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PassbookWidget::class.java))
            if (ids.isEmpty()) return
            // Locked, or with sample data open, the figures come off the home screen now, on this thread: no ledger is read for it.
            WidgetText.withheld(locked(context), host(context)?.demo == true)?.let { show(context, manager, ids, it); return }
            CoroutineScope(Dispatchers.IO).launch { try { draw(context, manager, ids) } catch (e: Exception) { android.util.Log.w("Passbook", "Widget not drawn: ${e.javaClass.simpleName}") } }
        }

        /** Draws [WidgetText.empty] on every placed widget now, on this thread, reading nothing. Used once everything is deleted. */
        fun blank(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PassbookWidget::class.java))
            if (ids.isNotEmpty()) show(context, manager, ids, WidgetText.empty)
        }

        /**
         * The data in use is about to change, which takes a restart ([PassbookApp.restartWithDemo]); called just before it.
         * Entering sample data, the owner's figures come off the home screen now, on this thread. Leaving it, the owner's figures
         * cannot be read here, where the files open are the sample's, so a note is left for the start that follows ([afterSwitch]).
         * Without this the widget kept what it last drew until something else happened to redraw it.
         */
        fun switching(context: Context, toSample: Boolean) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PassbookWidget::class.java))
            if (ids.isEmpty()) return
            if (toSample) show(context, manager, ids, if (locked(context)) WidgetText.locked else WidgetText.sample)
            else context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE).edit().putBoolean(REDRAW, true).commit()
        }

        /**
         * As the app starts: redraws the widget once if the run before left sample data ([switching]). On any other start it reads
         * one value from a file the start has already read, and does nothing.
         */
        fun afterSwitch(context: Context) {
            val prefs = context.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(REDRAW, false)) return
            prefs.edit().remove(REDRAW).apply()
            refresh(context)
        }

        private suspend fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = host(context) ?: context.applicationContext as PassbookApp
            Profile.load(context)
            // Decided before the ledger is read, so a failure reading it can never leave figures on a locked phone's home screen,
            // and the sample ledger is never read for the home screen at all.
            WidgetText.withheld(Profile.lock.value, app.demo)?.let { show(context, manager, ids, it); return }
            BudgetStore.load(context)
            val month = Dates.monthKey(Dates.currentMonth())
            // Spending as Home sums it, each subcategory inside its parent ([app.passbook.data.Categories.rollUp]).
            val spent = app.db.homeDao().rolledSpend(listOf(month), kotlinx.coroutines.flow.flowOf(Categories.load(context))).first()
            val banks = app.db.dao().accounts().first().filter { it.kind == "bank" }.mapNotNull { it.balanceMinor }
            show(context, manager, ids, WidgetText.of(Profile.lock.value, spent, BudgetStore.limits.value[BudgetStore.TOTAL], banks.takeIf { it.isNotEmpty() }?.let { NetWorthShown.of(bankParts = it).bankMinor }, MoneyTime.today()))
        }

        private fun show(context: Context, manager: AppWidgetManager, ids: IntArray, shown: WidgetText.Shown) {
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.widget_label, shown.label); setTextViewText(R.id.widget_figure, shown.figure); setTextViewText(R.id.widget_line, shown.line)
                setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            ids.forEach { manager.updateAppWidget(it, views) }
        }
    }
}

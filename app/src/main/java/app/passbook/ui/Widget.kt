package app.passbook.ui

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

    /**
     * With a monthly limit: what is left of it and what that is per day. Without one: what has been spent this month.
     * [bankMinor] is the sum of the bank balances known, or null when none is. With the app lock on, no figure is shown at all:
     * a home screen is seen by anyone who picks the phone up.
     */
    fun of(locked: Boolean, spentMinor: Long, limitMinor: Long?, bankMinor: Long?, today: LocalDate): Shown {
        if (locked) return Shown("Passbook", "Locked", "Open the app to see your figures.")
        val bank = bankMinor?.let { "In bank " + Money.plain(it) }
        if (limitMinor == null) return Shown("Spent this month", Money.plain(spentMinor), bank ?: "No bank balance known yet")
        val p = Budgets.pace(spentMinor, limitMinor, today)
        return if (p.left >= 0) Shown("Left this month", Money.plain(p.left), Money.plain(p.perDay) + " a day" + (bank?.let { " · $it" } ?: ""))
        else Shown("Over this month's limit by", Money.plain(-p.left), Money.plain(spentMinor) + " spent of " + Money.plain(limitMinor))
    }
}

/**
 * The home-screen widget: one figure and a line beneath, from the ledger on the phone. It is redrawn after every sync, when a
 * budget changes, and about every half hour by the system. Tapping it opens the app.
 */
class PassbookWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { draw(context, manager, ids) } catch (e: Exception) { android.util.Log.w("Passbook", "Widget not drawn: ${e.javaClass.simpleName}") } finally { pending.finish() }
        }
    }

    companion object {
        /** Asks every placed widget to redraw. Safe to call when none is placed. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, PassbookWidget::class.java))
            if (ids.isEmpty()) return
            CoroutineScope(Dispatchers.IO).launch { try { draw(context, manager, ids) } catch (e: Exception) { android.util.Log.w("Passbook", "Widget not drawn: ${e.javaClass.simpleName}") } }
        }

        private suspend fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val app = context.applicationContext as PassbookApp
            Profile.load(context); BudgetStore.load(context)
            val month = Dates.monthKey(Dates.currentMonth())
            val spent = app.db.homeDao().spend(listOf(month)).first()
            val banks = app.db.dao().accounts().first().filter { it.kind == "bank" }.mapNotNull { it.balanceMinor }
            val shown = WidgetText.of(Profile.lock.value, spent, BudgetStore.limits.value[BudgetStore.TOTAL], banks.takeIf { it.isNotEmpty() }?.sum(), MoneyTime.today())
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.widget_label, shown.label); setTextViewText(R.id.widget_figure, shown.figure); setTextViewText(R.id.widget_line, shown.line)
                setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            ids.forEach { manager.updateAppWidget(it, views) }
        }
    }
}

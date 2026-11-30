package app.passbook.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.passbook.MainActivity
import app.passbook.R
import app.passbook.data.Recurring
import app.passbook.data.TxnRow
import app.passbook.ui.BudgetStore
import app.passbook.ui.Money
import java.time.LocalDate
import java.time.ZoneId

/**
 * What is worth interrupting the owner for, decided apart from Android so it is tested. Each notice has a [key] that is the same
 * every time the same thing is noticed, so nothing is said twice.
 */
object Notices {
    data class Notice(val key: String, val title: String, val text: String)

    const val LARGE_MINOR = 1_000_000L   // a payment of ₹10,000 or more

    fun decide(rows: List<TxnRow>, sinceMs: Long, spentThisMonthMinor: Long, limitMinor: Long?, month: String, lastGoodSyncAt: Long?, failing: Boolean, now: Long, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Notice> = buildList {
        // Large payments read since the last time notices were worked out. Transfers between the owner's own accounts are not news.
        rows.filter { it.postedAt > sinceMs && it.amountMinor <= -LARGE_MINOR && it.categoryKind != "transfer" && it.categorySource != "transfer" }.take(3).forEach {
            add(Notice("large|${it.id}", "${Money.plain(-it.amountMinor)} paid" + (it.payee?.let { p -> " to $p" } ?: ""), "From ${it.accountName} ··${it.masked}."))
        }
        if (limitMinor != null && limitMinor > 0) {
            if (spentThisMonthMinor > limitMinor) add(Notice("budget-over|$month", "Over this month's limit", "${Money.plain(spentThisMonthMinor)} spent against a limit of ${Money.plain(limitMinor)}."))
            else if (spentThisMonthMinor * 10 >= limitMinor * 8) add(Notice("budget-80|$month", "Most of this month's limit is used", "${Money.plain(limitMinor - spentThisMonthMinor)} left of ${Money.plain(limitMinor)}."))
        }
        Recurring.find(rows, outgoing = true, today = today, zone = zone).filter { it.nextDue == today.plusDays(1) }.take(3).forEach {
            add(Notice("due|${it.key}|${it.nextDue}", "${it.name} is usually paid tomorrow", "About ${Money.plain(it.typicalMinor)}, going by earlier payments."))
        }
        if (failing && lastGoodSyncAt != null && now - lastGoodSyncAt > 3 * 86_400_000L) add(Notice("sync|${today}", "Bank mail has not been read for ${(now - lastGoodSyncAt) / 86_400_000L} days", "Open Passbook to see why the sync is failing."))
    }

    private const val PREFS = "passbook-notices"
    private const val CHANNEL = "passbook"

    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)
    fun setEnabled(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply() }
    fun allowed(context: Context): Boolean = android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Works out what is new since the last call and shows it. Does nothing unless the owner switched notices on and Android allows them. */
    fun post(context: Context, rows: List<TxnRow>, spentThisMonthMinor: Long, month: String, lastGoodSyncAt: Long?, failing: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // The first run only notes the time: a newly connected ledger is months of old payments, none of them news.
        val since = prefs.getLong("since", 0L)
        prefs.edit().putLong("since", now).apply()
        if (since == 0L || !enabled(context) || !allowed(context)) return
        val said = prefs.getStringSet("said", emptySet()).orEmpty()
        val fresh = decide(rows, since, spentThisMonthMinor, BudgetStore.limits.value[BudgetStore.TOTAL], month, lastGoodSyncAt, failing, now, LocalDate.now()).filter { it.key !in said }
        if (fresh.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Passbook", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Large payments, budgets, payments due and sync problems" })
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fresh.forEach { n ->
            manager.notify(n.key.hashCode(), android.app.Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle(n.title).setContentText(n.text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(n.text)).setContentIntent(open).setAutoCancel(true).build())
        }
        // Only the newest few hundred keys are kept; older ones can no longer recur.
        prefs.edit().putStringSet("said", (said + fresh.map { it.key }).toList().takeLast(400).toSet()).apply()
    }
}

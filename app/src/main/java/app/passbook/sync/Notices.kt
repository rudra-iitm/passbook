package app.passbook.sync

import app.passbook.data.MoneyTime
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

    fun decide(rows: List<TxnRow>, sinceMs: Long, spentThisMonthMinor: Long, limitMinor: Long?, month: String, lastGoodSyncAt: Long?, failing: Boolean, now: Long, today: LocalDate, zone: ZoneId = MoneyTime.zone,
        /** Bills, card bills and instalments not yet paid, on the days they fall ([app.passbook.bills.DueCalendar.ahead]). */
        due: List<app.passbook.bills.DueCalendar.Entry> = emptyList()): List<Notice> = buildList {
        // A tracked bill is said three days ahead, again on its day, and once more the day after if no payment for it was read.
        due.filter { !it.paid }.forEach { e ->
            val on = app.passbook.bills.BillWords.date(e.day, today)
            when (java.time.temporal.ChronoUnit.DAYS.between(today, e.day)) {
                3L -> add(Notice("bill|${e.name}|${e.day}|soon", "${e.name} is due in 3 days", "${app.passbook.bills.Detector.rupees(e.amountMinor)} on $on."))
                0L -> add(Notice("bill|${e.name}|${e.day}|today", "${e.name} is due today", "${app.passbook.bills.Detector.rupees(e.amountMinor)}."))
                -1L -> if (e.late) add(Notice("bill|${e.name}|${e.day}|late", "${e.name} was due yesterday", "No payment of about ${app.passbook.bills.Detector.rupees(e.amountMinor)} has been read yet."))
            }
        }
        // Large payments read since the last time notices were worked out. Transfers between the owner's own accounts are not news.
        rows.filter { it.postedAt > sinceMs && it.amountMinor <= -LARGE_MINOR && it.categoryKind != "transfer" && it.categorySource != "transfer" }.take(3).forEach {
            add(Notice("large|${it.id}", "${Money.plain(-it.amountMinor)} paid" + (it.payee?.let { p -> " to $p" } ?: ""), "From ${it.accountName} ··${it.masked}."))
        }
        if (limitMinor != null && limitMinor > 0) {
            if (spentThisMonthMinor > limitMinor) add(Notice("budget-over|$month", "Over this month's limit", "${Money.plain(spentThisMonthMinor)} spent against a limit of ${Money.plain(limitMinor)}."))
            else if (spentThisMonthMinor * 10 >= limitMinor * 8) add(Notice("budget-80|$month", "Most of this month's limit is used", "${Money.plain(limitMinor - spentThisMonthMinor)} left of ${Money.plain(limitMinor)}."))
        }
        // Only a payment with a named rhythm has a day it is usually paid; an irregular one is never announced as due.
        Recurring.find(rows, outgoing = true, today = today, zone = zone).filter { it.cadence != null && it.nextDue == today.plusDays(1) }.take(3).forEach {
            add(Notice("due|${it.key}|${it.nextDue}", "${it.name} is usually paid tomorrow", "About ${Money.plain(it.typicalMinor)}, going by earlier payments."))
        }
        if (failing && lastGoodSyncAt != null && now - lastGoodSyncAt > 3 * 86_400_000L) add(Notice("sync|${today}", "Bank mail has not been read for ${(now - lastGoodSyncAt) / 86_400_000L} days", "Open Passbook to see why the sync is failing."))
    }

    /**
     * What a notice may say on the lock screen, where anyone holding the phone can read it: only what kind of thing happened,
     * never an amount, a payee or an account. The detail is in the app.
     */
    fun publicVersion(n: Notice): Notice = when (n.key.substringBefore('|')) {
        "large" -> Notice(n.key, "New payment", "Open Passbook to see it.")
        "budget-over", "budget-80" -> Notice(n.key, "About this month's budget", "Open Passbook to see it.")
        "due" -> Notice(n.key, "A payment is due tomorrow", "Open Passbook to see it.")
        "bill" -> Notice(n.key, "A payment is due", "Open Passbook to see it.")
        "sync" -> Notice(n.key, "Bank mail is not being read", "Open Passbook to see why.")
        else -> Notice(n.key, "Passbook", "Open Passbook to see it.")
    }

    /** With the app lock on, the detail stays behind the lock even on an unlocked phone: the notice shows only what kind of thing happened. */
    fun shown(n: Notice, appLocked: Boolean): Notice = if (appLocked) publicVersion(n) else n

    private const val PREFS = "passbook-notices"
    private const val CHANNEL = "passbook"

    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)
    fun setEnabled(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply() }
    fun allowed(context: Context): Boolean = android.os.Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Works out what is new since the last call and shows it. Does nothing unless the owner switched notices on and Android allows them. */
    fun post(context: Context, rows: List<TxnRow>, spentThisMonthMinor: Long, month: String, lastGoodSyncAt: Long?, failing: Boolean, due: List<app.passbook.bills.DueCalendar.Entry> = emptyList()) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // The first run only notes the time: a newly connected ledger is months of old payments, none of them news.
        val since = prefs.getLong("since", 0L)
        prefs.edit().putLong("since", now).apply()
        if (since == 0L || !enabled(context) || !allowed(context)) return
        val said = prefs.getStringSet("said", emptySet()).orEmpty()
        val fresh = decide(rows, since, spentThisMonthMinor, BudgetStore.limits.value[BudgetStore.TOTAL], month, lastGoodSyncAt, failing, now, MoneyTime.today(), due = due).filter { it.key !in said }
        if (fresh.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Passbook", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Large payments, budgets, bills and payments due, and sync problems" })
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // Read from disk rather than memory: this often runs in a background sync before any screen has loaded the profile.
        val locked = context.getSharedPreferences("passbook-profile", Context.MODE_PRIVATE).getBoolean("lock", false)
        fresh.forEach { notice ->
            fun build(n: Notice) = android.app.Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle(n.title).setContentText(n.text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(n.text)).setContentIntent(open).setAutoCancel(true)
            // Private always: the lock screen shows the public version, whatever the phone's own setting for showing notice contents.
            val n = shown(notice, locked)
            manager.notify(notice.key.hashCode(), build(n).setVisibility(android.app.Notification.VISIBILITY_PRIVATE).setPublicVersion(build(publicVersion(notice)).build()).build())
        }
        // Only the newest few hundred keys are kept; older ones can no longer recur.
        prefs.edit().putStringSet("said", (said + fresh.map { it.key }).toList().takeLast(400).toSet()).apply()
    }
}

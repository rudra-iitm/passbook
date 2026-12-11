package app.passbook.prices

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.passbook.PassbookApp
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * The daily price job. It runs by itself once a day, late in the Indian evening when AMFI's file for the day is out (11 pm) and
 * BSE's long since is, whether or not the app is opened or a sync runs. A phone that was off at that hour catches up when the
 * app is next opened ([catchUp]). A run that could not reach a source is tried again a few times, further apart each time.
 */
object PriceWork {
    private const val DAILY = "passbook-prices-daily"
    private const val NOW = "passbook-prices-now"
    const val RUN_HOUR = 23
    const val RUN_MINUTE = 35
    /** A day's prices are expected once this much of its evening has passed, Indian time. */
    private const val EXPECTED_FROM_MINUTE = 23 * 60 + 30
    /** Opening the app does not check again within this long of the last check, however old the newest price: on a holiday there is nothing newer. */
    const val RECHECK_HOURS = 3L
    /** Tries per run, the first included. After the last, tomorrow's run is the next. */
    const val MAX_ATTEMPTS = 4

    enum class Next { DONE, RETRY }

    /** How long from [now] until the next 11:35 pm in India, wherever the phone is. */
    fun initialDelayMs(now: ZonedDateTime): Long {
        val india = now.withZoneSameInstant(Bse.IST)
        var at = india.toLocalDate().atTime(RUN_HOUR, RUN_MINUTE).atZone(Bse.IST)
        if (!at.isAfter(india)) at = at.plusDays(1)
        return Duration.between(india, at).toMillis()
    }

    /** The newest day a price can be for by [now]: the last weekday whose evening has passed. Market holidays are not known here. */
    fun expectedDay(now: ZonedDateTime): LocalDate {
        val india = now.withZoneSameInstant(Bse.IST)
        var day = if (india.hour * 60 + india.minute >= EXPECTED_FROM_MINUTE) india.toLocalDate() else india.toLocalDate().minusDays(1)
        while (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) day = day.minusDays(1)
        return day
    }

    /** Whether opening the app should fetch prices: a day was missed ([newest] is behind), and no check was made in the last few hours. */
    fun due(newest: LocalDate?, checkedAt: Long?, now: ZonedDateTime): Boolean {
        if (checkedAt != null && now.toInstant().toEpochMilli() - checkedAt < RECHECK_HOURS * 3_600_000L) return false
        return newest == null || newest.isBefore(expectedDay(now))
    }

    /** Only a source that could not be reached is worth another try; a holiday or a holding no source lists is not. */
    fun next(outcome: DailyPrices.Outcome, attempt: Int): Next = if (outcome.retry && attempt < MAX_ATTEMPTS - 1) Next.RETRY else Next.DONE

    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Queues the daily run with the system, once; one already queued is kept, so its time of day does not drift with each launch. */
    fun schedule(context: Context, now: ZonedDateTime = ZonedDateTime.now(Bse.IST)) {
        val request = PeriodicWorkRequestBuilder<PriceWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(initialDelayMs(now), TimeUnit.MILLISECONDS).setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Called when the app is opened: one run now, if the stored prices are a day or more behind. */
    fun catchUp(context: Context, now: ZonedDateTime = ZonedDateTime.now(Bse.IST)) {
        val s = DailyPrices.read(context)
        if (!due(s.oldestDay, s.checkedAt, now)) return
        val request = OneTimeWorkRequestBuilder<PriceWorker>().setConstraints(online).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
    }
}

/** One run of [DailyPrices] for what statements list, and of [Prices] for funds known only from purchase emails. */
class PriceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val host = applicationContext as PassbookApp
        var outcome = DailyPrices.refresh(host, host.statements.dao())
        val byName = Prices.refresh(host.db.priceDao())
        if (byName is RefreshResult.Failed) outcome = outcome.copy(error = outcome.error ?: byName.error, retry = true)
        // With today's prices in, today's line of net worth is written (or written again).
        app.passbook.ui.NetWorthLog.take(host)
        if (outcome.error != null) app.passbook.ErrorLog.note("Daily prices", note = outcome.error)
        return if (PriceWork.next(outcome, runAttemptCount) == PriceWork.Next.RETRY) Result.retry() else Result.success()
    }
}

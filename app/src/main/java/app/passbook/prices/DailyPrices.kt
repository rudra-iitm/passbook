package app.passbook.prices

import android.content.Context
import app.passbook.statements.StatementDao
import app.passbook.statements.source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Brings the price of everything a holdings statement lists up to date, once a day and with nobody asking: a mutual fund gets
 * AMFI's latest NAV, and what AMFI does not list (shares, mostly) gets BSE's last closing price. Both are free public files read
 * whole on the phone; neither needs a key, and neither is told what is held.
 *
 * A price is only ever replaced by a newer reading. A source that cannot be reached, a day with no file and a holding no
 * source lists all leave what is stored as it was, and what happened is written down ([Status]) so the screen can say which day
 * the prices are for instead of implying they are today's.
 */
object DailyPrices {
    internal const val PREFS = "passbook-prices"

    /** How a run ended. [funds] and [shares] are the holdings that now have a price from AMFI and from BSE; [unpriced] have none. */
    data class Outcome(val funds: Int, val shares: Int, val unpriced: Int, val error: String?, val retry: Boolean)

    /**
     * What is known about the prices on screen. [okAt] is the last run in which every source asked answered; [checkedAt] the last
     * run of any kind. [fundsDay] and [sharesDay] are the newest day a stored price is for, from each source.
     */
    data class Status(val checkedAt: Long? = null, val okAt: Long? = null, val fundsDay: LocalDate? = null, val sharesDay: LocalDate? = null, val error: String? = null) {
        /** The older of the two days: what "are the prices behind?" is asked of. */
        val oldestDay: LocalDate? get() = listOfNotNull(fundsDay, sharesDay).minOrNull()
    }

    private val lock = Mutex()
    private val _status = MutableStateFlow(Status())
    /** The stored status, for the screen. Filled by [load] and after every run. */
    val status: StateFlow<Status> = _status

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun day(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun read(context: Context): Status {
        val p = prefs(context)
        return Status(p.getLong("checkedAt", 0L).takeIf { it > 0 }, p.getLong("okAt", 0L).takeIf { it > 0 }, day(p.getString("fundsDay", null)), day(p.getString("sharesDay", null)), p.getString("error", null))
    }

    fun load(context: Context) { _status.value = read(context) }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val MOMENT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM, h:mm", Locale.ENGLISH)

    /** One line for the Investments page: when prices were last brought up to date and the day each kind is for. Never "live". */
    fun line(s: Status, zone: ZoneId = Bse.IST): String {
        if (s.checkedAt == null) return "Prices have not been checked yet"
        val head = if (s.error != null) "Last price check failed (${s.error})" else (s.okAt ?: s.checkedAt).let { Instant.ofEpochMilli(it).atZone(zone) }.let { "Prices updated ${it.format(MOMENT)} ${if (it.hour < 12) "am" else "pm"}" }
        return listOfNotNull(head, s.fundsDay?.let { "funds as of ${it.format(DAY)}" }, s.sharesDay?.let { "shares at the close of ${it.format(DAY)}" }).joinToString(" · ")
    }

    private fun describe(e: Exception, source: String): String = when (e) {
        is Amfi.BadFile, is Bse.BadFile -> e.message ?: "The $source file could not be read"
        is SocketTimeoutException -> "$source took too long to answer"
        is IOException -> "No connection to $source"
        else -> "$source prices could not be read (${e.javaClass.simpleName})"
    }

    private val traded = Regex("(?i)\\b(?:etf|exchange\\s+traded|bees)\\b")
    private val fundOfFunds = Regex("(?i)\\b(?:fof|fund\\s+of\\s+funds?)\\b")
    /**
     * Whether a scheme AMFI lists trades on an exchange (an ETF), going by its name. Such a fund is bought and sold at its market
     * price, like a share, so BSE's closing price values it when BSE has one. A fund of funds that invests in an ETF does not trade.
     */
    fun exchangeTraded(name: String?): Boolean = name != null && traded.containsMatchIn(name) && !fundOfFunds.containsMatchIn(name)

    /**
     * One run. Safe to call from several places at once (the daily job, a sync, opening the app): they take turns, and a turn that
     * finds nothing newer to fetch fetches nothing. Never throws, except for cancellation.
     *
     * @param names is handed the proper name of each holding a source names; a name already in [knownNames] is not replaced by BSE's.
     */
    suspend fun run(
        dao: StatementDao, context: Context, amfi: PriceProvider, bse: PriceProvider, now: ZonedDateTime,
        names: (Map<String, String>) -> Unit = {}, knownNames: Set<String> = emptySet(),
    ): Outcome = lock.withLock {
        val held = dao.latestHoldingsNow()
        if (held.isEmpty()) return@withLock Outcome(0, 0, 0, null, false)
        val p = prefs(context)
        val isins = held.map { it.isin }.toSet()
        val errors = ArrayList<String>()
        var retry = false

        // Funds. Once AMFI has been asked about everything held, it is asked only whether its file changed since.
        // A new statement's lines start without a price, so the file is read whole again for anything it priced before.
        val amfiFound = p.getStringSet("amfiFound", emptySet()).orEmpty()
        val stamp = p.getString("amfiStamp", null).takeIf { p.getStringSet("amfiAsked", emptySet()).orEmpty().containsAll(isins) && held.none { it.navText == null && it.isin in amfiFound } }
        try {
            when (val feed = amfi.quotes(isins, now, stamp)) {
                is Feed.Got -> {
                    // An ETF that BSE has priced stays at that closing price: AMFI's NAV for it is not written over it.
                    val atClose = held.filter { it.navSource == Quote.BSE }.map { it.isin }.toSet()
                    feed.quotes.values.filterNot { it.isin in atClose && exchangeTraded(it.name) }.forEach { dao.setPrice(it.isin, it.price, it.day.toString(), Quote.AMFI) }
                    names(feed.quotes.values.mapNotNull { q -> q.name?.let { q.isin to it } }.toMap())
                    p.edit().putStringSet("amfiEtfs", feed.quotes.values.filter { exchangeTraded(it.name) }.map { it.isin }.toSet()).putStringSet("amfiAsked", isins).putStringSet("amfiFound", feed.quotes.keys).putString("amfiStamp", feed.stamp).apply()
                }
                Feed.Unchanged -> {}
                is Feed.NoFile -> errors += feed.why
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { errors += describe(e, "AMFI"); retry = true }

        // Shares, ETFs and anything else AMFI does not price: BSE's last close. Not asked for at all when only funds are held, nor when
        // the newest file BSE can have by now has already been read for these holdings.
        val etfs = p.getStringSet("amfiEtfs", emptySet()).orEmpty()
        val others = dao.latestHoldingsNow().filter { it.source != Quote.AMFI || it.isin in etfs }
        val wanted = others.map { it.isin }.toSet()
        if (wanted.isNotEmpty()) {
            val newest = Bse.days(now).first()
            val read = day(p.getString("bseDay", null))
            val bseFound = p.getStringSet("bseFound", emptySet()).orEmpty()
            val upToDate = read != null && !read.isBefore(newest) && p.getStringSet("bseAsked", emptySet()).orEmpty().containsAll(wanted) && others.none { it.navText == null && it.isin in bseFound }
            if (!upToDate) try {
                when (val feed = bse.quotes(wanted, now, null)) {
                    is Feed.Got -> {
                        feed.quotes.values.forEach { dao.setPrice(it.isin, it.price, it.day.toString(), Quote.BSE) }
                        names(feed.quotes.values.filter { it.isin !in knownNames }.mapNotNull { q -> q.name?.let { q.isin to app.passbook.statements.HoldingNames.tidy(it) } }.toMap())
                        val fileDay = feed.day ?: feed.quotes.values.maxOfOrNull { it.day }
                        if (fileDay != null) p.edit().putString("bseDay", fileDay.toString()).putStringSet("bseAsked", wanted).putStringSet("bseFound", feed.quotes.keys).apply()
                    }
                    Feed.Unchanged -> {}
                    is Feed.NoFile -> errors += feed.why
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { errors += describe(e, "BSE"); retry = true }
        }

        val after = dao.latestHoldingsNow()
        val at = now.toInstant().toEpochMilli()
        val error = errors.joinToString("; ").ifEmpty { null }
        val status = Status(
            checkedAt = at, okAt = if (error == null) at else p.getLong("okAt", 0L).takeIf { it > 0 },
            fundsDay = after.filter { it.source == Quote.AMFI }.mapNotNull { day(it.navDate) }.maxOrNull(),
            sharesDay = after.filter { it.source == Quote.BSE }.mapNotNull { day(it.navDate) }.maxOrNull(), error = error,
        )
        p.edit().putLong("checkedAt", at).putLong("okAt", status.okAt ?: 0L).putString("fundsDay", status.fundsDay?.toString())
            .putString("sharesDay", status.sharesDay?.toString()).putString("error", error).apply()
        _status.value = status
        Outcome(after.count { it.navText != null && it.source == Quote.AMFI }, after.count { it.navText != null && it.source == Quote.BSE }, after.count { it.navText == null }, error, retry)
    }

    /** A run against the real sources, at the present moment. Sample data is made up, ISINs and all, and is not priced. */
    suspend fun refresh(context: Context, dao: StatementDao): Outcome = if ((context.applicationContext as? app.passbook.PassbookApp)?.demo == true) Outcome(0, 0, 0, null, false) else run(
        dao, context, Amfi.Provider(), Bse.Provider(), ZonedDateTime.now(Bse.IST),
        names = { app.passbook.statements.HoldingNames.put(context, it) }, knownNames = app.passbook.statements.HoldingNames.names.value.keys,
    )
}

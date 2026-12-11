package app.passbook.prices

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.coroutineContext

/**
 * BSE's end-of-day file ("bhavcopy"): the closing price of every share and ETF that traded on BSE that day. Free, no key, one
 * file per trading day, published in the evening. Prices are Indian rupees per share.
 *
 * Layout seen on 10 Dec 2026 (comma separated, one heading line):
 *   TradDt,BizDt,Sgmt,Src,FinInstrmTp,FinInstrmId,ISIN,TckrSymb,SctySrs,…,FinInstrmNm,OpnPric,HghPric,LwPric,ClsPric,LastPric,…
 *   2026-12-10,2026-12-10,CM,BSE,STK,500001,INE…,TICK,A,,,,,SOME COMPANY LIMITED,100.00,110.00,95.00,104.70,…
 * Columns are found by their headings. For a day with no file (a weekend, a market holiday, or today before the file is out)
 * BSE answers 200 with its home page rather than "not found", so a file is known by its heading line, not by the status.
 */
object Bse {
    /** The real file has over four thousand lines. Far fewer means a cut-off download. */
    const val MIN_ROWS = 500
    /** How many trading days back a file is looked for, which covers a run of market holidays. */
    const val LOOK_BACK = 5
    /** BSE publishes on a best-efforts basis after 4:45 pm; today's file is not asked for before this hour, Indian time. */
    const val OUT_BY_HOUR = 17
    val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    class BadFile(message: String) : IOException(message)

    private val STAMP: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE

    fun url(day: LocalDate): String = "https://www.bseindia.com/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_${day.format(STAMP)}_F_0000.CSV"

    /** The days a file may exist for, newest first: weekdays only, starting today once today's file can be out. */
    fun days(now: ZonedDateTime): List<LocalDate> {
        val india = now.withZoneSameInstant(IST)
        var day = if (india.hour >= OUT_BY_HOUR) india.toLocalDate() else india.toLocalDate().minusDays(1)
        val out = ArrayList<LocalDate>(LOOK_BACK)
        while (out.size < LOOK_BACK) {
            if (day.dayOfWeek != DayOfWeek.SATURDAY && day.dayOfWeek != DayOfWeek.SUNDAY) out += day
            day = day.minusDays(1)
        }
        return out
    }

    /**
     * The closing price, trading day and company name for each of [isins] in one day's file. Null when [lines] is not such a file
     * at all (the page BSE sends for a day without one). A share with no positive close gets no price. A file with its heading
     * but too few lines was cut short and is refused ([BadFile]), so half a day's prices are never taken for the whole.
     */
    fun parse(lines: Sequence<String>, isins: Set<String>): Map<String, Quote>? {
        val found = HashMap<String, Quote>()
        var head: List<String>? = null
        var isin = -1; var close = -1; var date = -1; var name = -1
        var rows = 0
        for (raw in lines) {
            val line = raw.trim().removePrefix("﻿")
            if (line.isEmpty()) continue
            if (head == null) {
                val h = line.split(',').map { it.trim() }
                isin = h.indexOf("ISIN"); close = h.indexOf("ClsPric"); date = h.indexOf("TradDt"); name = h.indexOf("FinInstrmNm")
                if (isin < 0 || close < 0 || date < 0) return null
                head = h; continue
            }
            val f = line.split(',')
            if (f.size != head.size) continue
            rows++
            val id = f[isin].trim()
            if (id !in isins) continue
            val price = f[close].trim()
            if ((price.toBigDecimalOrNull() ?: continue).signum() <= 0) continue
            val day = runCatching { LocalDate.parse(f[date].trim()) }.getOrNull() ?: continue
            found[id] = Quote(id, price, day, Quote.BSE, if (name >= 0) f[name].trim().takeIf { it.length >= 3 } else null)
        }
        if (head == null) return null
        if (rows < MIN_ROWS) throw BadFile("BSE file looked incomplete ($rows lines)")
        return found
    }

    /**
     * The newest file there is among [days], asked for one day at a time, newest first: a holiday is stepped over to the last day
     * that traded. [open] gives a day's prices, or null when BSE has no file for that day.
     */
    suspend fun latest(isins: Set<String>, days: List<LocalDate>, open: suspend (LocalDate) -> Map<String, Quote>?): Feed {
        for (day in days) open(day)?.let { return Feed.Got(it, day = day) }
        return Feed.NoFile("BSE has published no file for the last ${days.size} trading days")
    }

    class Provider(private val address: (LocalDate) -> String = ::url) : PriceProvider {
        override val source: String get() = Quote.BSE
        override suspend fun quotes(isins: Set<String>, now: ZonedDateTime, stamp: String?): Feed = latest(isins, days(now)) { day -> fetch(address(day), isins) }

        private suspend fun fetch(url: String, isins: Set<String>): Map<String, Quote>? = withContext(Dispatchers.IO) {
            val ctx = coroutineContext
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "passbook-android")
                conn.setRequestProperty("Accept", "text/csv,text/plain")
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND) return@withContext null
                if (code != 200) throw BadFile("BSE answered with HTTP $code")
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    var n = 0
                    parse(reader.lineSequence().onEach { if (++n % 500 == 0) ctx.ensureActive() }, isins)
                }
            } finally {
                conn.disconnect()
            }
        }
    }
}

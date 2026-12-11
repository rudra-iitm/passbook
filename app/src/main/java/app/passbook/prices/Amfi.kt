package app.passbook.prices

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * AMFI's daily NAV file: every Indian mutual fund scheme, free, no key, published by the industry body.
 * NAVs are in Indian rupees per unit.
 *
 * Layout seen on 14 Nov 2026 (semicolon separated, CRLF, UTF-8, blank and heading lines in between):
 *   Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date
 *   145724;INF…;-;Some Arbitrage Fund;Direct Plan;Growth Option;16.5026;13-Nov-2026
 * The older layout had six columns, with plan and option inside the scheme name. Columns are found by
 * their header names, so both are read.
 */
object Amfi {
    const val URL_TEXT = "https://portal.amfiindia.com/spages/NAVAll.txt"
    /** The real file has over ten thousand schemes. Far fewer means an error page or a cut-off download. */
    const val MIN_ROWS = 1000

    class BadFile(message: String) : IOException(message)

    data class Scan(val rows: Int, val outcomes: Map<String, Matcher.Outcome>)

    private val DATE: DateTimeFormatter = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("d-MMM-uuuu").toFormatter(Locale.ENGLISH)

    /** "13-Nov-2026" -> 2026-11-13, or null. */
    fun parseDate(text: String): LocalDate? = try { LocalDate.parse(text.trim(), DATE) } catch (e: Exception) { null }

    private data class Columns(val code: Int, val name: Int, val plan: Int, val option: Int, val nav: Int, val date: Int, val count: Int, val isins: List<Int> = emptyList())

    private fun columns(header: String): Columns? {
        val h = header.split(';').map { it.trim().lowercase() }
        val code = h.indexOf("scheme code"); val name = h.indexOf("scheme name")
        val nav = h.indexOf("net asset value"); val date = h.indexOf("date")
        if (code < 0 || name < 0 || nav < 0 || date < 0) return null
        return Columns(code, name, h.indexOf("plan"), h.indexOf("option"), nav, date, h.size, h.indices.filter { h[it].startsWith("isin") })
    }

    /**
     * The same file read by ISIN, for holdings a statement lists with one: the latest NAV, its date and the scheme's own name for
     * each of [isins] the file has, in either ISIN column. Only those lines are kept. A row without a positive NAV or a readable
     * date is no price, and a file that is not AMFI's, or was cut short, is refused whole ([BadFile]).
     */
    fun quotes(lines: Sequence<String>, isins: Set<String>): Map<String, Quote> {
        val found = HashMap<String, Quote>()
        var cols: Columns? = null
        var rows = 0
        for (raw in lines) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.indexOf(';') < 0) continue
            val c = cols
            if (c == null) { cols = columns(line) ?: throw BadFile("AMFI file was not in the expected format"); continue }
            val f = line.split(';')
            if (f.size != c.count) continue
            val nav = f[c.nav].trim()
            if ((nav.toBigDecimalOrNull() ?: continue).signum() <= 0) continue
            val date = parseDate(f[c.date]) ?: continue
            rows++
            for (i in c.isins) { val isin = f[i].trim(); if (isin in isins) found[isin] = Quote(isin, nav, date, Quote.AMFI, f[c.name].trim().takeIf { it.length >= 3 }) }
        }
        if (cols == null) throw BadFile("AMFI file was not in the expected format")
        if (rows < MIN_ROWS) throw BadFile("AMFI file looked incomplete ($rows schemes)")
        return found
    }

    /**
     * Reads the file line by line and keeps only rows that could be one of [held]; nothing else is retained.
     * Rows without a positive NAV or a readable date are ignored, so "N.A." can never become a price.
     */
    fun scan(lines: Sequence<String>, held: Collection<String>): Scan {
        val described = held.associateWith { Matcher.describe(it) }
        val kept = held.associateWith { ArrayList<Pair<Matcher.Candidate, Double>>() }
        var cols: Columns? = null
        var rows = 0
        for (raw in lines) {
            val line = raw.trim().removePrefix("\uFEFF")
            if (line.indexOf(';') < 0) continue
            val c = cols
            if (c == null) { cols = columns(line) ?: throw BadFile("AMFI file was not in the expected format"); continue }
            val f = line.split(';')
            if (f.size != c.count) continue
            val nav = f[c.nav].trim()
            val navValue = nav.toBigDecimalOrNull() ?: continue
            if (navValue.signum() <= 0) continue
            val date = parseDate(f[c.date]) ?: continue
            rows++
            val cand = Matcher.Candidate(
                code = f[c.code].trim(), name = f[c.name].trim(),
                planText = if (c.plan >= 0) f[c.plan].trim() else "", optionText = if (c.option >= 0) f[c.option].trim() else "",
                nav = nav, navDate = date.toString(),
            )
            val d = Matcher.describe(cand)
            for ((scheme, h) in described) {
                val s = Matcher.score(h, d)
                if (s > 0.0) kept.getValue(scheme).add(cand to s)
            }
        }
        if (cols == null) throw BadFile("AMFI file was not in the expected format")
        if (rows < MIN_ROWS) throw BadFile("AMFI file looked incomplete ($rows schemes)")
        return Scan(rows, kept.mapValues { Matcher.decide(it.value) })
    }

    /** Downloads and scans in one pass on the IO dispatcher. Throws IOException with a plain message on any failure. */
    suspend fun fetch(held: Collection<String>, url: String = URL_TEXT): Scan = withContext(Dispatchers.IO) {
        val ctx = coroutineContext
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "passbook-android")
            conn.setRequestProperty("Accept", "text/plain")
            val code = conn.responseCode
            if (code != 200) throw BadFile("AMFI answered with HTTP $code")
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader: BufferedReader ->
                var n = 0
                scan(reader.lineSequence().onEach { if (++n % 500 == 0) ctx.ensureActive() }, held)
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * AMFI's file over the network. The server says when the file last changed; handing that back ([PriceProvider.quotes]' `stamp`)
     * lets it answer "unchanged" instead of sending a megabyte and a half again.
     */
    class Provider(private val url: String = URL_TEXT) : PriceProvider {
        override val source: String get() = Quote.AMFI
        override suspend fun quotes(isins: Set<String>, now: java.time.ZonedDateTime, stamp: String?): Feed = withContext(Dispatchers.IO) {
            val ctx = coroutineContext
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "passbook-android")
                conn.setRequestProperty("Accept", "text/plain")
                if (stamp != null) conn.setRequestProperty("If-Modified-Since", stamp)
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return@withContext Feed.Unchanged
                if (code != 200) throw BadFile("AMFI answered with HTTP $code")
                val changed = conn.getHeaderField("Last-Modified")
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader: BufferedReader ->
                    var n = 0
                    Feed.Got(quotes(reader.lineSequence().onEach { if (++n % 500 == 0) ctx.ensureActive() }, isins), changed)
                }
            } finally {
                conn.disconnect()
            }
        }
    }
}

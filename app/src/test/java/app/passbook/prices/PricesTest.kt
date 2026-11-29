package app.passbook.prices

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger

/** File parsing and the refresh rules. Fund names and numbers are made up. */
class PricesTest {
    private class FakeDao(var held: List<String>) : PriceDao {
        val rows = LinkedHashMap<String, FundPrice>()
        override fun prices(): Flow<List<FundPrice>> = emptyFlow()
        override suspend fun pricesNow(): List<FundPrice> = rows.values.toList()
        override suspend fun heldSchemes(): List<String> = held
        override suspend fun upsert(items: List<FundPrice>) { items.forEach { rows[it.scheme] = it } }
    }

    private val held = "Zenith Flexi Cap Fund Direct Growth"
    private val other = "Zenith Imaginary Fund Direct Growth"

    private fun filler(n: Int, cols: Int) = (1..n).map { i -> if (cols == 8) "9$i;INF000;-;Filler Fund $i;Regular Plan;Growth;10.$i;13-Nov-2026" else "9$i;INF000;-;Filler Fund $i - Regular Plan - Growth;10.$i;13-Nov-2026" }

    private fun file8(nav: String = "94.8149", date: String = "13-Nov-2026") = listOf(
        "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date\r", " \r",
        "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)\r", " \r", "Zenith Mutual Fund\r", " \r",
        "1001;INF000A01011;-;Zenith Flexi Cap Fund;Direct Plan;Growth;$nav;$date\r",
        "1002;INF000A01029;-;Zenith Flexi Cap Fund;Regular Plan;Growth;88.1000;$date\r",
        "1003;INF000A01037;INF000A01045;Zenith Flexi Cap Fund;Direct Plan;IDCW;N.A.;$date\r",
    ) + filler(Amfi.MIN_ROWS, 8)

    private fun scan(lines: List<String>, vararg schemes: String) = Amfi.scan(lines.asSequence(), schemes.toList())

    @Test fun readsTheCurrentEightColumnLayout() {
        val m = scan(file8(), held, other)
        val hit = m.outcomes.getValue(held) as Matcher.Outcome.Matched
        assertEquals("1001", hit.candidate.code); assertEquals("94.8149", hit.candidate.nav); assertEquals("2026-11-13", hit.candidate.navDate)
        assertEquals("Zenith Flexi Cap Fund - Direct Plan - Growth", hit.candidate.label)
        assertEquals(Matcher.Outcome.None, m.outcomes.getValue(other))
        assertEquals(Amfi.MIN_ROWS + 2, m.rows)   // the N.A. row is not a price
    }

    @Test fun readsTheOlderSixColumnLayout() {
        val lines = listOf("Scheme Code;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date", "",
            "1001;INF000A01011;-;Zenith Flexi Cap Fund - Direct Plan - Growth Option;94.8149;13-Nov-2026",
            "1002;INF000A01029;-;Zenith Flexi Cap Fund - Regular Plan - Growth Option;88.1000;13-Nov-2026") + filler(Amfi.MIN_ROWS, 6)
        assertEquals("1001", (scan(lines, held).outcomes.getValue(held) as Matcher.Outcome.Matched).candidate.code)
    }

    @Test fun datesAreReadAsDayMonthNameYear() {
        assertEquals("2026-11-13", Amfi.parseDate("13-Nov-2026").toString())
        assertEquals("2018-07-02", Amfi.parseDate(" 02-JUL-2018 ").toString())
        assertNull(Amfi.parseDate("2026-11-13")); assertNull(Amfi.parseDate(""))
    }

    @Test(expected = Amfi.BadFile::class) fun anErrorPageIsNotAPriceFile() { scan(listOf("<html><body>Service unavailable; try later</body></html>"), held) }
    @Test(expected = Amfi.BadFile::class) fun aCutOffFileIsRejected() { scan(file8().take(40), held) }

    @Test fun successStoresThePriceAndUnmatchedStoresNone() = runBlocking {
        val dao = FakeDao(listOf(held, other))
        val r = Prices.refresh(dao, force = true, now = { 1_000L }, fetch = { scan(file8(), *it.toTypedArray()) })
        assertEquals(RefreshResult.Updated(1, 1, 1_000L), r)
        assertEquals(FundPrice(held, "1001", "Zenith Flexi Cap Fund - Direct Plan - Growth", "94.8149", "2026-11-13", 1_000L, FundPrice.OK, 1_000L, null), dao.rows[held])
        assertEquals(FundPrice(other, null, null, null, null, null, FundPrice.UNMATCHED, 1_000L, null), dao.rows[other])
    }

    @Test fun aFailedFetchKeepsTheLastPriceAndRecordsTheAttemptSeparately() = runBlocking {
        val dao = FakeDao(listOf(held))
        Prices.refresh(dao, force = true, now = { 1_000L }, fetch = { scan(file8(), *it.toTypedArray()) })
        val r = Prices.refresh(dao, force = true, now = { 9_000L }, fetch = { throw UnknownHostException("portal") })
        assertEquals(RefreshResult.Failed("No connection to AMFI", 9_000L), r)
        val row = dao.rows.getValue(held)
        assertEquals("94.8149", row.navText); assertEquals("2026-11-13", row.navDate); assertEquals(1_000L, row.fetchedAt)
        assertEquals(9_000L, row.lastAttemptAt); assertEquals("No connection to AMFI", row.lastError)
        // A bad file is a failure too, not "unmatched".
        val bad = Prices.refresh(dao, force = true, now = { 9_500L }, fetch = { scan(listOf("oops;no"), *it.toTypedArray()) })
        assertTrue(bad is RefreshResult.Failed); assertEquals("94.8149", dao.rows.getValue(held).navText)
        // The next good fetch clears the error and moves the price on.
        Prices.refresh(dao, force = true, now = { 10_000L }, fetch = { scan(file8("95.0000", "14-Nov-2026"), *it.toTypedArray()) })
        assertEquals(FundPrice(held, "1001", "Zenith Flexi Cap Fund - Direct Plan - Growth", "95.0000", "2026-11-14", 10_000L, FundPrice.OK, 10_000L, null), dao.rows[held])
    }

    @Test fun aSchemeThatDropsOutOfTheFileKeepsItsLastPrice() = runBlocking {
        val dao = FakeDao(listOf(held))
        Prices.refresh(dao, force = true, now = { 1_000L }, fetch = { scan(file8(), *it.toTypedArray()) })
        Prices.refresh(dao, force = true, now = { 2_000L }, fetch = { scan(file8().filterNot { l -> l.startsWith("1001;") }, *it.toTypedArray()) })
        val row = dao.rows.getValue(held)
        assertEquals("94.8149", row.navText); assertEquals(1_000L, row.fetchedAt); assertEquals(Prices.NOT_FOUND, row.lastError)
    }

    @Test fun recentChecksAreSkippedUnlessForcedAndFailuresAreRetried() = runBlocking {
        val dao = FakeDao(listOf(held)); val calls = AtomicInteger()
        var clock = 1_000L
        val ok: suspend (Collection<String>) -> Amfi.Scan = { calls.incrementAndGet(); scan(file8(), *it.toTypedArray()) }
        Prices.refresh(dao, now = { clock }, fetch = ok)
        clock += Prices.FRESH_MS - 1
        assertEquals(RefreshResult.Skipped("Checked recently"), Prices.refresh(dao, now = { clock }, fetch = ok))
        assertEquals(1, calls.get())
        clock += 2
        assertTrue(Prices.refresh(dao, now = { clock }, fetch = ok) is RefreshResult.Updated); assertEquals(2, calls.get())
        clock += 10
        assertTrue(Prices.refresh(dao, force = true, now = { clock }, fetch = ok) is RefreshResult.Updated); assertEquals(3, calls.get())
        clock += 10
        Prices.refresh(dao, force = true, now = { clock }, fetch = { calls.incrementAndGet(); throw UnknownHostException() })
        clock += 10
        assertTrue(Prices.refresh(dao, now = { clock }, fetch = ok) is RefreshResult.Updated); assertEquals(5, calls.get())
        // A newly held scheme has never been checked, so the window does not apply.
        dao.held = listOf(held, other); clock += 10
        assertTrue(Prices.refresh(dao, now = { clock }, fetch = ok) is RefreshResult.Updated); assertEquals(6, calls.get())
        dao.held = emptyList()
        assertEquals(RefreshResult.Skipped("No funds held"), Prices.refresh(dao, now = { clock }, fetch = ok))
    }

    @Test fun concurrentCallsDownloadOnce() = runBlocking {
        val dao = FakeDao(listOf(held)); val calls = AtomicInteger(); val running = AtomicInteger(); val overlap = AtomicInteger()
        val slow: suspend (Collection<String>) -> Amfi.Scan = {
            calls.incrementAndGet(); if (running.incrementAndGet() > 1) overlap.incrementAndGet()
            delay(50); running.decrementAndGet(); scan(file8(), *it.toTypedArray())
        }
        val results = (1..6).map { i -> async(kotlinx.coroutines.Dispatchers.Default) { Prices.refresh(dao, force = i % 2 == 0, fetch = slow) } }.awaitAll()
        assertEquals(1, calls.get()); assertEquals(0, overlap.get())
        assertEquals(1, results.count { it is RefreshResult.Updated }); assertEquals(5, results.count { it is RefreshResult.Skipped })
        assertTrue(Prices.state.value is RefreshState.Finished)
    }

    /**
     * Real check, run only when pointed at files outside the project:
     *   PASSBOOK_AMFI_FILE = a saved copy of NAVAll.txt, or "live" to download it now with the app's own fetch code
     *   PASSBOOK_SCHEMES_FILE = held scheme names, one per line
     *   PASSBOOK_OUT_FILE = optional; receives "name<TAB>code<TAB>nav<TAB>date" per match for checking by hand
     * Prints counts only.
     */
    @Test fun heldSchemesAgainstTheRealFile() = runBlocking {
        val amfi = System.getenv("PASSBOOK_AMFI_FILE"); val schemesFile = System.getenv("PASSBOOK_SCHEMES_FILE")
        assumeTrue(!amfi.isNullOrBlank() && !schemesFile.isNullOrBlank())
        val schemes = File(schemesFile!!).readLines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val scan = if (amfi == "live") Amfi.fetch(schemes) else File(amfi!!).bufferedReader(Charsets.UTF_8).use { Amfi.scan(it.lineSequence(), schemes) }
        val matched = scan.outcomes.filterValues { it is Matcher.Outcome.Matched }
        println("AMFI check (${if (amfi == "live") "live download" else "saved file"}): ${scan.rows} priced rows; held schemes ${schemes.size}; matched ${matched.size}" +
            " (exact ${matched.count { (it.value as Matcher.Outcome.Matched).exact }}); ambiguous ${scan.outcomes.count { it.value is Matcher.Outcome.Ambiguous }}; none ${scan.outcomes.count { it.value == Matcher.Outcome.None }}")
        System.getenv("PASSBOOK_OUT_FILE")?.let { out ->
            File(out).writeText(matched.entries.joinToString("\n") { (s, o) -> (o as Matcher.Outcome.Matched).candidate.let { c -> "$s\t${c.code}\t${c.nav}\t${c.navDate}" } })
        }
        // Optional: PASSBOOK_BUYS_FILE = "scheme<TAB>units<TAB>amountMinor" per purchase; PASSBOOK_VALUES_FILE receives
        // "scheme<TAB>valueMinor<TAB>investedMinor" as the app computes them, to compare with a calculation done by other means.
        val buysFile = System.getenv("PASSBOOK_BUYS_FILE"); val valuesFile = System.getenv("PASSBOOK_VALUES_FILE")
        if (!buysFile.isNullOrBlank() && !valuesFile.isNullOrBlank()) {
            val buys = File(buysFile).readLines().filter { it.isNotBlank() }.mapIndexed { i, l -> l.split('\t').let { f -> app.passbook.data.FundBuy("o$i", f[0], f[2].toLong(), f[1], "0", 0L, "") } }
            val prices = schemes.map { Prices.merge(it, null, scan.outcomes.getValue(it), 1L) }
            val today = prices.mapNotNull { it.navDate }.max().let { java.time.LocalDate.parse(it) }
            val p = Valuation.portfolio(buys, prices, today)
            File(valuesFile).writeText(p.holdings.joinToString("\n") { "${it.scheme}\t${it.valueMinor}\t${it.investedMinor}" } + "\n")
            println("Valuation check: ${p.counted} of ${p.holdings.size} funds valued; total equals sum of funds: ${p.valueMinor == p.holdings.filter { it.counted }.sumOf { it.valueMinor!! }}")
        }
        assertTrue(scan.rows >= Amfi.MIN_ROWS)
    }
}

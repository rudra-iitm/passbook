package app.passbook.prices

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.statements.Holding
import app.passbook.statements.StatementDb
import app.passbook.statements.StatementDoc
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * One daily price run over what a holdings statement lists: funds from AMFI, shares from BSE, and what is said afterwards.
 * No network: each source is a stand-in. Every holding, ISIN and price is invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DailyPricesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: StatementDb
    private val ist = ZoneId.of("Asia/Kolkata")
    private val night = ZonedDateTime.of(2026, 12, 10, 23, 40, 0, 0, ist)   // a Thursday
    private val d10 = LocalDate.of(2026, 12, 10); private val d9 = LocalDate.of(2026, 12, 9)
    private val fund = "INF000A01011"; private val share = "INE000B01010"; private val unlisted = "INE000U01019"

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(context, StatementDb::class.java).allowMainThreadQueries().build()
        context.getSharedPreferences(DailyPrices.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking {
            db.dao().saveHoldings(
                StatementDoc("m1:0", "m1", "statements@broker.example", "Holding statement", "h.pdf", 0, null, StatementDoc.READ, accountKind = "holdings", periodTo = "2026-11-30", rows = 3),
                listOf(Holding("m1:0", 0, fund, "ZENITH FLEXI DP GR", "100", "90.0000", 9_000_00), Holding("m1:0", 1, share, "BANYAN FORGE", "10", "700.00", 7_000_00),
                    Holding("m1:0", 2, unlisted, "NATIONAL EXCH-EQ", "5", "2000.00", 10_000_00)),
            )
        }
    }
    @After fun close() { db.close() }

    private class Source(override val source: String, val answer: (Set<String>, String?) -> Feed) : PriceProvider {
        var calls = 0; var asked: Set<String> = emptySet(); var stamp: String? = null
        override suspend fun quotes(isins: Set<String>, now: ZonedDateTime, stamp: String?): Feed { calls++; asked = isins; this.stamp = stamp; return answer(isins, stamp) }
    }
    private fun amfi(nav: String = "94.8149", day: LocalDate = d10, stamp: String? = "Thu, 10 Dec 2026 17:30:00 GMT") =
        Source(Quote.AMFI) { _, _ -> Feed.Got(mapOf(fund to Quote(fund, nav, day, Quote.AMFI, "Zenith Flexi Cap Fund")), stamp) }
    private fun bse(close: String = "738.45", day: LocalDate = d10) = Source(Quote.BSE) { _, _ -> Feed.Got(mapOf(share to Quote(share, close, day, Quote.BSE, "BANYAN FORGE LIMITED"))) }
    private fun down(source: String) = Source(source) { _, _ -> throw IOException("unreachable") }
    private fun run(amfi: PriceProvider, bse: PriceProvider, now: ZonedDateTime = night, names: (Map<String, String>) -> Unit = {}) = runBlocking { DailyPrices.run(db.dao(), context, amfi, bse, now, names) }
    private fun held() = runBlocking { db.dao().latestHoldingsNow().associateBy { it.isin } }

    @Test fun aFundGetsAmfisNavAndAShareGetsBsesCloseEachWithItsDateAndSource() {
        val names = HashMap<String, String>()
        val out = run(amfi(), bse()) { names += it }
        val h = held()
        assertEquals(listOf("94.8149", "2026-12-10", Quote.AMFI), h.getValue(fund).let { listOf(it.navText, it.navDate, it.navSource) })
        assertEquals(listOf("738.45", "2026-12-10", Quote.BSE), h.getValue(share).let { listOf(it.navText, it.navDate, it.navSource) })
        assertEquals(DailyPrices.Outcome(funds = 1, shares = 1, unpriced = 1, error = null, retry = false), out)
        assertEquals("the statement's abbreviations give way to proper names", mapOf(fund to "Zenith Flexi Cap Fund", share to "Banyan Forge Limited"), names)
    }

    @Test fun aShareNeitherSourceListsKeepsTheStatementsValueAndIsCountedAsUnpriced() {
        run(amfi(), bse())
        assertNull(held().getValue(unlisted).navText)
    }

    @Test fun bseIsAskedOnlyForWhatAmfiDoesNotPrice() {
        val b = bse(); run(amfi(), b)
        assertEquals(setOf(share, unlisted), b.asked)
    }

    @Test fun afterARunTheStatusSaysWhenItWasAndWhichDaysThePricesAreFor() {
        run(amfi(), bse())
        val s = DailyPrices.read(context)
        assertEquals(night.toInstant().toEpochMilli(), s.checkedAt); assertEquals(s.checkedAt, s.okAt)
        assertEquals(d10, s.fundsDay); assertEquals(d10, s.sharesDay); assertNull(s.error)
        assertEquals("Prices updated 10 Dec, 11:40 pm · funds as of 10 Dec · shares at the close of 10 Dec", DailyPrices.line(s, ist))
    }

    @Test fun whenAmfiCannotBeReachedTheOldPriceStaysAndTheFailureIsSaidWithTheDayOfThePricesShown() {
        run(amfi(nav = "93.0000", day = d9), bse(close = "730.00", day = d9), night.minusDays(1))
        val out = run(down(Quote.AMFI), bse())
        assertEquals("93.0000", held().getValue(fund).navText)
        assertEquals("the share is still brought up to date", "738.45", held().getValue(share).navText)
        assertTrue(out.retry); assertEquals("No connection to AMFI", out.error)
        val s = DailyPrices.read(context)
        assertEquals(night.minusDays(1).toInstant().toEpochMilli(), s.okAt)
        assertEquals("Last price check failed (No connection to AMFI) · funds as of 9 Dec · shares at the close of 10 Dec", DailyPrices.line(s, ist))
    }

    @Test fun whenBothSourcesAreDownNothingStoredIsLost() {
        run(amfi(), bse(), night.minusDays(1))
        val out = run(down(Quote.AMFI), down(Quote.BSE))
        assertEquals(listOf("94.8149", "738.45"), listOf(held().getValue(fund).navText, held().getValue(share).navText))
        assertTrue(out.retry)
    }

    /** A market holiday: BSE has no newer file, so the last close stays, dated as it is, and nothing is reported as broken. */
    @Test fun onAHolidayTheLastCloseStaysWithItsOwnDateAndNoErrorIsShown() {
        run(amfi(day = d9), bse(day = d9), night.minusDays(1))
        val out = run(amfi(day = d9), bse(day = d9))
        assertEquals("2026-12-09", held().getValue(share).navDate)
        assertNull(out.error); assertFalse(out.retry)
        assertEquals("Prices updated 10 Dec, 11:40 pm · funds as of 9 Dec · shares at the close of 9 Dec", DailyPrices.line(DailyPrices.read(context), ist))
    }

    @Test fun whenBseHasNoFileForDaysThatIsSaidPlainlyAndNotRetried() {
        val out = run(amfi(), Source(Quote.BSE) { _, _ -> Feed.NoFile("BSE has published no file for the last 5 trading days") })
        assertEquals("BSE has published no file for the last 5 trading days", out.error); assertFalse(out.retry)
        assertEquals("the fund is priced all the same", "94.8149", held().getValue(fund).navText)
    }

    @Test fun amfiIsAskedOnlyForWhatChangedOnceEveryFundHasAPrice() {
        run(amfi(), bse())
        val again = Source(Quote.AMFI) { _, _ -> Feed.Unchanged }
        val out = run(again, bse(), night.plusHours(1))
        assertEquals("Thu, 10 Dec 2026 17:30:00 GMT", again.stamp)
        assertNull(out.error); assertEquals("94.8149", held().getValue(fund).navText)
        assertEquals(night.plusHours(1).toInstant().toEpochMilli(), DailyPrices.read(context).okAt)
    }

    @Test fun aNewStatementsUnpricedFundMakesAmfiSendTheWholeFileAgain() {
        run(amfi(), bse())
        runBlocking { db.dao().insertHoldings(listOf(Holding("m1:0", 3, "INF000A01094", "ZENITH LIQUID DP GR", "1", "10.00", 10_00))) }
        // The share and the unlisted one have no AMFI price either, but they never will: only a holding AMFI has not been asked about counts.
        val a = amfi(); run(a, bse(), night.plusHours(1))
        assertNull(a.stamp)
    }

    /** A newer statement's lines are written without prices. Nothing in the sources changed, yet they must be read again. */
    @Test fun aNewerStatementOfTheSameHoldingsIsPricedAgainThoughNoFileChanged() {
        run(amfi(), bse())
        runBlocking {
            db.dao().saveHoldings(
                StatementDoc("m2:0", "m2", "statements@broker.example", "Holding statement", "h2.pdf", 1, null, StatementDoc.READ, accountKind = "holdings", periodTo = "2026-12-05", rows = 2),
                listOf(Holding("m2:0", 0, fund, "ZENITH FLEXI DP GR", "120", "91.0000", 10_920_00), Holding("m2:0", 1, share, "BANYAN FORGE", "10", "710.00", 7_100_00)),
            )
        }
        val a = amfi(); val b = bse(); run(a, b, night.plusHours(1))
        assertNull("the whole AMFI file is asked for", a.stamp); assertEquals(1, b.calls)
        assertEquals(listOf("94.8149", "738.45"), listOf(held().getValue(fund).navText, held().getValue(share).navText))
    }

    @Test fun aShareAlreadyAtTheNewestDayBseCanHaveIsNotFetchedAgain() {
        run(amfi(), bse())
        val b = bse(); run(amfi(), b, night.plusHours(1))
        assertEquals(0, b.calls)
    }

    /**
     * A fund that trades on an exchange (an ETF) is bought and sold at its market price, like a share. AMFI lists its NAV too;
     * BSE's closing price is the one it is valued at, and AMFI's next file does not put the NAV back.
     */
    @Test fun anEtfIsValuedAtBsesCloseAndKeepsItWhenAmfiIsReadAgain() {
        val etf = "INF000E01017"
        runBlocking { db.dao().insertHoldings(listOf(Holding("m1:0", 3, etf, "ZENITH NIFTY ETF", "20", "250.00", 5_000_00))) }
        fun amfiWithEtf() = Source(Quote.AMFI) { _, _ -> Feed.Got(mapOf(fund to Quote(fund, "94.8149", d10, Quote.AMFI, "Zenith Flexi Cap Fund"), etf to Quote(etf, "251.1000", d10, Quote.AMFI, "Zenith Nifty 50 ETF")), "stamp") }
        val b = Source(Quote.BSE) { _, _ -> Feed.Got(mapOf(etf to Quote(etf, "252.35", d10, Quote.BSE, "ZENITH NIFTY ETF"))) }
        run(amfiWithEtf(), b)
        assertTrue("BSE is asked about the ETF though AMFI priced it", etf in b.asked); assertFalse(fund in b.asked)
        assertEquals(listOf("252.35", Quote.BSE), held().getValue(etf).let { listOf(it.navText, it.navSource) })
        runBlocking { db.dao().insertHoldings(listOf(Holding("m1:0", 4, "INF000A01094", "ZENITH LIQUID DP GR", "1", "10.00", 10_00))) }   // makes AMFI send its file again
        run(amfiWithEtf(), Source(Quote.BSE) { _, _ -> Feed.Got(emptyMap(), day = d10) }, night.plusHours(1))
        assertEquals(listOf("252.35", Quote.BSE), held().getValue(etf).let { listOf(it.navText, it.navSource) })
    }

    @Test fun anEtfBseDoesNotListStaysAtAmfisNav() {
        val etf = "INF000E01017"
        runBlocking { db.dao().insertHoldings(listOf(Holding("m1:0", 3, etf, "ZENITH GOLD ETF", "20", "60.00", 1_200_00))) }
        run(Source(Quote.AMFI) { _, _ -> Feed.Got(mapOf(etf to Quote(etf, "61.2500", d10, Quote.AMFI, "Zenith Gold Exchange Traded Fund"))) }, bse())
        assertEquals(listOf("61.2500", Quote.AMFI), held().getValue(etf).let { listOf(it.navText, it.navSource) })
    }

    @Test fun whichFundsTradeOnAnExchangeIsReadFromTheirNames() {
        listOf("Zenith Nifty 50 ETF", "Zenith Gold Exchange Traded Fund", "Zenith Nifty BeES", "ZENITH SILVER ETF FOF".removeSuffix(" FOF")).forEach { assertTrue(it, DailyPrices.exchangeTraded(it)) }
        listOf("Zenith Flexi Cap Fund", "Zenith Gold ETF Fund of Fund", "Zenith Nifty 50 Index Fund", null).forEach { assertFalse("$it", DailyPrices.exchangeTraded(it)) }
    }

    @Test fun withNothingHeldNoFileIsFetched() {
        runBlocking { db.dao().clearHoldings("m1:0") }
        val a = amfi(); val b = bse()
        assertEquals(DailyPrices.Outcome(0, 0, 0, null, false), run(a, b))
        assertEquals(0, a.calls + b.calls)
    }

    @Test fun withOnlyFundsHeldBseIsNeverContacted() {
        runBlocking { db.dao().clearHoldings("m1:0"); db.dao().insertHoldings(listOf(Holding("m1:0", 0, fund, "ZENITH FLEXI DP GR", "100", "90.0000", 9_000_00))) }
        val b = bse(); run(amfi(), b)
        assertEquals(0, b.calls)
    }

    @Test fun beforeAnyRunTheStatusSaysPricesHaveNotBeenChecked() {
        assertEquals("Prices have not been checked yet", DailyPrices.line(DailyPrices.read(context), ist))
    }
}

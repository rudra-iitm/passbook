package app.passbook.prices

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** BSE's end-of-day file: the closing price of every share and ETF traded that day. Companies, ISINs and prices are invented. */
class BseTest {
    private val head = "TradDt,BizDt,Sgmt,Src,FinInstrmTp,FinInstrmId,ISIN,TckrSymb,SctySrs,XpryDt,FininstrmActlXpryDt,StrkPric,OptnTp,FinInstrmNm,OpnPric,HghPric,LwPric,ClsPric,LastPric,PrvsClsgPric,UndrlygPric,SttlmPric,OpnIntrst,ChngInOpnIntrst,TtlTradgVol,TtlTrfVal,TtlNbOfTxsExctd,SsnId,NewBrdLotQty,Rmks,Rsvd1,Rsvd2,Rsvd3,Rsvd4"
    private fun row(isin: String, name: String, close: String, day: String = "2026-12-10") = "$day,$day,CM,BSE,STK,500001,$isin,TICK,A,,,,,$name,100.00,110.00,95.00,$close,$close,99.00,,$close,,,10,1000.00,5,F1,1,,,,,"
    private fun filler(n: Int = Bse.MIN_ROWS, day: String = "2026-12-10") = (1..n).map { row("INE999Z0${1000 + it}", "FILLER $it LTD", "10.$it", day) }
    private fun file(vararg rows: String) = (listOf(head) + rows + filler()).asSequence()
    private val ist = ZoneId.of("Asia/Kolkata")

    @Test fun aHeldShareGetsThatDaysClosingPriceAndItsCompanyName() {
        val q = Bse.parse(file(row("INE000B01010", "BANYAN FORGE LIMITED", "7384.70")), setOf("INE000B01010"))!!
        assertEquals(mapOf("INE000B01010" to Quote("INE000B01010", "7384.70", LocalDate.of(2026, 12, 10), Quote.BSE, "BANYAN FORGE LIMITED")), q)
    }

    @Test fun columnsAreFoundByTheirHeadingsNotTheirPlaces() {
        val lines = sequenceOf("ISIN,FinInstrmNm,TradDt,ClsPric", "INE000B01010,BANYAN FORGE LIMITED,2026-12-10,12.50") + (1..Bse.MIN_ROWS).map { "INE999Z0${1000 + it},F $it,2026-12-10,1.00" }
        assertEquals("12.50", Bse.parse(lines, setOf("INE000B01010"))!!.getValue("INE000B01010").price)
    }

    @Test fun aShareThatDidNotCloseAtAPositivePriceGetsNone() {
        assertEquals(emptyMap<String, Quote>(), Bse.parse(file(row("INE000B01010", "BANYAN FORGE LIMITED", "0.00"), row("INE000C01018", "CEDAR MILLS LTD", "")), setOf("INE000B01010", "INE000C01018")))
    }

    /** On a day with no trading BSE answers 200 with its home page, not a 404. That is "no file for this day", not a broken one. */
    @Test fun theWebPageBseSendsForADayWithNoFileIsNoFile() {
        assertNull(Bse.parse(sequenceOf("<!DOCTYPE html><html lang=\"en\"><head>", "<title>LIVE Stock/Share Market, BSE SENSEX</title>"), setOf("INE000B01010")))
        assertNull(Bse.parse(emptySequence(), setOf("INE000B01010")))
    }

    @Test fun aFileCutShortIsRefusedSoHalfADayIsNeverTakenForAll() {
        assertThrows(Bse.BadFile::class.java) { Bse.parse(sequenceOf(head, row("INE000B01010", "BANYAN FORGE LIMITED", "12.50")), setOf("INE000B01010")) }
    }

    @Test fun theFileOfADayHasThatDayInItsAddress() {
        assertEquals("https://www.bseindia.com/download/BhavCopy/Equity/BhavCopy_BSE_CM_0_0_0_20261210_F_0000.CSV", Bse.url(LocalDate.of(2026, 12, 10)))
    }

    // 11 Dec 2026 is a Friday.
    @Test fun todayIsAskedForOnlyOnceItsFileCanBeOutAndWeekendsNever() {
        fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, ist)
        assertEquals(listOf(10, 9, 8, 7, 4).map { LocalDate.of(2026, 12, it) }, Bse.days(at(11, 15)))
        assertEquals(listOf(11, 10, 9, 8, 7).map { LocalDate.of(2026, 12, it) }, Bse.days(at(11, 18)))
        assertEquals("Sunday looks back from Friday", LocalDate.of(2026, 12, 11), Bse.days(at(13, 9)).first())
        assertEquals(Bse.LOOK_BACK, Bse.days(at(13, 9)).size)
    }

    @Test fun aHolidayIsSteppedOverToTheLastDayThatTraded() = runBlocking {
        val asked = ArrayList<LocalDate>()
        val days = listOf(11, 10, 9).map { LocalDate.of(2026, 12, it) }
        val feed = Bse.latest(setOf("INE000B01010"), days) { d ->
            asked += d
            if (d.dayOfMonth == 11) null else Bse.parse(file(row("INE000B01010", "BANYAN FORGE LIMITED", "50.00", d.toString())), setOf("INE000B01010"))
        }
        assertEquals("the day before is tried, and nothing earlier once a file is found", days.take(2), asked)
        assertEquals(LocalDate.of(2026, 12, 10), (feed as Feed.Got).quotes.getValue("INE000B01010").day)
    }

    @Test fun whenNoDayHasAFileThatIsSaidNotThrown() = runBlocking {
        val feed = Bse.latest(setOf("INE000B01010"), Bse.days(ZonedDateTime.of(2026, 12, 11, 20, 0, 0, 0, ist))) { null }
        assertTrue(feed is Feed.NoFile)
    }
}

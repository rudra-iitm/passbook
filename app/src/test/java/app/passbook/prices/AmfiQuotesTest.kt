package app.passbook.prices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

/** AMFI's daily file read by ISIN, for holdings a statement lists. Every scheme, ISIN and price here is invented. */
class AmfiQuotesTest {
    private val head = "Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Plan;Option;Net Asset Value;Date"
    private fun filler(n: Int = Amfi.MIN_ROWS) = (1..n).map { "9$it;INF999Z0${1000 + it};-;Filler Fund $it;Regular Plan;Growth Option;10.$it;10-Dec-2026" }
    private fun file(vararg rows: String) = (listOf(head, " ", "Open Ended Schemes(Equity Scheme - Flexi Cap Fund)", " ", "Zenith Mutual Fund", " ") + rows + filler()).asSequence()

    @Test fun aHeldIsinGetsItsNavItsDateAndTheSchemesOwnName() {
        val q = Amfi.quotes(file("1001;INF000A01011;-;Zenith Flexi Cap Fund;Direct Plan;Growth Option;94.8149;10-Dec-2026"), setOf("INF000A01011"))
        assertEquals(mapOf("INF000A01011" to Quote("INF000A01011", "94.8149", LocalDate.of(2026, 12, 10), Quote.AMFI, "Zenith Flexi Cap Fund")), q)
    }

    @Test fun theReinvestmentIsinInTheThirdColumnIsFoundToo() {
        val q = Amfi.quotes(file("1002;INF000A01029;INF000A01037;Zenith Flexi Cap Fund;Direct Plan;IDCW Option;41.2000;10-Dec-2026"), setOf("INF000A01037"))
        assertEquals("41.2000", q.getValue("INF000A01037").price)
    }

    @Test fun aRowWithNoPriceIsNeverAPrice() {
        val rows = arrayOf("1003;INF000A01045;-;Zenith Closed Fund;Direct Plan;Growth Option;N.A.;10-Dec-2026", "1004;INF000A01052;-;Zenith Zero Fund;Direct Plan;Growth Option;0;10-Dec-2026")
        assertEquals(emptyMap<String, Quote>(), Amfi.quotes(file(*rows), setOf("INF000A01045", "INF000A01052")))
    }

    @Test fun whatIsNotHeldIsNotKept() {
        assertNull(Amfi.quotes(file("1001;INF000A01011;-;Zenith Flexi Cap Fund;Direct Plan;Growth Option;94.8149;10-Dec-2026"), setOf("INE000B01010"))["INF000A01011"])
    }

    @Test fun theOlderSixColumnLayoutIsReadByItsHeadings() {
        val old = (listOf("Scheme Code;ISIN Div Payout/ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date",
            "1001;INF000A01011;-;Zenith Flexi Cap Fund - Direct Plan - Growth;94.8149;10-Dec-2026") +
            (1..Amfi.MIN_ROWS).map { "9$it;INF999Z0${1000 + it};-;Filler Fund $it - Regular Plan - Growth;10.$it;10-Dec-2026" }).asSequence()
        assertEquals("94.8149", Amfi.quotes(old, setOf("INF000A01011")).getValue("INF000A01011").price)
    }

    @Test fun anErrorPageOrACutOffDownloadIsRefusedWhole() {
        assertThrows(Amfi.BadFile::class.java) { Amfi.quotes(sequenceOf("<html>", "<body>Service unavailable; try later</body>"), setOf("INF000A01011")) }
        val cut = sequenceOf(head, "1001;INF000A01011;-;Zenith Flexi Cap Fund;Direct Plan;Growth Option;94.8149;10-Dec-2026")
        assertThrows(Amfi.BadFile::class.java) { Amfi.quotes(cut, setOf("INF000A01011")) }
    }
}

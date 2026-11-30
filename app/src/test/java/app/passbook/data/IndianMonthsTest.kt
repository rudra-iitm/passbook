package app.passbook.data

import app.passbook.ai.BriefFacts
import app.passbook.ai.Spend
import app.passbook.ui.Budgets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * Months and tax years are Indian: a payment at 00:30 on 1 November in India is November's, wherever the phone thinks it is.
 * The phone here is set to London, where that moment is still 31 October.
 */
class IndianMonthsTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private lateinit var was: TimeZone
    @Before fun abroad() { was = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("Europe/London")) }
    @After fun home() { TimeZone.setDefault(was) }

    private fun at(day: String, hour: Int, minute: Int = 0) = LocalDate.parse(day).atTime(hour, minute).atZone(ist).toInstant().toEpochMilli()
    private fun row(ms: Long, rupees: Long, category: String?) = TxnRow(1, ms, rupees * 100, "Kots Renting", null, category, "expense", "Axis Bank", "4821", false, "", "Kots Renting", null)

    @Test fun cashFlowDaysAreIndianDays() {
        assertEquals(LocalDate.of(2026, 11, 1), CashFlow.of(listOf(FlowRow(at("2026-11-01", 0, 30), -50_000))).days.single().day)
    }

    @Test fun theHomeSummaryCountsAPaymentInTheIndianMonth() {
        val f = BriefFacts.of(listOf(Spend(at("2026-11-01", 0, 30), 50_000, "Cafe Aroma", "Eating out")), LocalDate.of(2026, 11, 5), historyStart = LocalDate.of(2026, 1, 1))
        assertEquals(50_000L, f.spentMinor)
    }

    @Test fun budgetsCompareByTheIndianDayOfTheMonth() {
        val last = listOf(Spend(at("2026-10-01", 0, 30), 30_000, "Cafe Aroma", "Eating out"))
        val line = Budgets.lines(emptyList(), last, LocalDate.of(2026, 11, 5), emptyMap()).single()
        assertEquals(30_000L, line.byThisDayLast)
    }

    @Test fun theTaxYearStartsOnTheFirstOfAprilInIndia() {
        val rent = TaxYear.lines(listOf(row(at("2026-04-01", 0, 30), -25_000, "Rent")), emptyList(), 2026).single { it.title == "Rent paid" }
        assertEquals(2_500_000L, rent.totalMinor)
    }

    @Test fun theLedgersDaysAndDatesAreIndian() {
        // 20:00 on 31 October and 00:30 on 1 November in India are both 31 October in London: two days, not one payment seen twice.
        val rows = listOf(row(at("2026-10-31", 20), -500, null), row(at("2026-11-01", 0, 30), -500, null))
        assertEquals(emptyList<List<TxnRow>>(), app.passbook.ui.LedgerHealth.possibleDuplicates(rows))
        assertEquals("Sun, 1 Nov 2026", app.passbook.ui.Dates.longDate(at("2026-11-01", 0, 30)))
        assertEquals("1 Nov, 12:30 am", app.passbook.ui.Dates.shortDateTime(at("2026-11-01", 0, 30)))
    }
}

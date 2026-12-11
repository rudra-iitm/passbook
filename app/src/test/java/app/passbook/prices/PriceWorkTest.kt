package app.passbook.prices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** When the daily price job runs, when the app catches up for a phone that was off, and when a failed run is tried again. */
class PriceWorkTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, ist)
    private val hour = 3_600_000L

    @Test fun theFirstRunWaitsUntilAfterAmfisEveningFile() {
        assertEquals("from 3 pm to 11:35 pm", 8 * hour + 35 * 60_000L, PriceWork.initialDelayMs(at(11, 15)))
        assertEquals("already past it: tomorrow night", 23 * hour + 50 * 60_000L, PriceWork.initialDelayMs(at(11, 23, 45)))
    }

    @Test fun thePhoneInAnotherTimeZoneStillRunsAfterIndiasEvening() {
        val london = at(11, 15).withZoneSameInstant(ZoneId.of("Europe/London"))
        assertEquals(PriceWork.initialDelayMs(at(11, 15)), PriceWork.initialDelayMs(london))
    }

    // 11 Dec 2026 is a Friday; 12 and 13 are the weekend.
    @Test fun theNewestPriceExpectedIsTheLastWeekdayWhoseEveningHasPassed() {
        assertEquals(LocalDate.of(2026, 12, 10), PriceWork.expectedDay(at(11, 15)))
        assertEquals(LocalDate.of(2026, 12, 11), PriceWork.expectedDay(at(11, 23, 40)))
        assertEquals(LocalDate.of(2026, 12, 11), PriceWork.expectedDay(at(13, 12)))
        assertEquals("Monday morning still expects Friday", LocalDate.of(2026, 12, 11), PriceWork.expectedDay(at(14, 9)))
    }

    @Test fun onOpeningTheAppPricesAreCaughtUpOnlyWhenADayWasMissed() {
        val now = at(14, 9)
        assertTrue("never checked", PriceWork.due(newest = null, checkedAt = null, now = now))
        assertTrue("Thursday's price on Monday", PriceWork.due(LocalDate.of(2026, 12, 10), now.minusDays(3).toInstant().toEpochMilli(), now))
        assertFalse("Friday's price on Monday is the newest there is", PriceWork.due(LocalDate.of(2026, 12, 11), now.minusDays(2).toInstant().toEpochMilli(), now))
    }

    /** A market holiday leaves the newest price a day behind for good reason; the app does not download the files on every opening. */
    @Test fun aCheckMadeInTheLastFewHoursIsNotRepeatedHoweverOldThePrice() {
        val now = at(14, 9)
        assertFalse(PriceWork.due(LocalDate.of(2026, 12, 10), now.minusHours(2).toInstant().toEpochMilli(), now))
        assertTrue(PriceWork.due(LocalDate.of(2026, 12, 10), now.minusHours(PriceWork.RECHECK_HOURS + 1).toInstant().toEpochMilli(), now))
    }

    @Test fun aRunThatCouldNotReachTheSourceIsTriedAgainAFewTimesThenLeftToTomorrow() {
        val failed = DailyPrices.Outcome(funds = 0, shares = 0, unpriced = 2, error = "No connection to AMFI", retry = true)
        assertEquals(PriceWork.Next.RETRY, PriceWork.next(failed, attempt = 0))
        assertEquals(PriceWork.Next.RETRY, PriceWork.next(failed, attempt = PriceWork.MAX_ATTEMPTS - 2))
        assertEquals(PriceWork.Next.DONE, PriceWork.next(failed, attempt = PriceWork.MAX_ATTEMPTS - 1))
    }

    @Test fun aHolidayOrAnUnlistedShareIsNotAReasonToRetry() {
        assertEquals(PriceWork.Next.DONE, PriceWork.next(DailyPrices.Outcome(3, 0, 1, error = "BSE has published no file for the last 5 trading days", retry = false), attempt = 0))
        assertEquals(PriceWork.Next.DONE, PriceWork.next(DailyPrices.Outcome(3, 2, 0, null, false), attempt = 0))
    }
}

package app.passbook.sync

import app.passbook.ui.startChoices
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SyncStartTest {
    private val today = LocalDate.of(2026, 3, 18)

    @Test fun theWindowCoversTheFirstDayAndToday() {
        assertEquals(1, SyncStart.daysBack(today, today))
        assertEquals(18, SyncStart.daysBack(LocalDate.of(2026, 3, 1), today))
    }

    @Test fun theWindowIsNeverLongerThanTwoYearsNorShorterThanADay() {
        assertEquals(SyncStart.MAX_DAYS, SyncStart.daysBack(LocalDate.of(2020, 1, 1), today))
        assertEquals(1, SyncStart.daysBack(today.plusDays(4), today))
    }

    @Test fun theEmailCeilingGrowsWithTheWindow() {
        assertEquals(400, SyncStart.maxEmails(18))
        assertEquals(1200, SyncStart.maxEmails(200))
        assertEquals(4000, SyncStart.maxEmails(SyncStart.MAX_DAYS))
    }

    @Test fun choicesBeginOnTheFirstOfAMonth() {
        assertEquals(listOf(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 1, 1), LocalDate.of(2025, 10, 1), LocalDate.of(2025, 4, 1)), startChoices(today).map { it.second })
    }
}

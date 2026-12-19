package app.passbook.ui

import app.passbook.sync.SyncStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.YearMonth

class PolishRegressionTest {
    private val nov = YearMonth.of(2026, 11)

    @Test fun `filter ranges cover the same months as the Home periods`() {
        assertNull(Span.All.monthKeys(nov))
        assertEquals(setOf("2026-11"), Span.ThisMonth.monthKeys(nov))
        assertEquals(setOf("2026-10"), Span.LastMonth.monthKeys(nov))
        assertEquals(setOf("2026-09", "2026-10", "2026-11"), Span.ThreeMonths.monthKeys(nov))
        assertEquals(Period.ThreeMonths.monthKeys(nov).toSet(), Span.ThreeMonths.monthKeys(nov))
        assertEquals(setOf("2025-12", "2026-01"), Span.ThreeMonths.monthKeys(YearMonth.of(2026, 1))!! - "2025-11")
    }

    @Test fun `the sync pill does not promise any minute for days`() {
        val min = 60_000L
        val now = 1_794_000_000_000L
        assertEquals("in ~20 min", syncPillText(SyncStep.Idle, now - 10 * min, false, false, now))
        assertEquals("any minute", syncPillText(SyncStep.Idle, now - 31 * min, false, false, now))
        assertEquals("overdue", syncPillText(SyncStep.Idle, now - 3 * 24 * 60 * min, false, false, now))
        assertEquals("Sync failed", syncPillText(SyncStep.Idle, now, false, true, now))
        assertNull(syncPillText(SyncStep.Idle, null, false, false, now))
    }

    @Test fun `the sync pill floats over Home only while a sync runs, has just finished, or needs the owner`() {
        val min = 60_000L
        val now = 1_794_000_000_000L
        assertEquals("Syncing", syncPill(SyncStep.Reading, now - 10 * min, false, false, now))
        assertEquals("Synced", syncPill(SyncStep.Idle, now - 5_000L, false, false, now))           // just finished
        assertNull(syncPill(SyncStep.Idle, now - 20_000L, false, false, now))                        // said, then out of the way
        assertNull(syncPill(SyncStep.Idle, now - 1 * min, false, false, now))                        // "in ~29 min" is not drawn over the page
        assertNull(syncPill(SyncStep.Idle, now - 10 * min, false, false, now))
        assertEquals("Needs approval", syncPill(SyncStep.Idle, now - 10 * min, true, false, now))
        assertEquals("Sync failed", syncPill(SyncStep.Idle, now - 10 * min, false, true, now))
        assertNull(syncPill(SyncStep.Idle, null, false, false, now))
    }

    @Test fun `amounts are spoken with their paise when the screen shows them`() {
        assertEquals("211 rupees", Money.spoken(21147))
        assertEquals("211 rupees and 47 paise", Money.spoken(21147, paise = true))
        assertEquals("minus 1,379 rupees", Money.spoken(-137900, paise = true))
    }
}

class DailyCloseTest {
    @Test fun `a day keeps only its last value`() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        fun at(day: Int, hour: Int, minute: Int = 0) = java.time.LocalDateTime.of(2026, 11, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
        val points = listOf(TrendPoint(at(1, 9), 100), TrendPoint(at(2, 11, 0), 60), TrendPoint(at(2, 11, 1), 100), TrendPoint(at(4, 8), 90))
        assertEquals(listOf(100L, 100L, 90L), dailyClose(points, zone).map { it.value })
        assertEquals(emptyList<TrendPoint>(), dailyClose(emptyList(), zone))
    }
}

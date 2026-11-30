package app.passbook.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WidgetTextTest {
    private val today = LocalDate.of(2026, 4, 21)

    @Test fun withoutALimitItShowsWhatWasSpent() {
        val s = WidgetText.of(false, 1_200_000, null, 5_000_000, today)
        assertEquals("Spent this month", s.label); assertTrue(s.figure.contains("12,000")); assertTrue(s.line.startsWith("In bank"))
    }

    @Test fun withALimitItShowsWhatIsLeftAndTheDailyShare() {
        val s = WidgetText.of(false, 1_200_000, 3_000_000, null, today)
        assertEquals("Left this month", s.label); assertTrue(s.figure.contains("18,000")); assertTrue(s.line.contains("1,800")); assertTrue(s.line.endsWith("a day"))
    }

    @Test fun pastTheLimitItSaysByHowMuch() {
        val s = WidgetText.of(false, 3_500_000, 3_000_000, null, today)
        assertEquals("Over this month's limit by", s.label); assertTrue(s.figure.contains("5,000"))
    }

    @Test fun withTheAppLockOnNoFigureIsShown() {
        val s = WidgetText.of(true, 3_500_000, 3_000_000, 9_000_000, today)
        assertEquals("Locked", s.figure)
        assertFalse((s.label + s.figure + s.line).any(Char::isDigit))
    }
}

package app.passbook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the app reads waiting mail and refreshes prices by itself: on being opened and on coming back after a real absence, and
 * not each time the screen is rebuilt. Times are milliseconds on a clock that only goes forward.
 */
class CatchUpTest {
    private val minute = 60_000L

    @Test fun `opening the app catches up once`() {
        val c = CatchUp()
        assertTrue(c.opened(restored = false))
        assertFalse("the screen coming into sight straight after is the same opening", c.returned(1_000))
    }

    // A new theme or font size takes the screen down and builds it again from what it saved. That used to start a sync each time.
    @Test fun `a screen rebuilt in place does not catch up again`() {
        val c = CatchUp()
        assertTrue(c.opened(restored = false))
        c.left(5 * minute, rebuilding = true)
        assertFalse(c.opened(restored = true))
        assertFalse(c.returned(5 * minute + 400))
        // However long the owner then stays, and however many times it is rebuilt.
        c.left(50 * minute, rebuilding = true)
        assertFalse(c.opened(restored = true))
        assertFalse("a rebuild is not an absence, so the time before it does not count as one", c.returned(50 * minute + 400))
    }

    @Test fun `reopening after Back closed the app catches up`() {
        val c = CatchUp()
        assertTrue(c.opened(restored = false))
        c.left(2 * minute, rebuilding = false)
        assertTrue("a fresh screen, not one restored", c.opened(restored = false))
        assertFalse("and only once for that opening", c.returned(2 * minute + 500))
    }

    @Test fun `coming back catches up after a real absence, not a short one`() {
        val c = CatchUp(awayMs = 10 * minute)
        assertTrue(c.opened(restored = false))
        c.left(1 * minute, rebuilding = false)
        assertFalse("three minutes in another app", c.returned(4 * minute))
        c.left(5 * minute, rebuilding = false)
        assertFalse("exactly the limit is not past it", c.returned(15 * minute))
        c.left(20 * minute, rebuilding = false)
        assertTrue("eleven minutes away", c.returned(31 * minute))
        assertFalse("once for each return", c.returned(31 * minute + 100))
    }

    // The system may take a screen down while the app is in the background and build it again from saved state on return.
    @Test fun `a screen the system took down while away still counts the absence`() {
        val c = CatchUp()
        assertTrue(c.opened(restored = false))
        c.left(1 * minute, rebuilding = false)
        assertFalse("restored, so not a fresh opening", c.opened(restored = true))
        assertTrue("but the owner was away for an hour", c.returned(61 * minute))
    }

    // After the system closed the whole app, the first screen is a restored one, in a process that has not caught up yet.
    @Test fun `the first screen of a process catches up even when it is a restored one`() {
        assertTrue(CatchUp().opened(restored = true))
    }
}

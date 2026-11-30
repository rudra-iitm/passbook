package app.passbook.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun locksAgainOnlyAfterMoreThanAMinuteAway() {
        assertFalse(AppLock.relock(on = true, leftAt = 1_000, now = 61_000))
        assertTrue(AppLock.relock(on = true, leftAt = 1_000, now = 61_001))
    }

    @Test fun neverLocksWhenSwitchedOffOrNeverLeft() {
        assertFalse(AppLock.relock(on = false, leftAt = 1_000, now = 900_000))
        assertFalse(AppLock.relock(on = true, leftAt = 0, now = 900_000))
    }
}

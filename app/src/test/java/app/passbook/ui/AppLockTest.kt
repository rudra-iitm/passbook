package app.passbook.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun locksAgainOnlyAfterMoreThanAMinuteAway() {
        assertFalse(AppLock.relock(on = true, leftAt = 1_000, now = 61_000))
        assertTrue(AppLock.relock(on = true, leftAt = 1_000, now = 61_001))
    }

    @Test fun onlyAStrongBiometricOrTheScreenLockOpensIt() {
        val strong = android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
        val screenLock = android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        assertTrue(AppLock.ALLOWED == (strong or screenLock))
        // BIOMETRIC_WEAK is 0xFF and BIOMETRIC_STRONG 0x0F: the bits above the strong ones are what a weak face or fingerprint adds.
        assertTrue(AppLock.ALLOWED and 0xF0 == 0)
    }

    @Test fun neverLocksWhenSwitchedOffOrNeverLeft() {
        assertFalse(AppLock.relock(on = false, leftAt = 1_000, now = 900_000))
        assertFalse(AppLock.relock(on = true, leftAt = 0, now = 900_000))
    }
}

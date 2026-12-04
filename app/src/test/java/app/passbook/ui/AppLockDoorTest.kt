package app.passbook.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The app lock must never keep the owner out of their own ledger.
 * Regression: the lock called BiometricPrompt without USE_BIOMETRIC (the system refuses it with a SecurityException), and a phone whose
 * screen lock was removed after turning the app lock on could never be opened again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppLockDoorTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    @After fun off() { Profile.setLock(context, false); AppLock.shut.value = false }

    @Test fun theAppAsksForThePermissionTheUnlockSheetNeeds() {
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(asked.toList().toString(), "android.permission.USE_BIOMETRIC" in asked)
    }

    @Test fun aPhoneWithNoScreenLockLeftOpensAndTheLockIsSwitchedOff() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        shadowOf(activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setIsDeviceSecure(false)
        Profile.setLock(activity, true)
        AppLock.onCreate()
        assertTrue(AppLock.shut.value)

        AppLock.unlock(activity)

        assertFalse(AppLock.shut.value)
        assertFalse(Profile.lock.value)
    }
}

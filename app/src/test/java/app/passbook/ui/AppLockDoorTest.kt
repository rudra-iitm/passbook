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

    /**
     * Regression: with the lock on, anyone holding the phone while Passbook was open could switch the lock off, or delete every
     * record, without the phone's lock. Those now wait for it; with the lock off, or no screen lock to ask for, they go ahead.
     */
    @Test fun withTheLockOnASensitiveChangeWaitsForTheOwner() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val keyguard = shadowOf(activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
        keyguard.setIsDeviceSecure(true)
        Profile.setLock(activity, true)
        var ran = false
        AppLock.confirm(activity, "Turn off app lock") { ran = true }
        // No unlock sheet was passed here, so nothing happened.
        assertFalse(ran)

        Profile.setLock(activity, false)
        AppLock.confirm(activity, "Delete all my data") { ran = true }
        assertTrue("with the lock off it goes ahead", ran)

        ran = false
        Profile.setLock(activity, true); keyguard.setIsDeviceSecure(false)
        AppLock.confirm(activity, "Turn off app lock") { ran = true }
        assertTrue("with no screen lock there is nothing to ask for", ran)
    }

    @Test fun settingsAsksBeforeTurningTheLockOffAndBeforeDeletingEverything() {
        val text = java.io.File("src/main/java/app/passbook/ui/SettingsScreen.kt").readText()
        assertTrue(text.contains("AppLock.confirm(activity, \"Turn off app lock\")"))
        assertTrue(text.contains("AppLock.confirm(activity, \"Delete all my data\")"))
        assertFalse(text.contains("!on -> Profile.setLock(context, false)"))
    }
}

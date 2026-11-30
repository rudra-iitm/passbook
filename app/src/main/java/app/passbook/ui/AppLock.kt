package app.passbook.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The lock on the app's door. When it is on, opening Passbook, or returning to it after more than a minute away, asks for the
 * phone's own fingerprint, face or screen lock. Passbook keeps no PIN of its own: the phone already has one the owner knows.
 * While shut, the app's pages are not drawn at all, only the lock: nothing on them can be touched or read by another app, and the
 * app's picture in the recent-apps list is blank.
 */
object AppLock {
    private const val AWAY_MS = 60_000L
    /**
     * What may open the lock: a fingerprint or face the phone rates as strong, or the phone's PIN, pattern or password. A weak face
     * unlock (one a photo can fool on some phones) is not enough for a ledger of every payment.
     */
    const val ALLOWED = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val shut = MutableStateFlow(false)
    private var leftAt = 0L

    /** How long away re-locks. Pure, so it is tested. */
    internal fun relock(on: Boolean, leftAt: Long, now: Long): Boolean = on && leftAt != 0L && now - leftAt > AWAY_MS

    fun onCreate() { if (Profile.lock.value) shut.value = true }
    fun onStop() { leftAt = SystemClock.elapsedRealtime() }
    fun onStart() { if (relock(Profile.lock.value, leftAt, SystemClock.elapsedRealtime())) shut.value = true }

    /** Whether the phone has a screen lock at all. Without one there is nothing to ask for. */
    fun possible(context: Context): Boolean = (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    /** Shows the system's own unlock sheet. [done] gets true only when the owner proved it is them. */
    fun ask(activity: Activity, title: String = "Unlock Passbook", done: (Boolean) -> Unit) {
        if (!possible(activity)) { done(false); return }
        val builder = BiometricPrompt.Builder(activity).setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) builder.setAllowedAuthenticators(ALLOWED)
        else @Suppress("DEPRECATION") builder.setDeviceCredentialAllowed(true)
        builder.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(false)
        })
    }
}

/** What covers the app while it is locked. It swallows every touch; the button asks again if the system sheet was dismissed. */
@Composable
fun LockCover(onUnlock: () -> Unit) {
    val c = LocalPb.current
    Column(Modifier.fillMaxSize().background(c.bg).clickable(remember { MutableInteractionSource() }, indication = null, onClick = {}).padding(PbSpace.s6),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        PassbookMark(72.dp)
        Gap(PbSpace.s5)
        T("Passbook is locked", PbType.heading)
        Gap(PbSpace.s1)
        T("Use your fingerprint, face or screen lock.", PbType.body, c.inkMuted)
        Gap(PbSpace.s6)
        PrimaryButton("Unlock", onUnlock)
    }
}

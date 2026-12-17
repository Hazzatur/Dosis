package com.hazzatur.dosis.ui.lock

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import kotlinx.coroutines.launch

/** The MainActivity's lock controller; null outside MainActivity (previews, other activities). */
val LocalAppLock = staticCompositionLocalOf<AppLockController?> { null }

/**
 * App lock for MainActivity only. Alarms (AlarmActivity), notification actions, the widget and everything the
 * reminder path does never go through here.
 *
 * Authenticators: BIOMETRIC_WEAK or DEVICE_CREDENTIAL. This is the one combination androidx.biometric supports on
 * every API level (STRONG|CREDENTIAL is unsupported on API 28–29, CREDENTIAL alone below 30), and no crypto is
 * involved, so Class 2 biometrics are fine. On API 26–27 the library would show its own fingerprint dialog, which
 * needs an AppCompat theme (Dosis has none), so there we use the system confirm-credential screen instead.
 *
 * Must be created in Activity.onCreate (it registers an activity-result launcher and the prompt's fragment host).
 */
class AppLockController(private val activity: FragmentActivity) {
    companion object {
        /** One per process: a cold start is locked, an activity re-creation is not. */
        val session = LockSession()
        private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    }

    /** Compose mirror of [LockSession.unlocked]. */
    var unlocked by mutableStateOf(session.unlocked)
        private set

    /** Last prompt error to show on the lock screen (system text, never health data). */
    var message by mutableStateOf<String?>(null)
        private set

    private val keyguard = activity.getSystemService(KeyguardManager::class.java)

    private val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = succeeded()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val quiet = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                failed(if (quiet) null else errString.toString())
            }
            // onAuthenticationFailed (one bad finger) keeps the prompt open: nothing to do.
        },
    )

    private val credentialLauncher: ActivityResultLauncher<android.content.Intent> =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == Activity.RESULT_OK) succeeded() else failed(null)
        }

    private fun useBiometricPrompt(): Boolean = Build.VERSION.SDK_INT >= 28 &&
        runCatching { BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) }.getOrNull() ==
        BiometricManager.BIOMETRIC_SUCCESS

    /** True when the phone has something to unlock with (a fingerprint/face or a PIN, pattern or password). */
    fun canLock(): Boolean = useBiometricPrompt() || runCatching { keyguard?.isDeviceSecure == true }.getOrDefault(false)

    fun authenticate(purpose: AuthPurpose) {
        message = null
        session.pendingPurpose = purpose
        session.authInProgress = true
        val title = activity.getString(if (purpose == AuthPurpose.ENABLE) R.string.lock_enable_prompt_title else R.string.lock_prompt_title)
        val subtitle = activity.getString(R.string.lock_prompt_subtitle)
        if (useBiometricPrompt()) {
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(AUTHENTICATORS) // no negative button: device credential is the fallback
                .setConfirmationRequired(false)
                .build()
            if (runCatching { prompt.authenticate(info) }.isSuccess) return
        }
        val intent = runCatching {
            @Suppress("DEPRECATION")
            keyguard?.createConfirmDeviceCredentialIntent(title, subtitle)
        }.getOrNull()
        if (intent != null && runCatching { credentialLauncher.launch(intent) }.isSuccess) return
        session.authInProgress = false
        session.pendingPurpose = null
        message = activity.getString(R.string.lock_no_device_lock)
    }

    private fun succeeded() {
        val purpose = session.pendingPurpose
        session.onUnlocked()
        unlocked = true
        message = null
        if (purpose == AuthPurpose.ENABLE) setLock(true)
    }

    /** Saves the setting, then redraws the widget: it hides names while the lock is on, and an idle widget only
     *  redraws when asked. */
    private fun setLock(on: Boolean) {
        val g = activity.graph
        g.scope.launch {
            runCatching { g.settings.setAppLock(on) }
            runCatching { g.widgets.refresh() }
        }
    }

    private fun failed(msg: String?) {
        session.authInProgress = false
        session.pendingPurpose = null
        message = msg
    }

    /** The phone lost its screen lock while Dosis was locked: turn the lock off rather than shut the user out. */
    fun turnOffAndContinue() {
        session.onUnlocked()
        unlocked = true
        setLock(false)
    }

    fun disable() {
        setLock(false)
    }

    fun onStart() {
        session.onForeground(SystemClock.elapsedRealtime())
        unlocked = session.unlocked
    }

    fun onStop(changingConfigurations: Boolean) {
        session.onBackground(SystemClock.elapsedRealtime(), changingConfigurations)
    }
}

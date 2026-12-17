package com.hazzatur.dosis.platform

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.hazzatur.dosis.R
import com.hazzatur.dosis.ui.lock.AppLockController
import kotlinx.coroutines.CompletableDeferred

/**
 * v0.8 Show connect code: asks for the phone's screen lock (PIN, pattern, password; the system screen may offer a
 * fingerprint) before the code is shown, whenever `KeyguardManager.isDeviceSecure`, app lock on or off (advice-platform
 * 10, redteam H4). The system confirm-credential screen, like AppLock's fallback; no BiometricPrompt (that needs its
 * fragment host from onCreate) and AppLockController is not changed.
 *
 * Call it OUTSIDE the confirm and code dialogs (ShowConnectCodeEntry does): the credential screen stops MainActivity,
 * and a launcher registered in a dialog that closes on ON_STOP would lose its result. While the screen is up the app
 * lock session is told it's our own prompt ([LockSession.authInProgress]), so coming back doesn't lock Dosis again;
 * MainActivity.onStart clears the flag as always.
 *
 * The returned launcher resumes with true when confirmed or when the phone has no screen lock, false when refused,
 * cancelled, or when the screen can't be shown (fail closed).
 */
@Composable
fun rememberDeviceCredentialConfirm(): suspend () -> Boolean {
    val context = LocalContext.current
    val title = stringResource(R.string.show_code_auth_title)
    val subtitle = stringResource(R.string.show_code_auth_subtitle)
    val pending = remember { arrayOfNulls<CompletableDeferred<Boolean>>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        AppLockController.session.authInProgress = false
        pending[0]?.complete(res.resultCode == Activity.RESULT_OK)
        pending[0] = null
    }
    return remember(launcher, context, title, subtitle) {
        suspend { confirm(context.getSystemService(KeyguardManager::class.java), title, subtitle, pending, launcher) }
    }
}

private suspend fun confirm(
    keyguard: KeyguardManager?,
    title: String,
    subtitle: String,
    pending: Array<CompletableDeferred<Boolean>?>,
    launcher: ActivityResultLauncher<Intent>,
): Boolean {
    val secure = runCatching { keyguard?.isDeviceSecure }.getOrNull() ?: return false
    if (!secure) return true
    val intent: Intent = runCatching {
        @Suppress("DEPRECATION")
        keyguard?.createConfirmDeviceCredentialIntent(title, subtitle)
    }.getOrNull() ?: return false
    val result = CompletableDeferred<Boolean>()
    pending[0]?.complete(false)
    pending[0] = result
    AppLockController.session.authInProgress = true
    if (runCatching { launcher.launch(intent) }.isFailure) {
        AppLockController.session.authInProgress = false
        pending[0] = null
        return false
    }
    return try {
        result.await()
    } finally {
        if (pending[0] === result) pending[0] = null
    }
}

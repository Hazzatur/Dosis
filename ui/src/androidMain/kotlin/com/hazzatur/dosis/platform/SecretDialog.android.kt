package com.hazzatur.dosis.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy

actual fun secretDialogProperties(): DialogProperties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)

@Composable
actual fun SecretWindowEffects() {
    val view = LocalView.current
    val activity = LocalContext.current.findActivity()
    // MainActivity allows recents screenshots exactly when the app lock is off; restore that rule on dispose.
    // Unknown (settings not loaded yet) restores "off" (no thumbnail): the private side.
    val appLock = LocalServices.current.settings.flow.collectAsState(initial = null).value?.appLockEnabled
    val appLockNow = rememberUpdatedState(appLock)
    DisposableEffect(view, activity) {
        val windows = listOfNotNull((view.parent as? DialogWindowProvider)?.window, activity?.window).distinct()
        val saved = windows.map { it to it.attributes.screenBrightness }
        windows.forEach { it.setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL) }
        val keptOn = view.keepScreenOn
        view.keepScreenOn = true
        if (Build.VERSION.SDK_INT >= 33) runCatching { activity?.setRecentsScreenshotEnabled(false) }
        if (Build.VERSION.SDK_INT >= 34) runCatching { view.rootView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES) }
        onDispose {
            saved.forEach { (w, b) -> w.setBrightness(b) }
            view.keepScreenOn = keptOn
            if (Build.VERSION.SDK_INT >= 33) runCatching { activity?.setRecentsScreenshotEnabled(appLockNow.value == false) }
        }
    }
}

private fun Window.setBrightness(value: Float) {
    runCatching { attributes = attributes.apply { screenBrightness = value } }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

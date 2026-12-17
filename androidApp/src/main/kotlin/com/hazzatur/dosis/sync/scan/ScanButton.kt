package com.hazzatur.dosis.sync.scan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hazzatur.dosis.R

/** What the row under the button says. */
private enum class ScanNote { NONE, DENIED, DENIED_FOREVER, READ }

/**
 * "Scan QR code" in the sync connect dialog (Android only, through SettingsSlots). Shown only when the device has a
 * camera. The CAMERA permission is asked only when tapped; when it was denied for good the row offers the app's
 * settings page. Paste and typing always stay available. [onCode] gets an accepted code ([ScannedCode]); the dialog
 * fills its fields with it exactly like a paste and never advances by itself.
 */
@Composable
fun ScanConnectCodeButton(enabled: Boolean, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    if (!hasCamera) return

    var open by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf(ScanNote.NONE) }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        note = when {
            granted -> { open = true; ScanNote.NONE }
            context.findActivity()?.let { a -> !a.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) } == true -> ScanNote.DENIED_FOREVER
            else -> ScanNote.DENIED
        }
    }
    // Back from the app's settings page (or "Only this time" expired): re-check, never ask by itself.
    LifecycleResumeEffect(Unit) {
        if (context.cameraGranted() && (note == ScanNote.DENIED || note == ScanNote.DENIED_FOREVER)) note = ScanNote.NONE
        onPauseOrDispose { }
    }

    OutlinedButton(
        onClick = {
            // Checked on every tap: a one-time grant expires.
            if (context.cameraGranted()) { note = ScanNote.NONE; open = true } else request.launch(Manifest.permission.CAMERA)
        },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.scan_button))
    }
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    when (note) {
        ScanNote.NONE -> {}
        ScanNote.DENIED -> Text(stringResource(R.string.scan_permission_denied), style = MaterialTheme.typography.bodySmall, modifier = live)
        ScanNote.DENIED_FOREVER -> {
            Text(stringResource(R.string.scan_permission_off), style = MaterialTheme.typography.bodySmall, modifier = live)
            TextButton(onClick = { context.openAppSettings() }) { Text(stringResource(R.string.scan_open_settings)) }
        }
        ScanNote.READ -> Text(
            stringResource(R.string.scan_code_read),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = live,
        )
    }

    if (open) {
        ScanDialog(
            onDismiss = { open = false },
            onCode = { code ->
                open = false
                note = ScanNote.READ
                onCode(code)
            },
        )
    }
}

private fun Context.cameraGranted(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.openAppSettings() {
    runCatching {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

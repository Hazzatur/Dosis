package com.hazzatur.dosis.platform

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hazzatur.dosis.R
import com.hazzatur.dosis.backup.AutoBackupFolderRow
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.sync.scan.ScanConnectCodeButton
import com.hazzatur.dosis.ui.lock.LockSettings
import com.hazzatur.dosis.ui.settings.CustomSoundButton
import com.hazzatur.dosis.ui.setup.CheckRow
import com.hazzatur.dosis.ui.setup.PhoneChecks
import com.hazzatur.dosis.widget.WidgetSettings
import kotlinx.coroutines.launch

// Owner: lead (A6). The Android-only rows of Settings, exactly as v0.4 drew them inside SettingsScreen/DataExtras.
object AndroidSettingsSlots : SettingsSlots {
    @Composable
    override fun ReliabilityChecks() {
        val context = LocalContext.current
        val g = context.graph
        var refresh by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
        val style = g.settings.flow.collectAsState(initial = null).value?.reminderStyle ?: ReminderStyle.ALARM
        val checks = remember(refresh, style) { PhoneChecks.all(context, style) }
        checks.forEach { c ->
            CheckRow(c.ok, stringResource(c.label)) {
                c.fix(context)
                if (c.kind == PhoneChecks.Kind.ALARM_VOLUME) refresh++
            }
        }
    }

    @Composable
    override fun ReliabilityLinks() {
        val context = LocalContext.current
        TextButton(onClick = { PhoneChecks.openDontKillMyApp(context) }) { Text(stringResource(R.string.rel_dontkill)) }
    }

    @Composable
    override fun AfterAppearance() {
        WidgetSettings()
        LockSettings()
    }

    @Composable
    override fun SoundRows(settings: AppSettings) {
        val s = settings
        val context = LocalContext.current
        val g = context.graph
        val scope = rememberCoroutineScope()
        val ringtonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == Activity.RESULT_OK) {
                val uri: Uri? = if (Build.VERSION.SDK_INT >= 33)
                    res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
                else @Suppress("DEPRECATION") res.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                scope.launch {
                    g.settings.setSound(s.reminderStyle, uri?.toString(), s.vibrate)
                    g.notifications.ensureChannels()
                    g.scheduler.reconcile()
                }
            }
        }
        val defaultSoundName = stringResource(R.string.sound_default)
        val soundName = remember(s.soundUri, s.reminderStyle, defaultSoundName) {
            s.soundUri?.let { runCatching { RingtoneManager.getRingtone(context, Uri.parse(it))?.getTitle(context) }.getOrNull() }
                ?: defaultSoundName
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_sound), style = MaterialTheme.typography.bodyLarge)
                Text(soundName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = {
                val type = if (s.reminderStyle == ReminderStyle.ALARM) RingtoneManager.TYPE_ALARM or RingtoneManager.TYPE_NOTIFICATION
                else RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM
                ringtonePicker.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, type)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, s.soundUri?.let(Uri::parse))
                })
            }) { Text(stringResource(R.string.change)) }
        }
        CustomSoundButton(s)
    }

    @Composable
    override fun BackupExtras(enabled: Boolean) {
        AutoBackupFolderRow(enabled = enabled)
    }

    @Composable
    override fun ConnectScan(enabled: Boolean, onCode: (String) -> Unit) {
        ScanConnectCodeButton(enabled = enabled, onCode = onCode)
    }

    /** v0.8 Show connect code: the phone's screen lock first, whenever it has one (ConfirmOwner.kt). */
    @Composable
    override fun rememberConfirmOwner(): (suspend () -> Boolean)? = rememberDeviceCredentialConfirm()
}

package com.hazzatur.dosis.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.reminders.CustomSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface SoundUi {
    data object Idle : SoundUi
    data object Working : SoundUi
    data class Done(val uri: String, val title: String, val long: Boolean) : SoundUi
    data class Error(val message: String) : SoundUi
}

/**
 * "Use a sound file…" (API 29+; hidden below). Copies the picked file into the shared Notifications/Dosis folder
 * so the system can play it, then switches the reminder channel to it.
 */
@Composable
fun CustomSoundButton(s: AppSettings) {
    if (Build.VERSION.SDK_INT < 29) return
    val context = LocalContext.current
    val g = context.graph
    val scope = rememberCoroutineScope()
    var ui by remember { mutableStateOf<SoundUi>(SoundUi.Idle) }

    val tooLarge = stringResource(R.string.sound_file_too_large)
    val notAudio = stringResource(R.string.sound_file_not_audio)
    val failed = stringResource(R.string.sound_file_failed)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ui = SoundUi.Working
        scope.launch {
            val res = runCatching { withContext(Dispatchers.IO) { CustomSound.import(context, uri) } }
                .getOrElse { CustomSound.Result.Failed(it::class.simpleName ?: "error") }
            ui = when (res) {
                is CustomSound.Result.Ok -> {
                    // Read the latest settings: style/vibrate may have changed since this composition.
                    val cur = g.settings.current()
                    g.settings.setSound(cur.reminderStyle, res.uri.toString(), cur.vibrate)
                    g.notifications.ensureChannels()
                    g.scheduler.reconcile()
                    SoundUi.Done(res.uri.toString(), res.title, (res.durationMs ?: 0L) > CustomSound.LONG_SOUND_MS)
                }
                CustomSound.Result.TooLarge -> SoundUi.Error(tooLarge)
                CustomSound.Result.NotAudio -> SoundUi.Error(notAudio)
                is CustomSound.Result.Failed -> SoundUi.Error(failed)
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = { picker.launch(arrayOf("audio/*", "application/ogg")) },
                enabled = ui != SoundUi.Working,
            ) {
                Icon(Icons.Filled.AudioFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sound_from_file))
            }
            if (ui == SoundUi.Working) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
        Text(
            stringResource(R.string.sound_from_file_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        when (val u = ui) {
            // Hide the confirmation once another sound has been chosen in the row above.
            is SoundUi.Done -> if (s.soundUri == u.uri) {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(
                        stringResource(R.string.sound_file_set, u.title),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (u.long) {
                        Text(
                            stringResource(R.string.sound_file_long),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { scope.launch { g.notifications.showTest() } }) {
                        Text(stringResource(R.string.test_notification))
                    }
                }
            }
            is SoundUi.Error -> Text(
                u.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            else -> {}
        }
    }
}

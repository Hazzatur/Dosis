package com.hazzatur.dosis.backup

import android.content.SharedPreferences
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Settings → Data: "Automatic backup to a folder" (default off). On: warn that the files are plain health data,
 * pick a folder (persistable permission), schedule [AutoBackupWorker] daily and run it once now. Off: cancel the
 * work and release the permission; files already in the folder stay. Status (last success / last error) shows here.
 */
@Composable
fun AutoBackupFolderRow(enabled: Boolean = true) {
    val context = LocalContext.current
    val g = context.graph
    val scope = rememberCoroutineScope()
    val settings by g.settings.flow.collectAsState(initial = null)
    val folder = settings?.autoBackupFolder
    val status = remember { FolderBackupStatus(context) }
    var statusTick by remember { mutableIntStateOf(0) }
    var warn by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<Int?>(null) }
    var folderName by remember { mutableStateOf<String?>(null) }

    DisposableEffect(status) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> statusTick++ }
        status.register(listener)
        onDispose { status.unregister(listener) }
    }
    LaunchedEffect(folder) {
        folderName = folder?.let { f -> withContext(Dispatchers.IO) { FolderBackup.displayName(context, Uri.parse(f)) } }
        // Self-heal: make sure the daily work exists while the feature is on (KEEP never moves it).
        if (folder != null) runCatching { AutoBackupWorker.schedule(context) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching { FolderBackup.takeAccess(context, uri) }.isSuccess
            if (!ok) {
                note = R.string.autobackup_pick_failed
                return@launch
            }
            val old = folder
            g.settings.setAutoBackupFolder(uri.toString())
            if (old != null && old != uri.toString()) FolderBackup.releaseAccess(context, Uri.parse(old))
            status.clear()
            note = null
            runCatching {
                AutoBackupWorker.schedule(context)
                AutoBackupWorker.runNow(context)
            }
        }
    }

    fun turnOff() {
        scope.launch {
            runCatching { AutoBackupWorker.cancel(context) }
            folder?.let { FolderBackup.releaseAccess(context, Uri.parse(it)) }
            g.settings.setAutoBackupFolder(null)
            status.clear()
            note = R.string.autobackup_turned_off
        }
    }

    val on = folder != null
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(
                value = on, enabled = enabled, role = Role.Switch,
                onValueChange = { want -> if (want) warn = true else turnOff() },
            ).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.autobackup_title), style = MaterialTheme.typography.bodyLarge)
                if (!on) {
                    Text(
                        stringResource(R.string.autobackup_off_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(checked = on, onCheckedChange = null, enabled = enabled)
        }
        if (on) {
            Text(
                folderName?.let { stringResource(R.string.autobackup_folder, it) } ?: stringResource(R.string.autobackup_folder_unknown),
                style = MaterialTheme.typography.bodySmall,
            )
            // Re-read on every status change (statusTick) without holding stale values.
            val last = remember(statusTick, folder) { status.lastSuccessAt }
            val error = remember(statusTick, folder) { status.lastError }
            val lastText = last?.let {
                stringResource(R.string.autobackup_last, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)))
            }
            Text(
                lastText ?: stringResource(R.string.autobackup_pending),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (error != null) {
                Text(
                    stringResource(
                        when (error) {
                            FolderBackupStatus.NO_ACCESS -> R.string.autobackup_err_no_access
                            FolderBackupStatus.FOLDER_MISSING -> R.string.autobackup_err_missing
                            else -> R.string.autobackup_err_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row {
                TextButton(onClick = { picker.launch(null) }, enabled = enabled) { Text(stringResource(R.string.autobackup_change)) }
                TextButton(onClick = { runCatching { AutoBackupWorker.runNow(context) } }, enabled = enabled) {
                    Text(stringResource(R.string.autobackup_now))
                }
            }
        }
        note?.let {
            Text(it.let { id -> stringResource(id) }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }

    if (warn) {
        AlertDialog(
            onDismissRequest = { warn = false },
            title = { Text(stringResource(R.string.autobackup_warn_title)) },
            text = { Text(pluralStringResource(R.plurals.autobackup_warn_body, AutoBackupWorker.KEEP, AutoBackupWorker.KEEP)) },
            confirmButton = {
                TextButton(onClick = {
                    warn = false
                    picker.launch(null)
                }) { Text(stringResource(R.string.autobackup_pick)) }
            },
            dismissButton = { TextButton(onClick = { warn = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

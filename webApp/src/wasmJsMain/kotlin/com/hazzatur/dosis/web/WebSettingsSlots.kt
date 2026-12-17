package com.hazzatur.dosis.web

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.web_delete_body
import com.hazzatur.dosis.ui.res.web_delete_confirm
import com.hazzatur.dosis.ui.res.web_delete_failed
import com.hazzatur.dosis.ui.res.web_delete_title
import com.hazzatur.dosis.ui.res.web_no_app_lock
import com.hazzatur.dosis.ui.res.web_notifications_allow
import com.hazzatur.dosis.ui.res.web_notifications_blocked
import com.hazzatur.dosis.ui.res.web_notifications_off
import com.hazzatur.dosis.ui.res.web_notifications_on
import com.hazzatur.dosis.ui.res.web_notifications_title
import com.hazzatur.dosis.ui.res.web_reload
import com.hazzatur.dosis.ui.res.web_section_browser
import com.hazzatur.dosis.ui.res.web_storage_not_persisted
import com.hazzatur.dosis.ui.res.web_storage_persisted
import com.hazzatur.dosis.ui.res.web_storage_title
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The web-only rows of Settings: notifications and storage (reliability), and the "This browser" section. */
class WebSettingsSlots(private val services: WebServices) : SettingsSlots {
    @Composable
    override fun ReliabilityChecks() {
        var refresh by remember { mutableIntStateOf(0) }
        val permission = remember(refresh) { notificationPermission() }
        val scope = rememberCoroutineScope()
        Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.web_notifications_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(
                    when (permission) {
                        "granted" -> Res.string.web_notifications_on
                        "denied" -> Res.string.web_notifications_blocked
                        else -> Res.string.web_notifications_off
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (permission == "default") OutlinedButton(onClick = {
                scope.launch {
                    runCatching { requestNotificationPermission().await<JsString>() }
                    refresh++
                }
            }) { Text(stringResource(Res.string.web_notifications_allow)) }

            var persisted by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(Unit) { persisted = runCatching { storagePersisted().await<JsBoolean>().toBoolean() }.getOrDefault(false) }
            Text(stringResource(Res.string.web_storage_title), style = MaterialTheme.typography.titleSmall)
            persisted?.let {
                Text(
                    stringResource(if (it) Res.string.web_storage_persisted else Res.string.web_storage_not_persisted),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    @Composable
    override fun AfterAppearance() {
        var confirm by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var working by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        SectionTitle(stringResource(Res.string.web_section_browser))
        DosisCard {
            Text(stringResource(Res.string.web_no_app_lock), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = { confirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(Res.string.web_delete_title)) }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { if (!working) confirm = false },
            title = { Text(stringResource(Res.string.web_delete_title)) },
            text = { Text(stringResource(Res.string.web_delete_body)) },
            confirmButton = {
                Button(
                    enabled = !working,
                    onClick = {
                        working = true
                        scope.launch {
                            val ok = runCatching { Boot.deleteEverything() }.getOrDefault(false)
                            if (ok) reloadPage() else { failed = true; confirm = false }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(Res.string.web_delete_confirm)) }
            },
            dismissButton = { TextButton(enabled = !working, onClick = { confirm = false }) { Text(stringResource(Res.string.cancel)) } },
        )
        if (failed) AlertDialog(
            onDismissRequest = {},
            text = { Text(stringResource(Res.string.web_delete_failed)) },
            confirmButton = { Button(onClick = ::reloadPage) { Text(stringResource(Res.string.web_reload)) } },
        )
    }
}

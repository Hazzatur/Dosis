package com.hazzatur.dosis.ui.lock

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import kotlinx.coroutines.launch

/** Settings → Privacy: app lock + what the alarm screen shows over the lock screen. */
@Composable
fun LockSettings() {
    val context = LocalContext.current
    val g = context.graph
    val s by g.settings.flow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()
    val lock = LocalAppLock.current
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }
    val canLock = remember(resumes) { lock?.canLock() ?: false }

    SectionTitle(stringResource(R.string.lock_section))
    DosisCard {
        if (lock != null) {
            // Turning it on needs a successful unlock first (proves the user can get back in); turning it off
            // is always allowed. A phone without any screen lock can't turn it on.
            val enabled = s.appLockEnabled || canLock
            Row(
                Modifier.fillMaxWidth().toggleable(
                    value = s.appLockEnabled, enabled = enabled, role = Role.Switch,
                    onValueChange = { on -> if (on) lock.authenticate(AuthPurpose.ENABLE) else lock.disable() },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.lock_app), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = s.appLockEnabled, onCheckedChange = null, enabled = enabled)
            }
            Text(
                stringResource(if (!s.appLockEnabled && !canLock) R.string.lock_no_device_lock else R.string.lock_app_help),
                style = MaterialTheme.typography.bodySmall,
                color = if (!s.appLockEnabled && !canLock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            lock.message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.size(12.dp))
        }

        Text(stringResource(R.string.lock_alarm_shows), style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup().padding(top = 4.dp)) {
            listOf(true to R.string.lock_alarm_names, false to R.string.lock_alarm_count).forEach { (names, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = s.lockScreenShowsNames == names, role = Role.RadioButton,
                        onClick = { scope.launch { g.settings.setLockScreenShowsNames(names) } },
                    ).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.lockScreenShowsNames == names, onClick = null)
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        Text(
            stringResource(if (s.appLockEnabled && s.lockScreenShowsNames) R.string.lock_alarm_forced else R.string.lock_alarm_help),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

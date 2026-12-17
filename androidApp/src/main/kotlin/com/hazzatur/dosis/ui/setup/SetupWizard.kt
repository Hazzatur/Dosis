package com.hazzatur.dosis.ui.setup

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.ui.setup.PhoneChecks.Kind
import com.hazzatur.dosis.ui.theme.LocalStatusColors
import kotlinx.coroutines.launch

private enum class Step(val kind: Kind? = null) {
    WELCOME, NOTIFICATIONS(Kind.NOTIFICATIONS), STYLE, EXACT(Kind.EXACT), BATTERY(Kind.BATTERY),
    FULL_SCREEN(Kind.FULL_SCREEN), VOLUME(Kind.ALARM_VOLUME), XIAOMI_AUTOSTART(Kind.XIAOMI_AUTOSTART),
    XIAOMI_LOCK(Kind.XIAOMI_LOCK), TEST, DONE,
}

/**
 * One step per thing that can stop a reminder from ringing. Shown on first launch and from
 * Settings → "Run setup again". Every step can be skipped; nothing here blocks using the app.
 */
@Composable
fun SetupWizard(firstRun: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val g = context.graph
    val scope = rememberCoroutineScope()
    // v0.7: a fresh install never sees the "Who are these medicines for?" prompt (plan §6, RT C2): on a joining phone
    // it would rename the household's default person. Upgrades from v0.6 are already onboarded, so they keep it.
    LaunchedEffect(firstRun) { if (firstRun) runCatching { g.settings.setPersonPromptDone(true) } }
    val style = g.settings.flow.collectAsState(initial = null).value?.reminderStyle ?: return
    val alarm = style == ReminderStyle.ALARM

    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val checks = remember(refresh, style) { PhoneChecks.all(context, style).associateBy { it.kind } }

    // Exact alarms are granted automatically in most builds: only ask if they weren't at the start.
    val exactAtStart = rememberSaveable { PhoneChecks.exactAlarms(context) }
    // Xiaomi permissions that can't be read: the user ticks them off by hand.
    var autostartConfirmed by rememberSaveable { mutableStateOf(false) }
    var lockConfirmed by rememberSaveable { mutableStateOf(false) }

    fun okOf(kind: Kind): Boolean? {
        val c = checks[kind] ?: return null
        return c.ok ?: when (kind) {
            Kind.XIAOMI_AUTOSTART -> autostartConfirmed
            Kind.XIAOMI_LOCK -> lockConfirmed
            else -> null
        }
    }

    val steps = Step.entries.filter { st ->
        when (st) {
            Step.EXACT -> Kind.EXACT in checks && !exactAtStart
            else -> st.kind == null || st.kind in checks
        }
    }
    var chosen by rememberSaveable { mutableStateOf(Step.WELCOME) }
    // A step can disappear (e.g. switching to notification style drops the volume step): fall back to the one before.
    val current = if (chosen in steps) chosen else steps.last { it.ordinal < chosen.ordinal }
    val index = steps.indexOf(current)
    fun go(delta: Int) { chosen = steps[(index + delta).coerceIn(0, steps.lastIndex)] }

    BackHandler(enabled = index > 0 || !firstRun) { if (index > 0) go(-1) else onClose() }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh++
        val activity = context.findActivity()
        // Denied for good (or the dialog can't be shown any more): the app's notification page is the only way.
        if (!granted && Build.VERSION.SDK_INT >= 33 && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
        ) PhoneChecks.openNotificationSettings(context)
    }
    fun fix(kind: Kind) {
        if (kind == Kind.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33 && !g.notifications.canPost()) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else checks[kind]?.fix?.invoke(context)
        refresh++
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.setup_step_of, index + 1, steps.size),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (firstRun) TextButton(onClick = onClose) { Text(stringResource(R.string.setup_skip_all)) }
                else IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.setup_close)) }
            }
            LinearProgressIndicator(progress = { (index + 1f) / steps.size }, modifier = Modifier.fillMaxWidth())

            key(current) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (current) {
                        Step.WELCOME -> Header(Icons.Filled.Medication, R.string.setup_welcome_title, R.string.setup_welcome_body, null)

                        Step.NOTIFICATIONS -> {
                            val ok = okOf(Kind.NOTIFICATIONS)
                            Header(Icons.Filled.Notifications, R.string.setup_notif_title, R.string.setup_notif_body, ok)
                            if (ok == false) Button(onClick = { fix(Kind.NOTIFICATIONS) }) { Text(stringResource(R.string.setup_allow)) }
                        }

                        Step.STYLE -> {
                            Header(Icons.Filled.Alarm, R.string.setup_style_title, R.string.setup_style_body, null)
                            StyleOption(alarm, R.string.style_alarm, R.string.style_alarm_help, recommended = true) {
                                if (!alarm) scope.launch { applyStyle(context, ReminderStyle.ALARM) }
                            }
                            StyleOption(!alarm, R.string.style_notification, R.string.style_notification_help, recommended = false) {
                                if (alarm) scope.launch { applyStyle(context, ReminderStyle.NOTIFICATION) }
                            }
                        }

                        Step.EXACT -> FixStep(Icons.Filled.Schedule, R.string.setup_exact_title, R.string.setup_exact_body,
                            okOf(Kind.EXACT), R.string.setup_open_setting) { fix(Kind.EXACT) }

                        Step.BATTERY -> FixStep(Icons.Filled.BatteryAlert, R.string.setup_battery_title, R.string.setup_battery_body,
                            okOf(Kind.BATTERY), R.string.setup_allow) { fix(Kind.BATTERY) }

                        Step.FULL_SCREEN -> FixStep(Icons.Filled.Fullscreen, R.string.setup_fullscreen_title, R.string.setup_fullscreen_body,
                            okOf(Kind.FULL_SCREEN), R.string.setup_open_setting) { fix(Kind.FULL_SCREEN) }

                        Step.VOLUME -> {
                            Header(Icons.AutoMirrored.Filled.VolumeUp, R.string.setup_volume_title, R.string.setup_volume_body, okOf(Kind.ALARM_VOLUME))
                            AlarmVolumeSlider(refresh) { refresh++ }
                        }

                        Step.XIAOMI_AUTOSTART -> {
                            FixStep(Icons.Filled.RestartAlt, R.string.setup_autostart_title, R.string.setup_autostart_body,
                                okOf(Kind.XIAOMI_AUTOSTART), R.string.setup_autostart_open, alwaysShowButton = true) { fix(Kind.XIAOMI_AUTOSTART) }
                            if (checks[Kind.XIAOMI_AUTOSTART]?.ok == null) ConfirmRow(autostartConfirmed) { autostartConfirmed = it }
                        }

                        Step.XIAOMI_LOCK -> {
                            FixStep(Icons.Filled.ScreenLockPortrait, R.string.setup_lock_title, R.string.setup_lock_body,
                                okOf(Kind.XIAOMI_LOCK), R.string.setup_lock_open, alwaysShowButton = true) { fix(Kind.XIAOMI_LOCK) }
                            if (checks[Kind.XIAOMI_LOCK]?.ok == null) ConfirmRow(lockConfirmed) { lockConfirmed = it }
                        }

                        Step.TEST -> TestStep(alarm)

                        Step.DONE -> {
                            val all = checks.values.toList()
                            val allOk = all.all { okOf(it.kind) == true }
                            Header(
                                if (allOk) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                if (allOk) R.string.setup_done_title else R.string.setup_done_title_pending,
                                if (allOk) R.string.setup_done_body else R.string.setup_done_pending, null,
                            )
                            Column {
                                all.forEach { c -> CheckRow(okOf(c.kind), stringResource(c.label)) { fix(c.kind) } }
                            }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) TextButton(onClick = { go(-1) }) { Text(stringResource(R.string.setup_back)) }
                Spacer(Modifier.weight(1f))
                if (current == Step.DONE) {
                    Button(onClick = onClose) { Text(stringResource(R.string.setup_finish)) }
                } else {
                    val pending = current.kind?.let { okOf(it) } == false
                    if (pending) OutlinedButton(onClick = { go(1) }) { Text(stringResource(R.string.setup_skip_step)) }
                    else Button(onClick = { go(1) }) { Text(stringResource(R.string.setup_next)) }
                }
            }
        }
    }
}

private suspend fun applyStyle(context: Context, style: ReminderStyle) {
    val g = context.graph
    val s = g.settings.current()
    g.settings.setSound(style, null, s.vibrate)
    g.notifications.ensureChannels()
    g.scheduler.reconcile()
}

@Composable
private fun Header(icon: ImageVector, title: Int, body: Int, ok: Boolean?) {
    Box(
        Modifier.size(72.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
    Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (ok != null) StatusLine(ok)
}

@Composable
private fun FixStep(
    icon: ImageVector, title: Int, body: Int, ok: Boolean?, action: Int,
    alwaysShowButton: Boolean = false, onFix: () -> Unit,
) {
    Header(icon, title, body, ok)
    if (ok != true || alwaysShowButton) {
        if (ok == true) OutlinedButton(onClick = onFix) { Text(stringResource(action)) }
        else Button(onClick = onFix) { Text(stringResource(action)) }
    }
}

@Composable
private fun StatusLine(ok: Boolean) {
    val status = LocalStatusColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning, null, tint = if (ok) status.taken else status.overdue)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(if (ok) R.string.setup_all_set else R.string.setup_not_yet),
            style = MaterialTheme.typography.titleSmall, color = if (ok) status.taken else status.overdue,
        )
    }
}

@Composable
private fun ConfirmRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        Text(stringResource(R.string.setup_unknown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = onChange)
            Text(stringResource(R.string.setup_confirm), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun StyleOption(selected: Boolean, title: Int, help: Int, recommended: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.padding(start = 4.dp)) {
                Text(
                    stringResource(title) + if (recommended) " · " + stringResource(R.string.setup_recommended) else "",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(stringResource(help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AlarmVolumeSlider(refresh: Int, onChanged: () -> Unit) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) }
    val min = remember { if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_ALARM) else 0 }
    var level by remember(refresh) { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_ALARM).toFloat()) }
    Column {
        Text(stringResource(R.string.setup_volume_label), style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = level,
                onValueChange = { v ->
                    level = v
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, v.toInt(), AudioManager.FLAG_PLAY_SOUND) }
                },
                onValueChangeFinished = onChanged,
                valueRange = min.toFloat()..max.toFloat(),
                steps = (max - min - 1).coerceAtLeast(0),
                // At the lowest level the thumb sits in the back-gesture zone: dragging it must not go back a step.
                modifier = Modifier.weight(1f).systemGestureExclusion(),
            )
            Text("${level.toInt()}/$max", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
        }
        if (!PhoneChecks.isLoudEnough(level.toInt(), max)) {
            Text(stringResource(R.string.setup_volume_low), style = MaterialTheme.typography.bodySmall, color = LocalStatusColors.current.overdue)
        }
    }
}

@Composable
private fun TestStep(alarm: Boolean) {
    val context = LocalContext.current
    val g = context.graph
    val scope = rememberCoroutineScope()
    var scheduled by rememberSaveable { mutableStateOf(false) }
    Header(Icons.Filled.NotificationsActive, R.string.setup_test_title,
        if (alarm) R.string.setup_test_body_alarm else R.string.setup_test_body_notif, null)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { scope.launch { g.notifications.showTest() } }) { Text(stringResource(R.string.setup_test_now)) }
        OutlinedButton(onClick = { g.scheduler.scheduleTest(10_000); scheduled = true }) { Text(stringResource(R.string.setup_test_later)) }
    }
    if (scheduled) Text(stringResource(R.string.setup_test_scheduled), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    Text(stringResource(R.string.setup_test_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { PhoneChecks.openDontKillMyApp(context) }) { Text(stringResource(R.string.rel_dontkill)) }
}

/** A check with its status and a fix button. [ok] null = can't be checked automatically. */
@Composable
fun CheckRow(ok: Boolean?, label: String, onFix: () -> Unit) {
    val status = LocalStatusColors.current
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when (ok) { true -> Icons.Filled.CheckCircle; false -> Icons.Filled.Warning; null -> Icons.Filled.HelpOutline },
            contentDescription = stringResource(when (ok) { true -> R.string.ok; false -> R.string.needs_attention; null -> R.string.setup_unknown }),
            tint = when (ok) { true -> status.taken; false -> status.overdue; null -> MaterialTheme.colorScheme.onSurfaceVariant },
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (ok != true) TextButton(onClick = onFix) { Text(stringResource(if (ok == null) R.string.setup_open else R.string.fix)) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

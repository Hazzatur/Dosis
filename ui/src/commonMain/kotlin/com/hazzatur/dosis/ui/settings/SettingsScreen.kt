package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.data.ThemeMode
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.sync.SyncSection
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.report.DoctorReportEntry
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.about_body
import com.hazzatur.dosis.ui.res.disclaimer
import com.hazzatur.dosis.ui.res.every_n_min
import com.hazzatur.dosis.ui.res.export_backup
import com.hazzatur.dosis.ui.res.import_prescription
import com.hazzatur.dosis.ui.res.licenses_button
import com.hazzatur.dosis.ui.res.load_bundled
import com.hazzatur.dosis.ui.res.n_min
import com.hazzatur.dosis.ui.res.rel_next_alarm
import com.hazzatur.dosis.ui.res.rel_no_alarm
import com.hazzatur.dosis.ui.res.reliability_title
import com.hazzatur.dosis.ui.res.settings_about
import com.hazzatur.dosis.ui.res.settings_accent
import com.hazzatur.dosis.ui.res.settings_appearance
import com.hazzatur.dosis.ui.res.settings_data
import com.hazzatur.dosis.ui.res.settings_dynamic_color
import com.hazzatur.dosis.ui.res.settings_realert
import com.hazzatur.dosis.ui.res.settings_reminder_style
import com.hazzatur.dosis.ui.res.settings_reminders
import com.hazzatur.dosis.ui.res.settings_snooze
import com.hazzatur.dosis.ui.res.settings_temperature
import com.hazzatur.dosis.ui.res.settings_theme
import com.hazzatur.dosis.ui.res.settings_units
import com.hazzatur.dosis.ui.res.settings_vibrate
import com.hazzatur.dosis.ui.res.setup_run_again
import com.hazzatur.dosis.ui.res.style_alarm
import com.hazzatur.dosis.ui.res.style_alarm_help
import com.hazzatur.dosis.ui.res.style_notification
import com.hazzatur.dosis.ui.res.style_notification_help
import com.hazzatur.dosis.ui.res.test_notification
import com.hazzatur.dosis.ui.res.theme_dark
import com.hazzatur.dosis.ui.res.theme_light
import com.hazzatur.dosis.ui.res.theme_oled
import com.hazzatur.dosis.ui.res.theme_system
import com.hazzatur.dosis.ui.text.dateTimeText
import com.hazzatur.dosis.ui.theme.AccentPresets
import com.hazzatur.dosis.ui.theme.platformHasDynamicColor
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    onImport: () -> Unit,
    onLoadBundled: (() -> Unit)?,
    onExport: () -> Unit,
    onRunSetup: () -> Unit,
) {
    val services = LocalServices.current
    val slots = LocalSettingsSlots.current
    val store = services.settings
    val s by store.flow.collectAsState(initial = AppSettings())
    val scope = rememberCoroutineScope()

    fun applySound(style: ReminderStyle, uri: String?, vibrate: Boolean) = scope.launch {
        store.setSound(style, uri, vibrate)
        services.reminders.soundChanged()
    }

    // Settings → About → Open-source licenses replaces this whole column (its LazyColumn must not sit inside the
    // verticalScroll). The scroll state lives above the branch, so closing it lands on the About card again.
    val scroll = rememberScrollState()
    var licensesOpen by rememberSaveable { mutableStateOf(false) }
    if (licensesOpen) {
        LicensesScreen(contentPadding, onClose = { licensesOpen = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ReliabilityCard(onRunSetup)

        SectionTitle(stringResource(Res.string.settings_appearance))
        DosisCard {
            Text(stringResource(Res.string.settings_theme), style = MaterialTheme.typography.labelLarge)
            val modes = listOf(
                ThemeMode.SYSTEM to Res.string.theme_system, ThemeMode.LIGHT to Res.string.theme_light,
                ThemeMode.DARK to Res.string.theme_dark, ThemeMode.OLED to Res.string.theme_oled,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                modes.forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = s.themeMode == mode,
                        onClick = { scope.launch { store.setTheme(mode) } },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                    ) { Text(stringResource(label), maxLines = 1) }
                }
            }
            Spacer(Modifier.size(12.dp))
            Text(stringResource(Res.string.settings_accent), style = MaterialTheme.typography.labelLarge)
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentPresets.forEach { argb ->
                    val selected = !s.dynamicColor && s.accentArgb == argb
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(Color(argb.toInt()), CircleShape)
                            .then(if (selected) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), CircleShape) else Modifier)
                            .clickable(onClickLabel = stringResource(Res.string.settings_accent)) {
                                scope.launch { store.setDynamic(false); store.setAccent(argb) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(DosisIcons.Filled.Check, null, tint = Color.White)
                    }
                }
            }
            if (platformHasDynamicColor) {
                SwitchRow(stringResource(Res.string.settings_dynamic_color), s.dynamicColor) { scope.launch { store.setDynamic(it) } }
            }
        }

        // Android: widget settings + app lock (each draws its own section).
        slots.AfterAppearance()

        SectionTitle(stringResource(Res.string.settings_units))
        DosisCard {
            Text(stringResource(Res.string.settings_temperature), style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                listOf(TempUnit.C to "°C", TempUnit.F to "°F").forEachIndexed { i, (u, label) ->
                    SegmentedButton(selected = s.tempUnit == u, onClick = { scope.launch { store.setTempUnit(u) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }

        SectionTitle(stringResource(Res.string.settings_reminders))
        DosisCard {
            // Alarm vs notification style and vibration are Android concepts (alarm volume, battery saving, a
            // vibrating phone): computers keep their default and don't show them.
            if (services.platform.isAndroid) {
            Text(stringResource(Res.string.settings_reminder_style), style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                listOf(ReminderStyle.ALARM to Res.string.style_alarm, ReminderStyle.NOTIFICATION to Res.string.style_notification)
                    .forEachIndexed { i, (st, label) ->
                        SegmentedButton(selected = s.reminderStyle == st, onClick = { applySound(st, null, s.vibrate) },
                            shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(label)) }
                    }
            }
            Text(
                stringResource(if (s.reminderStyle == ReminderStyle.ALARM) Res.string.style_alarm_help else Res.string.style_notification_help),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.size(8.dp))
            }
            // Android: the system ringtone picker + the custom sound file.
            slots.SoundRows(s)
            if (services.platform.isAndroid) SwitchRow(stringResource(Res.string.settings_vibrate), s.vibrate) { applySound(s.reminderStyle, s.soundUri, it) }
            Spacer(Modifier.size(8.dp))
            Text(stringResource(Res.string.settings_realert), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { m ->
                    FilterChip(selected = s.realertMinutes == m, onClick = { scope.launch { store.setRealert(m, s.maxAlerts); services.reminders.reconcile() } },
                        label = { Text(stringResource(Res.string.every_n_min, m)) })
                }
            }
            Text(stringResource(Res.string.settings_snooze), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 30).forEach { m ->
                    FilterChip(selected = s.snoozeMinutes == m, onClick = { scope.launch { store.setSnooze(m) } },
                        label = { Text(stringResource(Res.string.n_min, m)) })
                }
            }
            Spacer(Modifier.size(8.dp))
            OutlinedButton(onClick = { scope.launch { services.reminders.showTest() } }) { Text(stringResource(Res.string.test_notification)) }
        }

        SectionTitle(stringResource(Res.string.settings_data))
        DosisCard {
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.import_prescription)) }
            if (onLoadBundled != null) {
                OutlinedButton(onClick = onLoadBundled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.load_bundled)) }
            }
            OutlinedButton(onClick = onExport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.export_backup)) }
            DataExtras()
            DoctorReportEntry()
            if (services.sync != null) {
                Spacer(Modifier.size(8.dp))
                SyncSection()
            }
        }

        SectionTitle(stringResource(Res.string.settings_about))
        DosisCard {
            Text(stringResource(Res.string.about_body), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.size(8.dp))
            OutlinedButton(onClick = { licensesOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.licenses_button))
            }
            Spacer(Modifier.size(8.dp))
            Text(stringResource(Res.string.disclaimer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Shows everything that can stop a reminder from ringing, with a fix button for each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReliabilityCard(onRunSetup: () -> Unit) {
    val services = LocalServices.current
    val slots = LocalSettingsSlots.current
    val dt = dateTimeText
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val nextAt = remember(refresh) { services.reminders.nextAlarmAt() }

    DosisCard {
        Text(stringResource(Res.string.reliability_title), style = MaterialTheme.typography.titleMedium)
        // Android: one row per phone check (PhoneChecks), each with its fix.
        slots.ReliabilityChecks()
        // Desktop/web: one honest line about when reminders can ring there (none on Android).
        services.reminders.honestyText?.let { honesty ->
            Text(stringResource(honesty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        }
        Text(
            if (nextAt != null) {
                // v0.4: formatTime(context, nextAt) + " · " + the ISO local date (java.time LocalDate.toString()).
                val date = Instant.fromEpochMilliseconds(nextAt).toLocalDateTime(services.zone).date
                stringResource(Res.string.rel_next_alarm, dt.time(nextAt) + " · " + date)
            } else stringResource(Res.string.rel_no_alarm),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onRunSetup) { Text(stringResource(Res.string.setup_run_again)) }
            // Android: "Phone-specific tips (dontkillmyapp.com)".
            slots.ReliabilityLinks()
        }
    }
}

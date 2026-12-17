package com.hazzatur.dosis.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.desktop.DesktopServices
import com.hazzatur.dosis.desktop.Log
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SettingsSlots
import com.hazzatur.dosis.ui.DosisRoot
import com.hazzatur.dosis.ui.common.SectionTitle
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.desk_names_help
import com.hazzatur.dosis.ui.res.desk_names_in_notifications
import com.hazzatur.dosis.ui.res.desk_no_lock
import com.hazzatur.dosis.ui.res.desk_no_tray
import com.hazzatur.dosis.ui.res.desk_quit
import com.hazzatur.dosis.ui.res.desk_quit_confirm
import com.hazzatur.dosis.ui.res.desk_quit_dosis
import com.hazzatur.dosis.ui.res.desk_section_title
import com.hazzatur.dosis.ui.res.desk_start_at_login
import com.hazzatur.dosis.ui.res.desk_start_at_login_help
import com.hazzatur.dosis.ui.res.desk_tray_next
import com.hazzatur.dosis.ui.res.desk_tray_none
import com.hazzatur.dosis.ui.res.desk_tray_open
import com.hazzatur.dosis.ui.res.desk_tray_quit
import com.hazzatur.dosis.ui.setup.ComputerSetup
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.Frame
import javax.imageio.ImageIO

/**
 * Window requests from outside Compose (the reminder engine, a second launch, the tray). Thread-safe.
 */
class WindowRequests {
    private val raises = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val raiseRequests = raises.asSharedFlow()

    fun raise() {
        raises.tryEmit(Unit)
    }
}

private fun loadIcon(name: String): Painter? = runCatching {
    WindowRequests::class.java.getResourceAsStream("/$name")?.use { BitmapPainter(ImageIO.read(it).toComposeImageBitmap()) }
}.getOrNull()

/**
 * The whole desktop app inside `application(exitProcessOnExit = false)`: the reminder engine (alive as long as the
 * application composition is, window or not), the tray, and the main window hosting the shared UI.
 * Closing the window hides it (Dosis keeps reminding from the tray); Quit asks first. Without a tray the window
 * can't hide: closing asks to quit, and Settings says to keep Dosis open (minimized).
 */
@Composable
fun ApplicationScope.DesktopApp(services: DesktopServices, requests: WindowRequests, startHidden: Boolean) {
    val trayOk = remember { runCatching { isTraySupported }.getOrDefault(false) }
    services.hasTray = trayOk
    var visible by remember { mutableStateOf(!startHidden || !trayOk) }
    var confirmQuit by remember { mutableStateOf(false) }
    var raiseTick by remember { mutableStateOf(0) }
    val windowState = rememberWindowState(size = DpSize(1040.dp, 780.dp), isMinimized = startHidden && !trayOk)
    val scope = rememberCoroutineScope()
    val settings by services.settings.flow.collectAsState(initial = null)
    val next by services.engine.next.collectAsState()
    val appIcon = remember { loadIcon("dosis-64.png") }
    val trayIcon = remember { loadIcon("dosis-tray.png") ?: appIcon }

    // The engine lives as long as the application (exitProcessOnExit = false keeps the process).
    LaunchedEffect(Unit) { services.engine.run() }
    LaunchedEffect(Unit) {
        requests.raiseRequests.collect {
            visible = true
            windowState.isMinimized = false
            raiseTick++
        }
    }

    fun quit() {
        scope.launch {
            runCatching { services.engine.shutdown() }
            exitApplication()
        }
    }

    if (trayOk && trayIcon != null) {
        val nextText = next?.let { stringResource(Res.string.desk_tray_next, JvmDateTimeText().time(it)) }
            ?: stringResource(Res.string.desk_tray_none)
        val openText = stringResource(Res.string.desk_tray_open)
        val quitText = stringResource(Res.string.desk_tray_quit)
        // Tooltip and menu never show medicine names.
        Tray(
            icon = trayIcon,
            tooltip = "Dosis",
            onAction = { requests.raise() },
            menu = {
                Item(openText, onClick = { requests.raise() })
                Item(nextText, enabled = false, onClick = {})
                Separator()
                Item(quitText, onClick = {
                    requests.raise()
                    confirmQuit = true
                })
            },
        )
    }

    if (visible) {
        Window(
            onCloseRequest = { if (trayOk) visible = false else confirmQuit = true },
            state = windowState,
            title = "Dosis",
            icon = appIcon,
        ) {
            DisposableEffect(window) {
                // Window focus = "app resumed": sync if the last good one is old (Y).
                val l = object : java.awt.event.WindowAdapter() {
                    override fun windowGainedFocus(e: java.awt.event.WindowEvent?) { services.syncController.onResume() }
                }
                window.addWindowFocusListener(l)
                onDispose { window.removeWindowFocusListener(l) }
            }
            LaunchedEffect(raiseTick) {
                if (raiseTick > 0) {
                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                    window.toFront()
                    window.requestFocus()
                }
            }
            val s = settings
            if (s != null) {
                DosisTheme(s) {
                    CompositionLocalProvider(
                        LocalServices provides services,
                        LocalSettingsSlots provides remember(services) { DesktopSettingsSlots(services, onQuit = { confirmQuit = true }) },
                    ) {
                        Content(services, s)
                        if (confirmQuit) {
                            AlertDialog(
                                onDismissRequest = { confirmQuit = false },
                                text = { Text(stringResource(Res.string.desk_quit_confirm)) },
                                confirmButton = { TextButton(onClick = { quit() }) { Text(stringResource(Res.string.desk_quit)) } },
                                dismissButton = { TextButton(onClick = { confirmQuit = false }) { Text(stringResource(Res.string.cancel)) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Content(services: DesktopServices, settings: AppSettings) {
    val scope = rememberCoroutineScope()
    var setupOpen by remember { mutableStateOf(false) }
    if (!settings.onboarded || setupOpen) {
        var autostart by remember { mutableStateOf(services.autostart.isEnabled()) }
        val firstRun = !settings.onboarded
        ComputerSetup(
            onDone = {
                setupOpen = false
                scope.launch {
                    // v0.7 (plan §6, RT C2): a fresh install never sees the "whose medicines are these?" prompt;
                    // a v0.6 computer (already onboarded) keeps it. "Run setup again" changes nothing here.
                    if (firstRun) runCatching { services.settings.setPersonPromptDone(true) }
                    services.settings.setOnboarded()
                    services.engine.wakeUp()
                }
            },
            startAtLogin = if (services.autostart.available) autostart else null,
            onStartAtLogin = { on -> if (services.autostart.set(on)) autostart = on },
        )
        return
    }
    DosisRoot(settings, bundledSeed = null, onRunSetup = { setupOpen = true })
}

/** Settings → "This computer": names in notifications, start at login, no tray, no app lock, Quit. */
private class DesktopSettingsSlots(private val services: DesktopServices, private val onQuit: () -> Unit) : SettingsSlots {
    @Composable
    override fun AfterAppearance() {
        val scope = rememberCoroutineScope()
        val prefs by services.prefs.flow.collectAsState(initial = null)
        var autostart by remember { mutableStateOf(services.autostart.isEnabled()) }
        SectionTitle(stringResource(Res.string.desk_section_title))
        DosisCard {
            SwitchRow(
                stringResource(Res.string.desk_names_in_notifications),
                stringResource(Res.string.desk_names_help),
                prefs?.notificationNames ?: false,
            ) { on -> scope.launch { runCatching { services.prefs.setNotificationNames(on) }.onFailure { Log.w("prefs_failed", it::class) } } }
            if (services.autostart.available) {
                SwitchRow(stringResource(Res.string.desk_start_at_login), stringResource(Res.string.desk_start_at_login_help), autostart) { on ->
                    if (services.autostart.set(on)) autostart = on
                }
            }
            if (!services.hasTray) Note(stringResource(Res.string.desk_no_tray))
            Note(stringResource(Res.string.desk_no_lock))
            OutlinedButton(onClick = onQuit, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(Res.string.desk_quit_dosis)) }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun SwitchRow(label: String, help: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

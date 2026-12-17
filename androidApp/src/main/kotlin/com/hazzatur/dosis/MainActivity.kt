package com.hazzatur.dosis

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AndroidSettingsSlots
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.ui.lock.AppLockController
import com.hazzatur.dosis.ui.lock.LocalAppLock
import com.hazzatur.dosis.ui.lock.LockPolicy
import com.hazzatur.dosis.ui.DosisRoot
import com.hazzatur.dosis.ui.lock.LockScreen
import com.hazzatur.dosis.ui.setup.SetupWizard
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.launch

// FragmentActivity (a ComponentActivity) because androidx.biometric's prompt is hosted in a fragment.
class MainActivity : FragmentActivity() {
    private lateinit var appLock: AppLockController

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        appLock = AppLockController(this)
        // Not on recreation (rotation): only a fresh open from a reminder resets the view filter.
        if (savedInstanceState == null) resetFilterIfFromReminder(intent)
        setContent {
            val settings by graph.settings.flow.collectAsState(initial = null)
            settings?.let { s ->
                val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
                val dark = when (s.themeMode) {
                    com.hazzatur.dosis.data.ThemeMode.SYSTEM -> systemDark
                    com.hazzatur.dosis.data.ThemeMode.LIGHT -> false
                    else -> true
                }
                // Status/navigation bar icons must follow the APP theme, not the system one.
                androidx.compose.runtime.DisposableEffect(dark) {
                    val t = android.graphics.Color.TRANSPARENT
                    enableEdgeToEdge(
                        statusBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                        navigationBarStyle = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                    )
                    onDispose { }
                }
                // Recents thumbnail: hidden whenever the lock is on (the snapshot is taken while unlocked).
                // Screenshots stay allowed (no FLAG_SECURE).
                androidx.compose.runtime.DisposableEffect(s.appLockEnabled) {
                    if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!s.appLockEnabled)
                    onDispose { }
                }
                val locked = LockPolicy.isLocked(s.appLockEnabled, s.onboarded, appLock.unlocked)
                // Keeps the app's saveable state (tab, open dialogs, pending pickers) across lock/unlock.
                val holder = rememberSaveableStateHolder()
                DosisTheme(s) {
                    CompositionLocalProvider(
                        LocalAppLock provides appLock,
                        // Shared UI (:ui) seams; the tabs below still call the same screens as v0.4.
                        LocalServices provides graph.services,
                        LocalSettingsSlots provides AndroidSettingsSlots,
                    ) {
                        AppStartEffects()
                        if (locked) LockScreen(appLock) else holder.SaveableStateProvider("app") { App(s) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resetFilterIfFromReminder(intent)
    }

    /** DECIDED 3: a filter never hides the dose that just rang; opening from a reminder or the widget shows everyone. */
    private fun resetFilterIfFromReminder(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(EXTRA_FROM_REMINDER, false) != true) return
        intent.removeExtra(EXTRA_FROM_REMINDER)
        lifecycleScope.launch { runCatching { graph.settings.setViewFilter("") } }
    }

    override fun onStart() {
        super.onStart()
        appLock.onStart()
    }

    override fun onStop() {
        appLock.onStop(isChangingConfigurations)
        super.onStop()
    }

    /** Bundled seed (from the git-ignored private/ folder), if this build has one. */
    fun bundledSeed(): String? = runCatching {
        assets.open("seed/prescription.json").bufferedReader().use { it.readText() }
    }.getOrNull()

    companion object {
        /** Boolean extra set by notifications, the alarm screen's Open and the widget: resets the view filter to Everyone. */
        const val EXTRA_FROM_REMINDER = "com.hazzatur.dosis.FROM_REMINDER"
    }
}

/** Runs on every app open, locked or not: the app lock must never delay channel setup or rescheduling. */
@Composable
private fun AppStartEffects() {
    val g = androidx.compose.ui.platform.LocalContext.current.graph
    LaunchedEffect(Unit) {
        g.notifications.ensureChannels()
        g.scheduler.reconcile()
    }
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) {
        runCatching { g.sync.onAppOpen() }
        onStopOrDispose { }
    }
}

@Composable
private fun MainActivity.App(settings: AppSettings) {
    val g = graph
    val scope = rememberCoroutineScope()

    // First launch (and after updating from a version without it): the setup wizard asks for
    // notifications and every other permission. Settings → "Run setup again" reopens it.
    var setupOpen by rememberSaveable { mutableStateOf(false) }
    if (!settings.onboarded || setupOpen) {
        SetupWizard(firstRun = !settings.onboarded) {
            setupOpen = false
            scope.launch {
                g.settings.setOnboarded()
                g.scheduler.reconcile()
            }
        }
        return
    }
    val seed = remember { bundledSeed() }
    DosisRoot(settings, bundledSeed = seed, onRunSetup = { setupOpen = true })
}

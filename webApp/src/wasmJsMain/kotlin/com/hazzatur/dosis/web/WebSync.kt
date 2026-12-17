package com.hazzatur.dosis.web

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.sync.CommonSyncController
import com.hazzatur.dosis.sync.SyncStateStore
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.web_unsent
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource

/**
 * ALL of the web app's sync wiring (package Y's CommonSyncController), in one file.
 *
 * Optional: the page works standalone until the user connects their own Dosis server in Settings → Sync. The server
 * must be the same origin (Caddy proxies the /api/ paths and /health; the CSP allows nothing else: docs/web.md). Web rules:
 * dose writes push immediately (`pushImmediately = true`), sync on tab visible/focus, ringing-pull loop and
 * pull-before-catch-up (controller), "Reminders on this device" (asked on connect; the phone stays the alarm).
 */
object WebSync {
    /** The sync state (url, token, cursors, …) as ONE localStorage entry: plaintext at rest (documented). */
    object Store : SyncStateStore {
        const val KEY = "dosis.sync"
        override suspend fun read(): String? = localStorageGet(KEY)
        override suspend fun write(text: String?) {
            if (text == null) localStorageRemove(KEY) else check(localStorageSet(KEY, text)) { "storage" }
        }
    }

    /**
     * The device id, with the clone guard; must run before the repository and the controller exist. The web has no
     * machine fingerprint: a browser profile's storage can't be copied to another browser by normal means.
     */
    suspend fun resolveDeviceId(settings: SettingsStore, db: AppDatabase): String =
        CommonSyncController.resolveDeviceId(Store, settings, db, fingerprint = null)

    fun controller(settings: SettingsStore, repo: () -> DosisRepository, reminders: () -> ReminderHost, scope: CoroutineScope) =
        CommonSyncController(
            store = Store,
            settings = settings,
            repo = repo,
            reminders = reminders,
            scope = scope,
            isDebug = false,
            pushImmediately = true,
        )

    /** Starts the controller and syncs again whenever the tab comes back (visible, focused, page shown). */
    fun start(controller: CommonSyncController) {
        controller.start()
        onDocumentEvent("visibilitychange") { if (isDocumentVisible()) controller.onResume() }
        onWindowEvent("focus") { controller.onResume() }
        onWindowEvent("online") { controller.onResume() }
        // Last chance before the tab goes away: start one more push (best effort; the browser may cut it short).
        onWindowEvent("pagehide") { controller.requestSoon() }
    }
}

/** "Saved in this browser · not sent to your server yet" while connected and some local change is still unsent. */
@Composable
fun UnsentChip(services: WebServices, modifier: Modifier = Modifier) {
    val unsent by services.syncController.unsent.collectAsState()
    if (unsent) AssistChip(onClick = {}, label = { Text(stringResource(Res.string.web_unsent)) }, modifier = modifier.padding(horizontal = 8.dp))
}

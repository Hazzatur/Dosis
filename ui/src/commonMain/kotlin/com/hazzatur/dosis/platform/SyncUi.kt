package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import com.hazzatur.dosis.shared.sync.SyncUrl
import kotlinx.coroutines.flow.StateFlow

/**
 * What Settings → Sync needs from the sync engine. Android: `AndroidSyncUi` (androidApp/.../platform/) adapts
 * sync/SyncController without changing it; desktop/web: CommonSyncController (package Y).
 * The types below are copies of SyncState / SyncStatus / SyncController.TestResult / Preflight / DisconnectResult /
 * SyncPolicy.SwitchWarning (same names and cases; androidApp's SyncUiTypesTest keeps them in step).
 */
interface SyncUi {
    val status: StateFlow<SyncUiStatus>

    /** Normalizes the URL and calls GET /api/v1/info with the token. Never throws. */
    suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult

    /** What the confirmation screen tells the user before the first merge. */
    suspend fun preflight(url: String, token: String): SyncPreflight

    /** Null when the token is unusable. */
    suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState?
    suspend fun syncNow(): SyncUiState
    suspend fun replaceToken(tokenInput: String): SyncUiState?
    suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult
    suspend fun setRemindersOnThisDevice(on: Boolean)
    suspend fun isConnected(): Boolean

    /**
     * This device's own connect code as `dosis1:<url>#<token>`, for Settings → Show connect code; null when not
     * connected or unreadable. Never log or store the result; drop it as soon as it is shown.
     */
    suspend fun connectCode(): String? = null

    /**
     * Android 17+ asks for ACCESS_LOCAL_NETWORK before talking to a LAN server. Returns the launcher (call it to
     * ask; [onResult] gets the answer), or null where no such permission exists.
     */
    @Composable
    fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)?

    /** Called after the user granted the local-network permission. */
    fun onLocalNetworkGranted()

    companion object {
        /** Same rule as Android's SyncPolicy.STALE_AFTER_MS. */
        const val STALE_AFTER_MS: Long = 24 * 60 * 60_000L

        /** Copy of SyncPolicy.connectedForReminders: sync counts as "on" for reminders only while it is fresh. */
        fun connectedForReminders(configured: Boolean, authFailed: Boolean, lastOkAt: Long?, now: Long): Boolean =
            configured && !authFailed && lastOkAt != null && now - lastOkAt in 0 until STALE_AFTER_MS
    }
}

enum class SyncUiState { OFF, IDLE, SYNCING, OK, OFFLINE, AUTH_FAILED, NEEDS_LOCAL_NETWORK, ERROR }

data class SyncUiStatus(
    val state: SyncUiState = SyncUiState.OFF,
    val lastSuccessAt: Long? = null,
    val lastAttemptAt: Long? = null,
    /** A short machine code ("unauthorized", "timeout", "redirect", …), never a message. */
    val errorCode: String? = null,
    /** Host of the configured server (shown in Settings), null when off. */
    val serverHost: String? = null,
) {
    val configured: Boolean get() = state != SyncUiState.OFF
}

sealed interface SyncTestResult {
    data class Ok(val url: String, val host: String, val version: String, val clockSkewMs: Long) : SyncTestResult
    data class BadUrl(val problem: SyncUrl.Problem) : SyncTestResult
    data object BadToken : SyncTestResult
    data object NeedsLocalNetwork : SyncTestResult
    data class Failed(val state: SyncUiState, val code: String) : SyncTestResult
}

enum class SyncSwitchWarning {
    /** Data on this device was synced before with this same server and token. */
    SAME_SERVER_AGAIN,

    /** Data on this device came from another server, another token, or another device. */
    OTHER_SOURCE,
}

data class SyncPreflight(val medicines: Int, val loggedDoses: Int, val warning: SyncSwitchWarning?)

sealed interface SyncDisconnectResult {
    data class Done(val deletedOnServer: Int?) : SyncDisconnectResult

    /** Deleting on the server failed; nothing was changed locally. */
    data class DeleteFailed(val state: SyncUiState, val code: String) : SyncDisconnectResult
}

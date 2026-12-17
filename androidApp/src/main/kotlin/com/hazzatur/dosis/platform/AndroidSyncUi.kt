package com.hazzatur.dosis.platform

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.hazzatur.dosis.sync.PeopleSupport
import com.hazzatur.dosis.sync.PeopleSync
import com.hazzatur.dosis.sync.SyncController
import com.hazzatur.dosis.sync.SyncPolicy
import com.hazzatur.dosis.sync.SyncState
import com.hazzatur.dosis.sync.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// Owner: Y (v0.7; lead A6 before). Adapts sync/SyncController to the shared UI's SyncUi types (same names and cases;
// SyncUiTypesTest keeps them in step), plus the v0.7 people extras (PeopleSync: plan §4.4, §4.6, §4.7).
class AndroidSyncUi(private val c: SyncController) : SyncUi, PeopleSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val status: StateFlow<SyncUiStatus> =
        c.status.map { it.toUi() }.stateIn(scope, SharingStarted.Eagerly, c.status.value.toUi())

    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult =
        when (val r = c.testConnection(urlInput, tokenInput)) {
            is SyncController.TestResult.Ok -> SyncTestResult.Ok(r.url, r.host, r.version, r.clockSkewMs)
            is SyncController.TestResult.BadUrl -> SyncTestResult.BadUrl(r.problem)
            SyncController.TestResult.BadToken -> SyncTestResult.BadToken
            SyncController.TestResult.NeedsLocalNetwork -> SyncTestResult.NeedsLocalNetwork
            is SyncController.TestResult.Failed -> SyncTestResult.Failed(r.state.toUi(), r.code)
        }

    override suspend fun preflight(url: String, token: String): SyncPreflight =
        c.preflight(url, token).let { p -> SyncPreflight(p.medicines, p.loggedDoses, p.warning?.toUi()) }

    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? =
        c.connect(url, tokenInput, serverVersion, ringHere)?.toUi()

    override suspend fun syncNow(): SyncUiState = c.syncNow().toUi()

    /** v0.8 Show connect code: decrypted on demand, never kept here. */
    override suspend fun connectCode(): String? = c.connectCode()
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = c.replaceToken(tokenInput)?.toUi()

    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult =
        when (val r = c.disconnect(deleteServerData)) {
            is SyncController.DisconnectResult.Done -> SyncDisconnectResult.Done(r.deletedOnServer)
            is SyncController.DisconnectResult.DeleteFailed -> SyncDisconnectResult.DeleteFailed(r.state.toUi(), r.code)
        }

    override suspend fun setRemindersOnThisDevice(on: Boolean) = c.setRemindersOnThisDevice(on)
    override suspend fun isConnected(): Boolean = c.isConnected()

    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? {
        if (Build.VERSION.SDK_INT < 37) return null
        val callback by rememberUpdatedState(onResult)
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { callback(it) }
        return remember(launcher) { { launcher.launch(SyncController.PERMISSION_LOCAL_NETWORK) } }
    }

    override fun onLocalNetworkGranted() {
        c.onLocalNetworkGranted()
    }

    override suspend fun checkPeopleSupport(): PeopleSupport = c.checkPeopleSupport()
    override suspend fun fullPullV7Done(): Boolean = c.fullPullV7Done()
    override val oldServer: StateFlow<Boolean> get() = c.oldServer
    override suspend fun probeCollisions(url: String, token: String): Set<String>? = c.probeCollisions(url, token)

    companion object {
        fun SyncState.toUi(): SyncUiState = SyncUiState.valueOf(name)
        fun SyncPolicy.SwitchWarning.toUi(): SyncSwitchWarning = SyncSwitchWarning.valueOf(name)
        fun SyncStatus.toUi(): SyncUiStatus = SyncUiStatus(state.toUi(), lastSuccessAt, lastAttemptAt, errorCode, serverHost)
    }
}

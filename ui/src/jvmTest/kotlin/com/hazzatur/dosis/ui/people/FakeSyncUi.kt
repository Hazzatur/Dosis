package com.hazzatur.dosis.ui.people

import androidx.compose.runtime.Composable
import com.hazzatur.dosis.platform.SyncDisconnectResult
import com.hazzatur.dosis.platform.SyncPreflight
import com.hazzatur.dosis.platform.SyncTestResult
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.platform.SyncUiState
import com.hazzatur.dosis.platform.SyncUiStatus
import kotlinx.coroutines.flow.MutableStateFlow

/** A configured (or not) sync for the people UI tests; [GatedFakeSyncUi] adds the v0.7 people extras ([PeopleSyncGate]). */
open class FakeSyncUi(
    configured: Boolean = true,
    var connected: Boolean = configured,
    var fullPull: Boolean = true,
    var server: AddPersonSupport = AddPersonSupport.SUPPORTED,
) : SyncUi {
    var serverChecks = 0
    override val status = MutableStateFlow(SyncUiStatus(state = if (configured) SyncUiState.OK else SyncUiState.OFF, lastSuccessAt = 1L))
    override suspend fun testConnection(urlInput: String, tokenInput: String): SyncTestResult = SyncTestResult.BadToken
    override suspend fun preflight(url: String, token: String) = SyncPreflight(0, 0, null)
    override suspend fun connect(url: String, tokenInput: String, serverVersion: String?, ringHere: Boolean): SyncUiState? = null
    override suspend fun syncNow(): SyncUiState = status.value.state
    override suspend fun replaceToken(tokenInput: String): SyncUiState? = null
    override suspend fun disconnect(deleteServerData: Boolean): SyncDisconnectResult = SyncDisconnectResult.Done(null)
    override suspend fun setRemindersOnThisDevice(on: Boolean) {}
    override suspend fun isConnected(): Boolean = connected

    @Composable
    override fun rememberLocalNetworkRequest(onResult: (granted: Boolean) -> Unit): (() -> Unit)? = null
    override fun onLocalNetworkGranted() {}

}

class GatedFakeSyncUi(configured: Boolean = true) : FakeSyncUi(configured), com.hazzatur.dosis.sync.PeopleSync {
    override suspend fun fullPullV7Done(): Boolean = fullPull
    override suspend fun checkPeopleSupport(): AddPersonSupport { serverChecks++; return server }
    override val oldServer = kotlinx.coroutines.flow.MutableStateFlow(false)
    override suspend fun probeCollisions(url: String, token: String): Set<String>? = emptySet()
}

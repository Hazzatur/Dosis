package com.hazzatur.dosis.shared.sync

/** A place to exchange change sets with: self-hosted server, Firestore, or a test fake. */
interface SyncBackend {
    /** Cursor-storage key; changes when server URL / user / account changes ("server:<url>#<tokenHash8>", "firebase:<uid>"). */
    val key: String
    suspend fun beginSession() {}
    /** Push [SyncRequest.changes] and pull everything after [SyncRequest.since]. */
    suspend fun exchange(request: SyncRequest): SyncResponse
}

class SyncAuthException(message: String) : Exception(message)
class SyncUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Persists per-backend cursor/epoch (DataStore on Android, memory in tests). */
interface SyncStateStore {
    suspend fun cursor(backendKey: String): String?
    suspend fun setCursor(backendKey: String, cursor: String?)
    suspend fun epoch(backendKey: String): String?
    suspend fun setEpoch(backendKey: String, epoch: String?)

    /**
     * v0.7: true once one sync run completed after the upgrade to v0.7 (plan §4.4, RT C3). Until then the engine pulls
     * everything once from the start (cursor null), so rows a v0.6 build stored without their person fields get them
     * back. The default (true = nothing to do) keeps old stores compiling; real stores persist a flag that starts false.
     */
    suspend fun fullPullV7Done(): Boolean = true
    suspend fun setFullPullV7Done(done: Boolean) {}
}

/**
 * @property rejectedTables tables of records the backend refused as `unknown_table` in this run (a v0.6 server
 *   rejects `person`, plan §4.6). Empty when everything was accepted.
 * @property acceptedTables tables of which at least one pushed record was accepted in this run.
 */
data class SyncResult(
    val pushed: Int,
    val pulled: Int,
    val applied: Int,
    val rejected: Int,
    val atMs: Long,
    val rejectedTables: Set<String> = emptySet(),
    val acceptedTables: Set<String> = emptySet(),
)

/** Outcome of applying remote/backup records locally. */
data class MergeReport(val applied: Int = 0, val keptLocal: Int = 0, val skipped: Int = 0)

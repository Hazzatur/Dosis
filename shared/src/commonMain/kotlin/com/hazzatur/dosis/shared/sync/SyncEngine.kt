package com.hazzatur.dosis.shared.sync

import com.hazzatur.dosis.shared.repo.DosisRepository

/** The backend refused the request body as too large (HTTP 413): send fewer records. */
class SyncPayloadTooLargeException(message: String) : Exception(message)

/** The backend refused the request itself (HTTP 4xx other than auth/429/413); [code] is its error code. */
class SyncRequestException(val code: String, message: String) : Exception(message)

/**
 * Push dirty rows, pull remote changes, merge (rule 14). Not wired to the app yet.
 *
 * One [syncOnce]: `beginSession`, then repeat { push ≤ [batchSize] dirty records (also ≤ ~800 KB of JSON
 * and ≤ 1000, the server's limit) → exchange → applyRemote → markPushed (non-rejected) → save cursor }
 * until nothing is dirty and the server has nothing more.
 *  - First contact with a backend key (no cursor, no epoch): v0.1 rows are adopted
 *    (`adoptLegacyPlannedDoses`) and everything is queued, so a new or switched backend gets all data.
 *  - Epoch change (server wiped or restored): markAllDirty, cursor = null, loop again.
 *  - 413: the batch is halved (a single record that is still too large is left dirty for next time).
 *  - `invalid_cursor`: the cursor is reset once.
 *  - Rejected records: `future_timestamp` ones are re-stamped at min(now, serverTime) and retried once;
 *    any other reason leaves the record dirty and it is not sent again in this session (no retry loop).
 *  - Echoes of our own pushes come back with equal keys and are no-ops.
 */
class SyncEngine(
    private val repo: DosisRepository,
    private val backend: SyncBackend,
    private val state: SyncStateStore,
    private val batchSize: Int = 500,
) {
    suspend fun syncOnce(): SyncResult {
        backend.beginSession()
        val key = backend.key
        var cursor = state.cursor(key)
        var epoch = state.epoch(key)
        if (cursor == null && epoch == null) {
            repo.adoptLegacyPlannedDoses()
            repo.markAllDirty()
        }
        // v0.7, once after the upgrade (RT C3): pull everything again so rows a v0.6 build stored without their person
        // fields get them back (person stamps make it a no-op for everything else). The epoch is kept: nothing is re-pushed.
        val fullPull = !runCatching { state.fullPullV7Done() }.getOrDefault(true)
        if (fullPull) {
            cursor = null
            state.setCursor(key, null)
        }

        var pushed = 0
        var pulled = 0
        var applied = 0
        var rejected = 0
        var limit = batchSize.coerceIn(1, MAX_CHANGES)
        val excluded = HashSet<String>()
        val restamped = HashSet<String>()
        var epochResets = 0
        var cursorReset = false
        var rounds = 0
        val rejectedTables = LinkedHashSet<String>()
        val acceptedTables = LinkedHashSet<String>()

        while (true) {
            if (++rounds > MAX_ROUNDS) throw SyncUnavailableException("sync did not finish after $MAX_ROUNDS rounds")
            val batch = capBytes(repo.dirtyRecords(limit, excluded))
            val response = try {
                backend.exchange(SyncRequest(deviceId = repo.device, since = cursor, changes = batch))
            } catch (e: SyncPayloadTooLargeException) {
                when {
                    batch.size > 1 -> limit = (batch.size / 2).coerceAtLeast(1)
                    batch.size == 1 -> { excluded += DosisRepository.syncKey(batch[0]); rejected++ }
                    else -> throw SyncUnavailableException("server refused an empty request", e)
                }
                continue
            } catch (e: SyncRequestException) {
                if (e.code == "invalid_cursor" && !cursorReset) {
                    cursorReset = true
                    cursor = null
                    state.setCursor(key, null)
                    continue
                }
                throw e
            }

            if (epoch != null && response.epoch != epoch) {
                // The server's namespace was wiped or rolled back: everything must be pushed again.
                if (++epochResets > MAX_EPOCH_RESETS) throw SyncUnavailableException("server epoch keeps changing")
                applied += repo.applyRemote(response.changes).applied
                pulled += response.changes.size
                repo.markAllDirty()
                epoch = response.epoch
                state.setEpoch(key, epoch)
                cursor = null
                state.setCursor(key, null)
                excluded.clear()
                restamped.clear()
                continue
            }
            if (epoch == null) {
                epoch = response.epoch
                state.setEpoch(key, epoch)
            }

            if (response.changes.isNotEmpty()) {
                applied += repo.applyRemote(response.changes).applied
                pulled += response.changes.size
            }

            val rejectedByKey = response.rejected.associateBy { "${it.table}/${it.id}" }
            val accepted = batch.filter { DosisRepository.syncKey(it) !in rejectedByKey }
            repo.markPushed(accepted)
            pushed += accepted.size
            accepted.mapTo(acceptedTables) { it.table }
            response.rejected.filter { it.reason == UNKNOWN_TABLE }.mapTo(rejectedTables) { it.table }

            val future = ArrayList<SyncRecord>()
            for (r in batch) {
                val k = DosisRepository.syncKey(r)
                val reason = rejectedByKey[k]?.reason ?: continue
                if (reason == FUTURE_TIMESTAMP && k !in restamped) {
                    future += r
                    restamped += k
                } else {
                    excluded += k
                    rejected++
                }
            }
            if (future.isNotEmpty()) {
                val at = minOf(repo.nowMs(), response.serverTime)
                repo.hlc.clampTo(at)
                repo.restamp(future, at)
            }

            cursor = response.cursor ?: cursor
            state.setCursor(key, cursor)

            if (!response.hasMore && repo.dirtyRecords(1, excluded).isEmpty()) break
        }
        if (fullPull) state.setFullPullV7Done(true)
        return SyncResult(
            pushed = pushed, pulled = pulled, applied = applied, rejected = rejected, atMs = repo.nowMs(),
            rejectedTables = rejectedTables, acceptedTables = acceptedTables,
        )
    }

    /**
     * v0.7 first-connect probe (plan §4.7, lead Q2): pulls the whole server WITHOUT pushing or applying anything and
     * returns the local prescription / medication rows (as "table/id") whose id is already on the server. For a
     * database that never exchanged data any hit means the same prescription file was imported on both sides (ids
     * come from the content), so its rows would merge into someone else's: the caller routes it through the "new
     * person + name" flow instead (or refuses with `connect_collision`). Never writes; throws what the backend throws.
     */
    suspend fun probeCollisions(): Set<String> {
        backend.beginSession()
        val local = HashSet<String>()
        repo.db.prescriptions().everything().forEach { local += "${SyncTables.PRESCRIPTION}/${it.id}" }
        repo.db.medications().everything().forEach { local += "${SyncTables.MEDICATION}/${it.id}" }
        val out = LinkedHashSet<String>()
        if (local.isEmpty()) return out
        var cursor: String? = null
        var rounds = 0
        while (true) {
            if (++rounds > MAX_ROUNDS) throw SyncUnavailableException("probe did not finish after $MAX_ROUNDS rounds")
            val response = backend.exchange(SyncRequest(deviceId = repo.device, since = cursor, changes = emptyList()))
            response.changes.forEach { r -> DosisRepository.syncKey(r).let { if (it in local) out += it } }
            cursor = response.cursor ?: cursor
            if (!response.hasMore || response.changes.isEmpty()) break
        }
        return out
    }

    /** Keep a request under ~800 KB of JSON (the server accepts 1 MiB); always at least one record. */
    private fun capBytes(records: List<SyncRecord>): List<SyncRecord> {
        var bytes = 0L
        val out = ArrayList<SyncRecord>()
        for (r in records) {
            val size = r.data.length.toLong() * 2 + r.id.length + r.updatedBy.length + RECORD_OVERHEAD
            if (out.isNotEmpty() && bytes + size > MAX_BATCH_BYTES) break
            out += r
            bytes += size
        }
        return out
    }

    companion object {
        const val MAX_CHANGES = 1000
        const val MAX_BATCH_BYTES = 800_000L
        private const val RECORD_OVERHEAD = 160
        private const val MAX_ROUNDS = 10_000
        private const val MAX_EPOCH_RESETS = 3
        const val FUTURE_TIMESTAMP = "future_timestamp"
        const val UNKNOWN_TABLE = "unknown_table"
    }
}

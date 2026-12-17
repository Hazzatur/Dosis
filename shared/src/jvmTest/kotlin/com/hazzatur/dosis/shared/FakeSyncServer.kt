package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.MergeRules
import com.hazzatur.dosis.shared.sync.RejectedRecord
import com.hazzatur.dosis.shared.sync.SyncBackend
import com.hazzatur.dosis.shared.sync.SyncEngine
import com.hazzatur.dosis.shared.sync.SyncPayloadTooLargeException
import com.hazzatur.dosis.shared.sync.SyncRecord
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlin.time.Instant

/** In-test server with the semantics of `server/` (LWW per record, global seq, pages, epoch, rejections). */
class FakeSyncServer(var now: () -> Long) {
    private val records = LinkedHashMap<String, Pair<Long, SyncRecord>>()
    private var seq = 0L
    private var epochN = 1
    var epoch = "e1"; private set
    var pageSize = 500
    /** Requests with more changes than this get a 413. */
    var maxChanges = 1000
    /** Extra per-record rejection rule, e.g. to simulate data_too_large. */
    var rejectRule: (SyncRecord) -> String? = { null }
    /** Tables this server knows; a v0.6 server is `SyncTables.ALL - SyncTables.PERSON` (`unknown_table`). */
    var acceptedTables: Set<String> = SyncTables.ALL
    val requests = ArrayList<SyncRequest>()

    fun record(table: String, id: String): SyncRecord? = records["$table/$id"]?.second
    fun all(): List<SyncRecord> = records.values.map { it.second }
    val size get() = records.size

    fun wipe() { records.clear(); epoch = "e${++epochN}" }

    fun exchange(req: SyncRequest): SyncResponse {
        requests += req
        if (req.changes.size > maxChanges) throw SyncPayloadTooLargeException("body_too_large")
        var from = req.since?.toLong() ?: 0L
        if (from > seq) { epoch = "e${++epochN}"; from = 0 }
        val t = now()
        val rejected = ArrayList<RejectedRecord>()
        for (r in req.changes) {
            val reason = when {
                r.table !in acceptedTables -> "unknown_table"
                r.updatedAt > t + 24 * 3_600_000L -> "future_timestamp"
                else -> rejectRule(r)
            }
            if (reason != null) { rejected += RejectedRecord(r.table, r.id, reason); continue }
            val k = "${r.table}/${r.id}"
            val old = records[k]?.second
            if (old == null || MergeRules.newer(r.updatedAt, r.updatedBy, old.updatedAt, old.updatedBy)) {
                records.remove(k)
                records[k] = ++seq to r
            }
        }
        val page = records.values.filter { it.first > from }.sortedBy { it.first }.take(pageSize + 1)
        val hasMore = page.size > pageSize
        val shown = page.take(pageSize)
        return SyncResponse(
            cursor = (shown.lastOrNull()?.first ?: seq).toString(), changes = shown.map { it.second },
            hasMore = hasMore, rejected = rejected, serverTime = t, epoch = epoch,
        )
    }
}

class FakeBackend(private val server: FakeSyncServer, override val key: String = "fake:server") : SyncBackend {
    override suspend fun exchange(request: SyncRequest): SyncResponse = server.exchange(request)
}

/** One phone: its own database, clock, repository and sync state. */
class Device(val name: String, server: FakeSyncServer, start: Instant, batchSize: Int = 500, val db: AppDatabase = memoryDb()) {
    val clock = MutableClock(start)
    val repo = DosisRepository(db, name, clock)
    val state = MemoryStateStore()
    val engine = SyncEngine(repo, FakeBackend(server), state, batchSize)
    suspend fun sync() = engine.syncOnce()
    fun close() = db.close()
}

package com.hazzatur.dosis.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.sql.Connection
import java.sql.DriverManager
import java.util.Base64

/** Result of one sync transaction (the route adds rejected records and serverTime). */
data class SyncPage(val changes: List<SyncRecord>, val hasMore: Boolean, val cursor: Long, val epoch: String)

/**
 * SQLite storage. One JDBC connection (not thread-safe), so every read AND write takes [mutex]
 * and runs on Dispatchers.IO. Sequence numbers are global and assigned inside the write
 * transaction, so they become visible in order and a pull cursor can never skip a row.
 */
class SyncStore(path: String) : AutoCloseable {
    private val conn: Connection
    private val mutex = Mutex()
    private val random = SecureRandom()

    init {
        if (path != ":memory:") {
            Path.of(path).toAbsolutePath().parent?.let { Files.createDirectories(it) }
        }
        conn = DriverManager.getConnection("jdbc:sqlite:$path")
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA synchronous=FULL") // health data: durability over speed
            st.execute("PRAGMA busy_timeout=5000")
        }
        migrate()
    }

    private fun migrate() {
        val version = conn.createStatement().use { st ->
            st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); rs.getInt(1) }
        }
        check(version <= SCHEMA_VERSION) {
            "database schema $version is newer than this server supports ($SCHEMA_VERSION); upgrade the server"
        }
        if (version == SCHEMA_VERSION) return
        conn.autoCommit = false
        try {
            conn.createStatement().use { st ->
                st.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS record(
                      user TEXT NOT NULL,
                      tbl TEXT NOT NULL,
                      id TEXT NOT NULL,
                      seq INTEGER NOT NULL,
                      updated_at INTEGER NOT NULL,
                      updated_by TEXT NOT NULL,
                      deleted INTEGER NOT NULL,
                      enc INTEGER NOT NULL,
                      data TEXT NOT NULL,
                      PRIMARY KEY(user, tbl, id)
                    )
                    """.trimIndent(),
                )
                st.executeUpdate("CREATE UNIQUE INDEX IF NOT EXISTS record_user_seq ON record(user, seq)")
                st.executeUpdate("CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
                st.executeUpdate("INSERT OR IGNORE INTO meta(k, v) VALUES('seq', '0')")
                st.executeUpdate("PRAGMA user_version=$SCHEMA_VERSION")
            }
            conn.commit()
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    private suspend fun <T> transaction(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            conn.autoCommit = false
            try {
                block().also { conn.commit() }
            } catch (t: Throwable) {
                conn.rollback()
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
    }

    /**
     * Applies [changes] (already validated) with LWW on (updatedAt, updatedBy) — equal or older
     * is a no-op and gets no new seq — then returns the caller's records with seq > [since].
     *
     * If [since] is beyond the global seq the database went back in time (restored from an old
     * backup): the user's epoch is rotated so every client pushes everything again, and the
     * page starts from 0.
     */
    suspend fun sync(user: String, since: Long, changes: List<SyncRecord>, pageSize: Int): SyncPage = transaction {
        val maxSeq = metaGet("seq")!!.toLong()
        var epoch = epochOf(user)
        var from = since
        if (since > maxSeq) {
            epoch = rotateEpoch(user)
            from = 0
        }
        var seq = maxSeq
        for (r in changes) {
            if (!isNewer(user, r)) continue
            seq++
            conn.prepareStatement(
                """
                INSERT INTO record(user, tbl, id, seq, updated_at, updated_by, deleted, enc, data)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(user, tbl, id) DO UPDATE SET seq = excluded.seq, updated_at = excluded.updated_at,
                  updated_by = excluded.updated_by, deleted = excluded.deleted, enc = excluded.enc, data = excluded.data
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, user); ps.setString(2, r.table); ps.setString(3, r.id); ps.setLong(4, seq)
                ps.setLong(5, r.updatedAt); ps.setString(6, r.updatedBy); ps.setInt(7, if (r.deleted) 1 else 0)
                ps.setInt(8, r.enc); ps.setString(9, r.data)
                ps.executeUpdate()
            }
        }
        if (seq != maxSeq) metaSet("seq", seq.toString())

        val rows = ArrayList<Pair<Long, SyncRecord>>()
        conn.prepareStatement(
            "SELECT seq, tbl, id, updated_at, updated_by, deleted, enc, data FROM record " +
                "WHERE user = ? AND seq > ? ORDER BY seq LIMIT ?",
        ).use { ps ->
            ps.setString(1, user); ps.setLong(2, from); ps.setInt(3, pageSize + 1)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rows += rs.getLong(1) to SyncRecord(
                        table = rs.getString(2), id = rs.getString(3), updatedAt = rs.getLong(4),
                        updatedBy = rs.getString(5), deleted = rs.getInt(6) != 0, enc = rs.getInt(7),
                        data = rs.getString(8),
                    )
                }
            }
        }
        val hasMore = rows.size > pageSize
        val page = if (hasMore) rows.subList(0, pageSize) else rows
        // No rows: the current max seq. Never goes backwards (seq only grows and since <= maxSeq here).
        val cursor = page.lastOrNull()?.first ?: seq
        SyncPage(page.map { it.second }, hasMore, cursor, epoch)
    }

    /** Wipes the caller's namespace and rotates its epoch. Returns (records deleted, new epoch). */
    suspend fun deleteUser(user: String): Pair<Int, String> = transaction {
        val n = conn.prepareStatement("DELETE FROM record WHERE user = ?").use { ps ->
            ps.setString(1, user); ps.executeUpdate()
        }
        n to rotateEpoch(user)
    }

    suspend fun epoch(user: String): String = transaction { epochOf(user) }

    suspend fun count(user: String): Int = transaction {
        conn.prepareStatement("SELECT COUNT(*) FROM record WHERE user = ?").use { ps ->
            ps.setString(1, user); ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }
    }

    suspend fun maxSeq(): Long = transaction { metaGet("seq")!!.toLong() }

    private fun isNewer(user: String, r: SyncRecord): Boolean =
        conn.prepareStatement("SELECT updated_at, updated_by FROM record WHERE user = ? AND tbl = ? AND id = ?").use { ps ->
            ps.setString(1, user); ps.setString(2, r.table); ps.setString(3, r.id)
            ps.executeQuery().use { rs ->
                if (!rs.next()) return@use true
                val at = rs.getLong(1)
                val by = rs.getString(2)
                // Same ordering as the client: compare updatedAt, then updatedBy (Kotlin String order).
                r.updatedAt > at || (r.updatedAt == at && r.updatedBy > by)
            }
        }

    private fun epochOf(user: String): String = metaGet("epoch:$user") ?: rotateEpoch(user)

    private fun rotateEpoch(user: String): String {
        val bytes = ByteArray(12).also(random::nextBytes)
        val e = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        metaSet("epoch:$user", e)
        return e
    }

    private fun metaGet(k: String): String? =
        conn.prepareStatement("SELECT v FROM meta WHERE k = ?").use { ps ->
            ps.setString(1, k)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }

    private fun metaSet(k: String, v: String) {
        conn.prepareStatement("INSERT INTO meta(k, v) VALUES(?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v").use { ps ->
            ps.setString(1, k); ps.setString(2, v); ps.executeUpdate()
        }
    }

    override fun close() {
        runCatching { conn.close() }
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}

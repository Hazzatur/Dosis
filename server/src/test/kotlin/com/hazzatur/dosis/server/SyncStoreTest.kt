package com.hazzatur.dosis.server

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SyncStoreTest {
    private fun tempDb() = Files.createTempDirectory("dosis-store-test").resolve("sub/dosis.db")

    @Test
    fun persistsAcrossReopenWithWal() = runBlocking {
        val path = tempDb()
        val epoch = SyncStore(path.toString()).use { s ->
            s.sync("alice", 0, listOf(rec("a"), rec("b")), 500)
            s.epoch("alice")
        }
        SyncStore(path.toString()).use { s ->
            assertEquals(2, s.maxSeq())
            assertEquals(epoch, s.epoch("alice"))
            val page = s.sync("alice", 0, emptyList(), 500)
            assertEquals(listOf("a", "b"), page.changes.map { it.id })
        }
        DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
            c.createStatement().use { st ->
                st.executeQuery("PRAGMA journal_mode").use { rs -> rs.next(); assertEquals("wal", rs.getString(1)) }
                st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); assertEquals(1, rs.getInt(1)) }
            }
        }
        path.parent.parent.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun refusesNewerSchema() {
        val path = tempDb()
        Files.createDirectories(path.parent)
        DriverManager.getConnection("jdbc:sqlite:$path").use { c -> c.createStatement().use { it.execute("PRAGMA user_version=99") } }
        assertFailsWith<IllegalStateException> { SyncStore(path.toString()) }
        path.parent.parent.toFile().deleteRecursively()
    }

    @Test
    fun concurrentPushesGetUniqueOrderedSeqs() = runBlocking {
        val path = tempDb()
        SyncStore(path.toString()).use { s ->
            (1..20).map { i ->
                async(kotlinx.coroutines.Dispatchers.Default) {
                    s.sync(if (i % 2 == 0) "alice" else "bob", 0, (1..10).map { rec("r$i-$it") }, 500)
                }
            }.awaitAll()
            assertEquals(200, s.maxSeq())
            val alice = s.sync("alice", 0, emptyList(), 500)
            val bob = s.sync("bob", 0, emptyList(), 500)
            assertEquals(100, alice.changes.size)
            assertEquals(100, bob.changes.size)
            assertEquals(200, (alice.changes + bob.changes).map { it.id }.toSet().size)
            assertTrue(alice.cursor <= 200 && bob.cursor <= 200)
        }
        path.parent.parent.toFile().deleteRecursively()
        Unit
    }
}

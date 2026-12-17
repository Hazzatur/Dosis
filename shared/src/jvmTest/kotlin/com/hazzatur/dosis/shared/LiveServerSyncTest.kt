package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * End-to-end against a REAL running server (skipped unless configured), synthetic data only:
 *
 *   DOSIS_TOKENS=demo:dsk_test_token_123456,demo:dsk_test_token_second ./gradlew :server:run   (or the podman image)
 *   DOSIS_LIVE_URL=http://127.0.0.1:8080 DOSIS_LIVE_TOKEN=dsk_test_token_123456 \
 *     DOSIS_LIVE_TOKEN2=dsk_test_token_second ./gradlew :shared:jvmTest --tests '*LiveServerSyncTest*'
 *
 * WARNING: it deletes all data of the token's user on that server.
 */
class LiveServerSyncTest {
    private val url = System.getenv("DOSIS_LIVE_URL")
    private val token = System.getenv("DOSIS_LIVE_TOKEN")
    private val token2 = System.getenv("DOSIS_LIVE_TOKEN2") ?: token

    private class Phone(name: String, url: String, token: String) {
        val db = memoryDb()
        val repo = DosisRepository(db, name, Clock.System)
        val backend = HttpSyncBackend.create(url, token)
        val state = MemoryStateStore()
        suspend fun sync() = SyncEngine(repo, backend, state).syncOnce()
    }

    @Test fun twoPhonesThroughTheRealServer() = runBlocking {
        assumeTrue("DOSIS_LIVE_URL/DOSIS_LIVE_TOKEN not set", url != null && token != null)
        val a = Phone("live-a", url!!, token!!)
        val b = Phone("live-b", url, token2!!)
        try {
            assertEquals(1, a.backend.info().protocol)
            a.backend.deleteRemoteData() // clean namespace for this user

            a.repo.importPrescription(PrescriptionFile.parse(SAMPLE_RX))
            val firstA = a.sync()
            assertTrue(firstA.pushed > 0, "A pushed nothing")

            b.sync()
            assertEquals(a.db.medications().all().map { it.id }.toSet(), b.db.medications().all().map { it.id }.toSet())
            fun logged(p: Phone) = runBlocking { p.db.doses().everything().filter { it.status != DoseStatus.PLANNED }.associate { it.id to it.status } }
            assertEquals(logged(a), logged(b))

            // B logs a dose; A sees it after one round trip.
            val next = b.db.doses().everything().filter { it.status == DoseStatus.PLANNED }.minBy { it.plannedAt }
            b.repo.take(next.id)
            b.sync(); a.sync()
            assertEquals(DoseStatus.TAKEN, a.db.doses().byId(next.id)!!.status)

            // Delete on the server: epoch rotates, A re-uploads everything on its next sync, B converges.
            val del = a.backend.deleteRemoteData()
            assertTrue(del.deleted > 0)
            val again = a.sync()
            assertTrue(again.pushed > 0, "A did not re-push after the epoch change")
            b.sync()
            assertEquals(logged(a), logged(b))
            assertNotEquals("", del.epoch)

            assertFailsWith<SyncAuthException> { HttpSyncBackend.create(url, "dsk_wrong_token").info() }
            Unit
        } finally {
            a.db.close(); b.db.close()
        }
    }
}

package com.hazzatur.dosis.shared

import androidx.room3.executeSQL
import androidx.room3.withWriteTransaction
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.sync.SyncBackend
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncEngine
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * A v0.6 client in a v0.7 household (plan §4.9–4.10, RT C3/H1): it never sends person keys, skips `person` records and
 * drops the keys of what it stores. Modelled by a stripping backend plus a database whose person columns are reset to
 * the migrated default after every step (v0.6 has no such columns). [upgrade] turns it into a v0.7 phone that was
 * installed over v0.6 without being opened: migrated rows (default person, stamp 0) and a pending full re-pull.
 */
class LegacyV06Client(val name: String, val server: FakeSyncServer, start: Instant) {
    val db = memoryDb()
    val clock = MutableClock(start)
    val repo = DosisRepository(db, name, clock)
    val state = MemoryStateStore()
    var legacy = true
        private set

    private val backend = object : SyncBackend {
        override val key = "fake:server"
        override suspend fun exchange(request: SyncRequest): SyncResponse {
            if (!legacy) return server.exchange(request)
            val sent = request.copy(changes = request.changes.filter { it.table != SyncTables.PERSON }.map(SyncCodec::stripPersonKeys))
            val r = server.exchange(sent)
            // v0.6 SyncMerger: `person` -> skipped; entities decode with ignoreUnknownKeys (keys dropped).
            return r.copy(changes = r.changes.filter { it.table != SyncTables.PERSON }.map(SyncCodec::stripPersonKeys))
        }
    }
    val engine = SyncEngine(repo, backend, state)

    /** What a v0.6 database stores: no person columns (= the migrated default, stamp 0). Stamps and dirty untouched. */
    suspend fun forgetPeople() {
        if (!legacy) return
        db.withWriteTransaction {
            for (t in listOf("prescription", "medication", "vital", "instruction", "appointment")) {
                executeSQL("UPDATE `$t` SET personId = 'person-default', personAt = 0, personBy = ''")
            }
            executeSQL("UPDATE medication SET groupName = ''")
            executeSQL("DELETE FROM person")
        }
    }

    suspend fun sync() = engine.syncOnce().also { forgetPeople() }

    /** Install v0.7 over it: the migration (= what [forgetPeople] left, plus the default row) and the pending re-pull. */
    suspend fun upgrade() {
        forgetPeople()
        repo.ensureDefaultPerson()
        legacy = false
        state.fullPullDone = false
    }

    fun close() = db.close()
}

class LegacyV06SyncTest {
    private var wall = at(14, 9)
    private val server = FakeSyncServer { wall.toEpochMilliseconds() }
    private val a = Device("phone-a", server, wall)
    private val b = Device("phone-b", server, wall)
    private val c = LegacyV06Client("phone-c", server, wall)
    private val extra = ArrayList<Device>()

    @AfterTest fun close() { a.close(); b.close(); c.close(); extra.forEach { it.close() } }

    private fun tick(minutes: Int = 1) {
        wall = Instant.fromEpochMilliseconds(wall.toEpochMilliseconds() + minutes * 60_000L)
        listOf(a.clock, b.clock, c.clock).forEach { it.instant = wall }
        extra.forEach { it.clock.instant = wall }
    }

    private fun serverPerson(id: String): String? =
        server.record(SyncTables.MEDICATION, id)?.data?.let { kotlinx.serialization.json.Json.parseToJsonElement(it).jsonObject["personId"]?.jsonPrimitive?.content }

    /** Household: Uno + Dos created on A, a medicine for each, everyone synced (C is still v0.6). */
    private suspend fun household(): Pair<MedicationEntity, MedicationEntity> {
        val uno = a.repo.addPerson("Persona Uno", "Uno")
        val dos = a.repo.addPerson("Persona Dos", "Dos")
        val mu = a.repo.importFor(uno.id, dailyRx("Uno rx", "Testamol", "08:00")).second
        val md = a.repo.importFor(dos.id, dailyRx("Dos rx", "Placebina", "20:00")).second
        tick(); a.sync(); b.sync(); c.sync()
        assertEquals(uno.id, b.db.medications().byId(mu.id)!!.personId)
        assertEquals(PersonEntity.DEFAULT_ID, c.db.medications().byId(mu.id)!!.personId, "v0.6 can't store it")
        return mu to md
    }

    @Test fun aV06EditDoesNotMoveMedicinesAndTheServerHeals() = runTest {
        val (mu, md) = household()
        // C (v0.6) edits Uno's medicine: the server copy loses its person keys.
        tick()
        c.repo.saveMedication(c.db.medications().byId(mu.id)!!.copy(instructions = "with food"))
        c.forgetPeople()
        c.sync()
        assertEquals(null, serverPerson(mu.id))
        // A and B keep Uno (person stamp > 0), take C's edit and re-publish the assignment.
        tick(); a.sync(); b.sync(); a.sync(); b.sync()
        for (d in listOf(a, b)) {
            val m = d.db.medications().byId(mu.id)!!
            assertEquals("with food", m.instructions)
            assertEquals(a.db.medications().byId(mu.id)!!.personId, m.personId)
            assertTrue(d.repo.dirtyRecords(10).isEmpty())
        }
        assertEquals(a.db.medications().byId(mu.id)!!.personId, serverPerson(mu.id), "healed on the server")
        // C stores the healed copy without re-pushing anything (no loop).
        c.sync()
        assertTrue(c.repo.dirtyRecords(10).isEmpty())
        val before = server.size
        tick(); a.sync(); b.sync(); c.sync()
        assertEquals(before, server.size)
        assertEquals(md.personId, b.db.medications().byId(md.id)!!.personId)
    }

    @Test fun aFreshV07DeviceJoiningBeforeAnyHealPushesNothing() = runTest {
        val (mu, _) = household()
        tick()
        c.repo.saveMedication(c.db.medications().byId(mu.id)!!.copy(instructions = "with food"))
        c.forgetPeople()
        c.sync()
        val d = Device("phone-d", server, wall).also { extra += it }
        val result = d.sync()
        assertEquals(0, result.pushed)
        assertTrue(d.repo.dirtyRecords(100).isEmpty())
        // It got the people and (for the stripped row) the default person with stamp 0: a guess it never pushes.
        assertEquals(PersonEntity.DEFAULT_ID, d.db.medications().byId(mu.id)!!.personId)
        assertEquals(0L, d.db.medications().byId(mu.id)!!.personAt)
        // Once A heals, D gets the right person.
        tick(); a.sync(); d.sync()
        assertEquals(a.db.medications().byId(mu.id)!!.personId, d.db.medications().byId(mu.id)!!.personId)
        assertTrue(d.repo.dirtyRecords(100).isEmpty())
    }

    @Test fun anEpochResetWithV06PushingFirstStillEndsWithThePersonOnTheServer() = runTest {
        val (mu, md) = household()
        server.wipe()
        tick()
        c.sync() // re-pushes everything it has, without keys, with the original stamps
        assertEquals(null, serverPerson(mu.id))
        a.sync(); a.sync()
        assertEquals(mu.personId, serverPerson(mu.id))
        assertEquals(md.personId, serverPerson(md.id))
        b.sync()
        assertEquals(mu.personId, b.db.medications().byId(mu.id)!!.personId)
    }

    @Test fun aV06PhoneUpgradedLaterGetsEveryPersonBackAndPushesNothing() = runTest {
        val (mu, md) = household()
        val dirtyBefore = c.repo.dirtyRecords(1000).map { DosisRepository.syncKey(it) }
        assertTrue(dirtyBefore.isEmpty())
        c.upgrade()
        val requestsBefore = server.requests.size
        val r = c.sync()
        assertEquals(0, r.pushed)
        assertTrue(server.requests.drop(requestsBefore).all { it.changes.isEmpty() }, "nothing pushed")
        assertEquals(null, server.requests[requestsBefore].since, "the first v0.7 run pulls from the start")
        assertEquals(mu.personId, c.db.medications().byId(mu.id)!!.personId)
        assertEquals(md.personId, c.db.medications().byId(md.id)!!.personId)
        assertEquals(setOf("Persona Uno", "Persona Dos"), c.repo.people().map { it.name }.filter { it.isNotBlank() }.toSet())
        assertTrue(c.repo.dirtyRecords(1000).isEmpty())
        assertTrue(c.state.fullPullDone)
        // Later runs are incremental again.
        val n = server.requests.size
        c.sync()
        assertTrue(server.requests[n].since != null)
    }

    /** RT H1: A moves the medicine Uno → Dos while C (v0.6) edits it and B was offline: the move survives everywhere. */
    @Test fun aMoveRacingAV06EditSurvives() = runTest {
        val (mu, md) = household()
        val dos = md.personId
        tick()
        a.repo.movePerson(mu.id, dos)
        a.sync()
        tick()
        c.repo.saveMedication(c.db.medications().byId(mu.id)!!.copy(instructions = "after lunch"))
        c.forgetPeople()
        c.sync() // replaces A's move on the server with a keyless copy
        tick()
        b.sync() // never saw the move: keeps Uno and heals with its older assignment
        tick()
        a.sync(); b.sync(); a.sync(); b.sync(); c.sync()
        for (d in listOf(a, b)) {
            val m = d.db.medications().byId(mu.id)!!
            assertEquals(dos, m.personId, d.name)
            assertEquals("after lunch", m.instructions, d.name)
        }
        assertEquals(dos, serverPerson(mu.id))
    }

    @Test fun aV06ServerRejectsOnlyPeople() = runTest {
        server.acceptedTables = SyncTables.ALL - SyncTables.PERSON
        val uno = a.repo.addPerson("Persona Uno", "Uno")
        a.repo.importFor(uno.id, dailyRx("Uno rx", "Testamol", "08:00"))
        val r = a.sync()
        assertEquals(setOf(SyncTables.PERSON), r.rejectedTables)
        assertTrue(SyncTables.MEDICATION in r.acceptedTables)
        assertTrue(SyncTables.PERSON !in r.acceptedTables)
        // B sees the medicine with an unknown person ("?"), which rings (fail-open).
        b.sync()
        val m = b.db.medications().all().single()
        assertEquals(uno.id, m.personId)
        assertEquals(null, b.repo.person(uno.id))
        // Updated server: the person goes through on the next run (it stayed dirty).
        server.acceptedTables = SyncTables.ALL
        tick()
        val r2 = a.sync()
        assertTrue(SyncTables.PERSON in r2.acceptedTables)
        assertTrue(r2.rejectedTables.isEmpty())
        b.sync()
        assertEquals("Persona Uno", b.repo.person(uno.id)!!.name)
    }
}

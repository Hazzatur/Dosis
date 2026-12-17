package com.hazzatur.dosis.server

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * v0.7 multi-person on the server (0.7.0), seen from both client generations (plan-final §4, §11 interop):
 * - a v0.7 client stores `person` records and person keys inside `data`;
 * - a v0.6 client (tok-a2 / "device-c" below) keeps syncing: it pulls `person` records (and skips them on its side),
 *   its cursor advances past them, and nothing it sends can change or delete a person record.
 * A v0.6 client re-encodes the rows it edits WITHOUT the person keys (it decodes with ignoreUnknownKeys); the server
 * stores that copy verbatim (LWW, opaque data) and v0.7 clients heal it with a fresh stamp (client rule 6 / heal).
 * Synthetic data only.
 */
class PeopleCompatTest {

    private val uno = "person-0b6c3c1e-uno"
    private val v07 = "tok-a1" // device-a, v0.7
    private val v06 = "tok-a2" // device-c, v0.6 (same household account)

    private fun personRec(id: String = uno, at: Long = T0 - 60_000, label: String = "Uno", deleted: Boolean = false) = rec(
        id, updatedAt = at, by = "device-a", table = SyncTables.PERSON, deleted = deleted,
        data = """{"id":"$id","name":"Persona $label","label":"$label","colorArgb":null,"sortOrder":1,"createdAt":${T0 - 120_000},""" +
            """"updatedAt":$at,"updatedBy":"device-a","deleted":$deleted}""",
    )

    /** A medication as v0.7 encodes it (person keys last, as in protocol/person-record-golden.json). */
    private fun medV07(at: Long, by: String = "device-a", person: String = uno, name: String = "Testamol") = rec(
        "med-1", updatedAt = at, by = by, table = SyncTables.MEDICATION,
        data = """{"id":"med-1","prescriptionId":null,"name":"$name","strength":"75 mg","updatedAt":$at,"updatedBy":"$by",""" +
            """"deleted":false,"personId":"$person","personAt":$at,"personBy":"$by","groupName":""}""",
    )

    /** What a v0.6 client pushes for the same row: its own encoding, without the keys it never knew. */
    private fun SyncRecord.asV06(at: Long = updatedAt, by: String = updatedBy, name: String? = null): SyncRecord {
        val o = Json.parseToJsonElement(data).jsonObject
        val kept = o.filterKeys { it !in PERSON_KEYS }.toMutableMap()
        if (name != null) kept["name"] = Json.parseToJsonElement("\"$name\"")
        return copy(updatedAt = at, updatedBy = by, data = JsonObject(kept).toString())
    }

    private fun personId(r: SyncRecord): String? =
        Json.parseToJsonElement(r.data).jsonObject["personId"]?.toString()?.trim('"')

    @Test
    fun aV06ClientKeepsSyncingWithAHouseholdThatHasPeople() = serverTest { ctx ->
        val person = personRec()
        val med = medV07(T0 - 50_000)
        val a1 = client.sync(v07, changes = listOf(person, med)).syncBody()
        assertTrue(a1.rejected.isEmpty())

        // v0.6 pulls from the beginning: it receives the person record (and skips it client-side), cursor past it.
        val c1 = client.sync(v06, device = "device-c").syncBody()
        assertEquals(listOf(person, med), c1.changes)
        assertEquals("2", c1.cursor)

        // v0.6 logs a dose and adds a vital of its own (no person keys): accepted, person untouched.
        val dose = rec("med-1@1797134400", by = "device-c", data = """{"id":"med-1@1797134400","medicationId":"med-1","status":"TAKEN"}""")
        val vital = rec("v-c1", by = "device-c", table = SyncTables.VITAL, data = """{"id":"v-c1","pulse":70}""")
        val c2 = client.sync(v06, since = c1.cursor, changes = listOf(dose, vital), device = "device-c").syncBody()
        assertTrue(c2.rejected.isEmpty())
        assertEquals(listOf(dose, vital), c2.changes, "only its own echo, never the person record again")
        assertTrue(client.sync(v06, since = c2.cursor, device = "device-c").syncBody().changes.isEmpty())

        // The v0.7 device gets just the v0.6 changes; a fresh device still gets the person record unchanged.
        assertEquals(listOf(dose, vital), client.sync(v07, since = a1.cursor).syncBody().changes)
        val fresh = client.sync(v07, device = "device-d").syncBody().changes
        assertEquals(person, fresh.single { it.table == SyncTables.PERSON })
        assertEquals(4, ctx.store.count("alice"))
    }

    @Test
    fun aV06EditDropsPersonKeysOnlyUntilAV07DeviceHealsIt() = serverTest {
        val person = personRec()
        client.sync(v07, changes = listOf(person, medV07(T0 - 50_000)))

        // v0.6 renames the medicine: the server stores its copy as sent (no person keys), person row untouched.
        val edit = medV07(T0 - 50_000).asV06(at = T0 - 40_000, by = "device-c", name = "Testamol forte")
        client.sync(v06, changes = listOf(edit), device = "device-c")
        val afterEdit = client.sync(v07, device = "device-d").syncBody().changes
        assertEquals(edit, afterEdit.single { it.table == SyncTables.MEDICATION })
        assertEquals(null, personId(edit))
        assertEquals(person, afterEdit.single { it.table == SyncTables.PERSON })

        // The v0.7 device heals with a fresh stamp: the server copy regains the person, the v0.6 device receives it.
        val healed = medV07(T0 - 30_000, name = "Testamol forte")
        val cursorC = client.sync(v06, device = "device-c").syncBody().cursor
        client.sync(v07, changes = listOf(healed))
        val c = client.sync(v06, since = cursorC, device = "device-c").syncBody().changes
        assertEquals(listOf(healed), c)
        assertEquals(uno, personId(c.single()))

        // A late replay of the old v0.6 copy is older: no-op, the healed copy stays.
        client.sync(v06, changes = listOf(edit), device = "device-c")
        assertEquals(healed, client.sync(v07, device = "device-d").syncBody().changes.single { it.table == SyncTables.MEDICATION })
    }

    @Test
    fun equalStampsNeverReplaceSoHealMustRestamp() = serverTest {
        // After an epoch reset a v0.6 device re-pushes its stripped copy with the ORIGINAL stamp first.
        val original = medV07(T0 - 50_000)
        client.sync(v07, changes = listOf(personRec(), original))
        client.deleteData(v06)
        client.sync(v06, changes = listOf(original.asV06()), device = "device-c")

        // The v0.7 device re-pushing the same stamp ties: the server keeps the first copy (LWW, equal = no-op)...
        client.sync(v07, changes = listOf(personRec(), original))
        val tie = client.sync(v07, device = "device-d").syncBody().changes
        assertEquals(null, personId(tie.single { it.table == SyncTables.MEDICATION }))
        assertEquals(personRec(), tie.single { it.table == SyncTables.PERSON }, "people come back with the v0.7 re-push")

        // ...so the client heal re-stamps, and then it wins.
        client.sync(v07, changes = listOf(medV07(T0 - 10_000)))
        val won = client.sync(v07, device = "device-d").syncBody().changes.single { it.table == SyncTables.MEDICATION }
        assertEquals(uno, personId(won))
    }

    @Test
    fun aDeleteFromAV06DeviceRotatesTheEpochAndPeopleAreRePushed() = serverTest { ctx ->
        val a = client.sync(v07, changes = listOf(personRec(), medV07(T0 - 50_000))).syncBody()
        val del = client.deleteData(v06)
        assertEquals(io.ktor.http.HttpStatusCode.OK, del.status)
        val next = client.sync(v07, since = a.cursor).syncBody()
        assertNotEquals(a.epoch, next.epoch, "the v0.7 device sees a new epoch and pushes everything again")
        val again = client.sync(v07, since = next.cursor, changes = listOf(personRec(), medV07(T0 - 50_000))).syncBody()
        assertTrue(again.rejected.isEmpty())
        assertEquals(2, ctx.store.count("alice"))
    }

    @Test
    fun personTombstoneKeepsNameAndLabelAndUndeleteWins() = serverTest {
        client.sync(v07, changes = listOf(personRec()))
        val tomb = personRec(at = T0 - 20_000, deleted = true)
        client.sync(v07, changes = listOf(tomb))
        val got = client.sync(v06, device = "device-c").syncBody().changes.single()
        assertEquals(tomb, got)
        assertTrue(got.deleted)
        assertTrue(got.data.contains("\"label\":\"Uno\""))
        val restored = personRec(at = T0 - 10_000)
        client.sync(v07, changes = listOf(restored))
        assertFalse(client.sync(v07, device = "device-d").syncBody().changes.single().deleted)
    }

    @Test
    fun unknownTablesAreStillRejectedOneByOne() = serverTest {
        // A newer client (or a typo) still gets unknown_table for tables this server doesn't know; the rest applies.
        // This is how a v0.7 client learns a server is older (person -> unknown_table on a v0.6 server).
        val group = rec("g-1", table = "group", data = """{"id":"g-1"}""")
        val r = client.sync(v07, changes = listOf(personRec(), group, medV07(T0 - 50_000), rec("x", table = "Person"))).syncBody()
        assertEquals(
            listOf(RejectedRecord("group", "g-1", RejectReason.UNKNOWN_TABLE), RejectedRecord("Person", "x", RejectReason.UNKNOWN_TABLE)),
            r.rejected,
        )
        assertEquals(listOf(SyncTables.PERSON, SyncTables.MEDICATION), r.changes.map { it.table })
    }

    @Test
    fun peopleBelongToOneAccountOnly() = serverTest {
        // One account = one household; another account never sees its people (and there is no per-person access).
        client.sync(v07, changes = listOf(personRec()))
        assertTrue(client.sync("tok-b", device = "bob-1").syncBody().changes.isEmpty())
        assertEquals(1, client.sync(v06, device = "device-c").syncBody().changes.size)
    }

    @Test
    fun personRowsNeedNoSchemaChangeSoA06ServerCanStillOpenTheFile() = runBlocking {
        val path = Files.createTempDirectory("dosis-people-store").resolve("dosis.db")
        try {
            SyncStore(path.toString()).use { it.sync("alice", 0, listOf(personRec(), medV07(T0 - 50_000)), 500) }
            DriverManager.getConnection("jdbc:sqlite:$path").use { c ->
                c.createStatement().use { st ->
                    st.executeQuery("PRAGMA user_version").use { rs -> rs.next(); assertEquals(1, rs.getInt(1)) }
                    st.executeQuery("SELECT tbl FROM record ORDER BY seq").use { rs ->
                        val tables = buildList { while (rs.next()) add(rs.getString(1)) }
                        assertEquals(listOf(SyncTables.PERSON, SyncTables.MEDICATION), tables)
                    }
                }
            }
            assertEquals(1, SyncStore.SCHEMA_VERSION, "0.6 and 0.7 servers share schema 1: up- and downgrade need no migration")
        } finally {
            path.parent.toFile().deleteRecursively()
        }
    }

    private companion object {
        val PERSON_KEYS = setOf("personId", "personAt", "personBy", "groupName")
    }
}

package com.hazzatur.dosis.shared

import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The patient's phone: a realistic v0.6 household database (60 days of TAKEN / SKIPPED / UNKNOWN, PRN, a stopped and
 * resumed course, a deleted medicine, vitals, an answered question, half of it synced with a second phone, the rest
 * dirty). The fixture was written by v0.6 code (fe6479e, throw-away generator in the probe worktree) together with what
 * v0.6 itself answered at that moment (`v06-household.expect.json`).
 *
 * The rows are written with raw SQL into a schema-2 file, which the production builder then migrates to v3. Everything
 * the reminders and sync depend on must answer exactly as v0.6 did: the armed alarm, the due alerts with their
 * bookkeeping, the push queue (no re-push), "has exchanged data", the stamp clock's seed and every row (minus the new
 * person fields, which are all the default person).
 */
class V06HouseholdUpgradeTest {
    private val schemaDir = File("schemas").takeIf { it.isDirectory } ?: File("shared/schemas")
    private val tmp = Files.createTempDirectory("dosis-v06")
    private val dbFile = tmp.resolve("dosis.db").toString()

    @AfterTest fun cleanup() { tmp.toFile().deleteRecursively() }

    private fun resource(name: String) = requireNotNull(javaClass.getResource("/fixtures/$name")) { name }.readText()

    private val backupJson = resource("v06-household.backup.json")
    private val expect = Json.parseToJsonElement(resource("v06-household.expect.json")).jsonObject

    private val tables = listOf(
        "prescriptions" to "prescription", "medications" to "medication", "doses" to "dose",
        "vitals" to "vital", "instructions" to "instruction", "appointments" to "appointment",
    )

    private fun createV2File() {
        val schema2 = Json.parseToJsonElement(File(schemaDir, "com.hazzatur.dosis.shared.db.AppDatabase/2.json").readText())
            .jsonObject.getValue("database").jsonObject
        BundledSQLiteDriver().open(dbFile).let { c ->
            schema2.getValue("entities").jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o.getValue("tableName").jsonPrimitive.content
                c.execSQL(o.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i -> c.execSQL(i.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema2.getValue("setupQueries").jsonArray.forEach { c.execSQL(it.jsonPrimitive.content) }
            c.execSQL("PRAGMA user_version = 2")
            c.insertAll(Json.parseToJsonElement(backupJson).jsonObject)
            c.close()
        }
    }

    /** Raw SQL inserts of every row of the v1 backup (the backup is a faithful row dump: dirty and alert fields included). */
    private fun SQLiteConnection.insertAll(backup: JsonObject) {
        execSQL("BEGIN")
        for ((key, table) in tables) {
            for (row in backup.getValue(key).jsonArray) {
                val o = row.jsonObject
                val cols = o.keys.toList()
                prepare("INSERT INTO `$table` (${cols.joinToString { "`$it`" }}) VALUES (${cols.joinToString { "?" }})").use { st ->
                    cols.forEachIndexed { i, c -> st.bind(i + 1, o.getValue(c)) }
                    st.step()
                }
            }
        }
        execSQL("COMMIT")
    }

    private fun androidx.sqlite.SQLiteStatement.bind(i: Int, v: JsonElement) {
        val p = v as? JsonPrimitive
        when {
            p == null || p is JsonNull -> bindNull(i)
            p.isString -> bindText(i, p.content)
            p.booleanOrNull != null -> bindLong(i, if (p.boolean) 1 else 0)
            p.longOrNull != null -> bindLong(i, p.long)
            else -> bindDouble(i, p.content.toDouble())
        }
    }

    private fun open(): AppDatabase = Room.databaseBuilder<AppDatabase>(dbFile)
        .setDriver(BundledSQLiteDriver())
        .addMigrations(*AppDatabase.MIGRATIONS)
        .build()

    private val newKeys = setOf("personId", "personAt", "personBy", "groupName")

    /** The backup JSON without the v0.7 additions (and without exportedAt), for an exact comparison with v0.6's dump. */
    private fun comparable(json: String): JsonObject {
        val o = Json.parseToJsonElement(json).jsonObject
        return JsonObject(o.filterKeys { it !in setOf("exportedAt", "version", "people") }.mapValues { (k, v) ->
            if (k in tables.map { it.first }) kotlinx.serialization.json.JsonArray(v.jsonArray.map { r -> JsonObject(r.jsonObject.filterKeys { it !in newKeys }) }) else v
        })
    }

    @Test fun aV06HouseholdUpgradesWithoutChangingWhatRingsOrWhatSyncs() = runTest {
        createV2File()
        val db = open()
        try {
            val now = expect.getValue("nowMs").jsonPrimitive.long
            val repo = DosisRepository(db, expect.getValue("deviceId").jsonPrimitive.content, MutableClock(Instant.fromEpochMilliseconds(now)))

            // Every row is exactly as v0.6 dumped it (stamps, dirty flags and reminder bookkeeping included).
            val after = Backup.from(db, now)
            assertEquals(comparable(backupJson), comparable(Backup.encode(after)))
            // ... and belongs to the default person, with no person stamp and no group.
            assertTrue(after.medications.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L && it.personBy == "" && it.groupName == "" })
            assertTrue(after.prescriptions.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L })
            assertTrue(after.vitals.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L })
            assertTrue(after.instructions.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L })
            assertTrue(after.appointments.all { it.personId == PersonEntity.DEFAULT_ID && it.personAt == 0L })
            assertEquals(listOf(PersonEntity.DEFAULT), db.people().everything())

            // Same order of calls as the generator (nextAlertAt and collectDueAlerts write device-local bookkeeping).
            val dirtyIds = repo.dirtyRecords(Int.MAX_VALUE / 2).map { "${it.table}/${it.id}" }.sorted()
            assertEquals(expect.getValue("dirtyIds").jsonArray.map { it.jsonPrimitive.content }, dirtyIds, "no re-push is queued")
            assertEquals(expect.getValue("hasExchangedData").jsonPrimitive.boolean, repo.hasExchangedData())
            assertEquals(expect.getValue("hlcSeed").jsonPrimitive.long, repo.hlc.peek())
            assertEquals(expect.getValue("nextAlertAt").jsonPrimitive.longOrNull, repo.nextAlertAt())
            val due = repo.collectDueAlerts()
            val expectedDue = expect.getValue("dueAlerts").jsonObject.mapKeys { it.key.toLong() }.mapValues { (_, v) ->
                v.jsonArray.map { d -> Triple(d.jsonObject.getValue("id").jsonPrimitive.content, d.jsonObject.getValue("alertCount").jsonPrimitive.int, d.jsonObject.getValue("nextAlertAt").jsonPrimitive.longOrNull) }
            }
            assertTrue(expectedDue.isNotEmpty())
            assertEquals(expectedDue, due.mapValues { (_, v) -> v.map { Triple(it.id, it.alertCount, it.nextAlertAt) } })
            assertEquals(expect.getValue("nextAlertAtAfter").jsonPrimitive.longOrNull, repo.nextAlertAt())
        } finally {
            db.close()
        }
    }
}

package com.hazzatur.dosis.shared

import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.Migrations
import com.hazzatur.dosis.shared.repo.DoseLogic
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v0.2 (schema 1) -> v0.3 (schema 2). The patient's phone holds a schema-1 database: upgrading must keep every
 * row exactly as it was (stamps and dirty flags included) and backfill the amount of every logged dose.
 */
class MigrationTest {
    private val schemaDir = File("schemas").takeIf { it.isDirectory } ?: File("shared/schemas")
    private val tmp = Files.createTempDirectory("dosis-mig")
    private val dbFile = tmp.resolve("dosis.db")

    @get:Rule
    val helper = MigrationTestHelper(schemaDir.toPath(), tmp.resolve("helper.db"), BundledSQLiteDriver(), AppDatabase::class)

    @AfterTest fun cleanup() { tmp.toFile().deleteRecursively() }

    /** Synthetic v1 rows: a logged, a skipped, an unknown, a planned, a tombstoned-logged and an orphan dose. */
    private fun SQLiteConnection.seedV1() {
        execSQL(
            "INSERT INTO medication (id, prescriptionId, name, strength, form, doseAmount, doseUnit, instructions, colorArgb, " +
                "scheduleJson, stoppedAt, createdAt, updatedAt, updatedBy, deleted, dirty) VALUES " +
                "('m1', NULL, 'Med A', '500 mg', 'TABLET', 0.5, 'tablet', '', NULL, '{}', NULL, 1, 100, 'phone', 0, 1), " +
                "('m2', NULL, 'Med B', '', 'SYRUP', 5.0, 'mL', '', NULL, '{}', NULL, 1, 200, 'phone', 1, 0)"
        )
        fun dose(id: String, med: String, planned: Long, status: String, actual: String, next: String, upd: Long, by: String, deleted: Int, dirty: Int) =
            "('$id', '$med', $planned, '$status', $actual, $next, 2, 'n', $upd, '$by', $deleted, $dirty)"
        execSQL(
            "INSERT INTO dose (id, medicationId, plannedAt, status, actualAt, nextAlertAt, alertCount, note, updatedAt, updatedBy, deleted, dirty) VALUES " +
                listOf(
                    dose("m1@1", "m1", 1000, "TAKEN", "1010", "NULL", 5000, "phone", 0, 1),
                    dose("m1@2", "m1", 2000, "SKIPPED", "2010", "NULL", 6000, "other", 0, 0),
                    dose("m1@3", "m1", 3000, "UNKNOWN", "NULL", "NULL", 7000, "phone", 0, 1),
                    dose("m1@4", "m1", 4000, "PLANNED", "NULL", "4000", 0, "", 0, 0),
                    dose("m2@prn-x", "m2", 1500, "TAKEN", "1500", "NULL", 8000, "phone", 1, 1),
                    dose("gone@1", "gone", 1200, "TAKEN", "1200", "NULL", 9000, "phone", 0, 1),
                ).joinToString(", ")
        )
    }

    private data class Row(val values: List<Any?>)

    private fun SQLiteConnection.rows(sql: String): List<Row> = prepare(sql).use { st ->
        buildList {
            while (st.step()) add(Row((0 until st.getColumnCount()).map { i -> if (st.isNull(i)) null else st.getText(i) }))
        }
    }

    private val v1Columns = "id, medicationId, plannedAt, status, actualAt, nextAlertAt, alertCount, note, updatedAt, updatedBy, deleted, dirty"

    @Test fun helperMigratesAndValidatesTheSchema() = runTest {
        val before = helper.createDatabase(1).let { c ->
            c.seedV1()
            val rows = c.rows("SELECT $v1Columns FROM dose ORDER BY id")
            c.close()
            rows
        }
        val c = helper.runMigrationsAndValidate(2, listOf(Migrations.V1_TO_V2))
        try {
            // Old columns are untouched, stamps and dirty flags included.
            assertEquals(before, c.rows("SELECT $v1Columns FROM dose ORDER BY id"))
            val snap = c.rows("SELECT id, amount, amountUnit FROM dose ORDER BY id").associate { it.values[0] to it.values.drop(1) }
            assertEquals(listOf("0.5", "tablet"), snap["m1@1"])
            assertEquals(listOf("0.5", "tablet"), snap["m1@2"])
            assertEquals(listOf("0.5", "tablet"), snap["m1@3"])
            assertEquals(listOf(null, null), snap["m1@4"], "planned rows get no snapshot")
            assertEquals(listOf("5.0", "mL"), snap["m2@prn-x"], "a deleted medication's logged doses keep its amount")
            assertEquals(listOf(null, null), snap["gone@1"], "no medication, nothing to copy")
        } finally {
            c.close()
        }
    }

    /** The real path on the phone: a v1 file built from 1.json's createSql, opened by the production builder. */
    @Test fun productionBuilderOpensAV1FileWithTheMigration() = runTest {
        val schema1 = Json.parseToJsonElement(
            File(schemaDir, "com.hazzatur.dosis.shared.db.AppDatabase/1.json").readText()
        ).jsonObject.getValue("database").jsonObject
        assertEquals(1, schema1.getValue("version").jsonPrimitive.int)
        BundledSQLiteDriver().open(dbFile.toString()).let { c ->
            schema1.getValue("entities").jsonArray.forEach { e ->
                val o = e.jsonObject
                val table = o.getValue("tableName").jsonPrimitive.content
                c.execSQL(o.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i ->
                    c.execSQL(i.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema1.getValue("setupQueries").jsonArray.forEach { c.execSQL(it.jsonPrimitive.content) }
            c.execSQL("PRAGMA user_version = 1")
            c.seedV1()
            c.close()
        }

        val db = Room.databaseBuilder<AppDatabase>(dbFile.toString())
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
        try {
            val all = db.doses().everything().associateBy { it.id }
            assertEquals(6, all.size)
            val taken = all.getValue("m1@1")
            assertEquals(
                DoseEntity("m1@1", "m1", 1000, DoseStatus.TAKEN, 1010, null, 2, "n", 5000, "phone", false, true, 0.5, "tablet"),
                taken,
            )
            assertEquals(DoseEntity("m1@2", "m1", 2000, DoseStatus.SKIPPED, 2010, null, 2, "n", 6000, "other", false, false, 0.5, "tablet"), all["m1@2"])
            assertEquals(4000L, all.getValue("m1@4").nextAlertAt, "reminder bookkeeping is kept")
            assertNull(all.getValue("m1@4").amount)
            assertEquals(5.0, all.getValue("m2@prn-x").amount)
            assertNull(all.getValue("gone@1").amount)
            // Medications are untouched; editing one afterwards doesn't change what was logged.
            val med = db.medications().byId("m1")!!
            assertEquals(100L, med.updatedAt)
            assertEquals(0.5, DoseLogic.amountOf(taken, med.copy(doseAmount = 2.0)))
            assertTrue(db.doses().dirty(10).map { it.id }.toSet() == setOf("m1@1", "m1@3", "m2@prn-x", "gone@1"))
        } finally {
            db.close()
        }
    }

    // ------------------------------------------------------------------ v0.6 (schema 2) -> v0.7 (schema 3)

    private val v2Tables = mapOf(
        "prescription" to "id, title, prescriber, issuedOn, diagnosis, notes, updatedAt, updatedBy, deleted, dirty",
        "medication" to "id, prescriptionId, name, strength, form, doseAmount, doseUnit, instructions, colorArgb, scheduleJson, stoppedAt, createdAt, updatedAt, updatedBy, deleted, dirty",
        "dose" to "id, medicationId, plannedAt, status, actualAt, nextAlertAt, alertCount, note, updatedAt, updatedBy, deleted, dirty, amount, amountUnit",
        "vital" to "id, takenAt, systolic, diastolic, pulse, temperatureC, temperatureEntered, temperatureUnit, spo2, weightKg, afterAntipyretic, note, updatedAt, updatedBy, deleted, dirty",
        "instruction" to "id, prescriptionId, kind, text, startDate, endDate, done, answer, updatedAt, updatedBy, deleted, dirty",
        "appointment" to "id, prescriptionId, title, date, time, location, notes, updatedAt, updatedBy, deleted, dirty",
    )

    /** Synthetic v2 rows in every table: clean, dirty, tombstoned, generated and a NULL-heavy row. */
    private fun SQLiteConnection.seedV2() {
        execSQL("INSERT INTO prescription VALUES ('rx1', 'Sample', 'Dr. Test', '2026-12-01', '', '', 500, 'phone', 0, 0), ('rx2', 'Old', '', NULL, '', '', 600, 'other', 1, 1)")
        execSQL(
            "INSERT INTO medication VALUES " +
                "('m1', 'rx1', 'Testamol', '75 mg', 'TABLET', 1.0, 'tablet', 'with food', NULL, '{}', NULL, 1, 100, 'phone', 0, 1), " +
                "('m2', NULL, 'Placebina', '', 'SYRUP', 5.0, 'mL', '', 4278190335, '{}', 7000, 2, 200, 'other', 1, 0)"
        )
        execSQL(
            "INSERT INTO dose VALUES " +
                "('m1@1', 'm1', 1000, 'TAKEN', 1010, NULL, 2, 'n', 5000, 'phone', 0, 1, 1.0, 'tablet'), " +
                "('m1@4', 'm1', 4000, 'PLANNED', NULL, 4000, 0, '', 0, '', 0, 0, NULL, NULL), " +
                "('m2@prn-x', 'm2', 1500, 'TAKEN', 1500, NULL, 0, '', 8000, 'other', 0, 0, 5.0, 'mL')"
        )
        execSQL("INSERT INTO vital VALUES ('v1', 900, 120, 80, 70, 37.5, 99.5, 'F', 98, 70.5, 1, 'x', 900, 'phone', 0, 1), ('v2', 901, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, 0, '', 901, 'other', 0, 0)")
        execSQL("INSERT INTO instruction VALUES ('i1', 'rx1', 'QUESTION', 'Ask about it?', NULL, NULL, 1, 'yes', 300, 'phone', 0, 0)")
        execSQL("INSERT INTO appointment VALUES ('a1', 'rx1', 'Follow-up', '2026-12-18', '09:30', 'Clinic', '', 400, 'other', 0, 1)")
    }

    private fun SQLiteConnection.v2Snapshot(): Map<String, List<Row>> =
        v2Tables.mapValues { (table, cols) -> rows("SELECT $cols FROM $table ORDER BY id") }

    private fun SQLiteConnection.userVersion(): Int = prepare("PRAGMA user_version").use { it.step(); it.getLong(0).toInt() }

    @Test fun v2ToV3KeepsEveryV2ColumnByteIdenticalAndAddsTheDefaultPerson() = runTest {
        val before = helper.createDatabase(2).let { c ->
            c.seedV2()
            val snap = c.v2Snapshot()
            c.close()
            snap
        }
        val c = helper.runMigrationsAndValidate(3, listOf(Migrations.V2_TO_V3))
        try {
            assertEquals(3, c.userVersion())
            assertEquals(before, c.v2Snapshot(), "v2 columns (stamps, dirty flags, reminder bookkeeping) are untouched")
            for (table in listOf("prescription", "medication", "vital", "instruction", "appointment")) {
                val persons = c.rows("SELECT DISTINCT personId, personAt, personBy FROM $table")
                assertEquals(listOf(Row(listOf("person-default", "0", ""))), persons, table)
            }
            assertEquals(listOf(Row(listOf(""))), c.rows("SELECT DISTINCT groupName FROM medication"))
            assertEquals(
                listOf(Row(listOf("person-default", "", "", null, "0", "0", "0", "", "0", "0"))),
                c.rows("SELECT id, name, label, colorArgb, sortOrder, createdAt, updatedAt, updatedBy, deleted, dirty FROM person"),
            )
        } finally {
            c.close()
        }
    }

    @Test fun v1ToV2ToV3InOneGo() = runTest {
        helper.createDatabase(1).let { c -> c.seedV1(); c.close() }
        val c = helper.runMigrationsAndValidate(3, AppDatabase.MIGRATIONS.toList())
        try {
            assertEquals(3, c.userVersion())
            val snap = c.rows("SELECT id, amount, amountUnit FROM dose ORDER BY id").associate { it.values[0] to it.values.drop(1) }
            assertEquals(listOf("0.5", "tablet"), snap["m1@1"])
            assertEquals(listOf(Row(listOf("person-default"))), c.rows("SELECT DISTINCT personId FROM medication"))
            assertEquals(listOf(Row(listOf("1"))), c.rows("SELECT count(*) FROM person"))
        } finally {
            c.close()
        }
    }

    @Test fun migrationsChainWithoutGapsUpToTheCurrentVersion() {
        val migrations = AppDatabase.MIGRATIONS.sortedBy { it.startVersion }
        assertEquals(1, migrations.first().startVersion)
        migrations.zipWithNext().forEach { (a, b) -> assertEquals(a.endVersion, b.startVersion, "gap after ${a.endVersion}") }
        migrations.forEach { assertEquals(it.startVersion + 1, it.endVersion) }
        val current = Json.parseToJsonElement(
            File(schemaDir, "com.hazzatur.dosis.shared.db.AppDatabase/3.json").readText()
        ).jsonObject.getValue("database").jsonObject.getValue("version").jsonPrimitive.int
        assertEquals(current, migrations.last().endVersion)
        assertEquals(3, current)
    }

    /** The ADD COLUMN defaults must be the generated schema's literals (a mismatch makes Room throw on every open). */
    @Test fun alterDefaultsAreCopiedFromTheGeneratedSchema() {
        val schema3 = Json.parseToJsonElement(
            File(schemaDir, "com.hazzatur.dosis.shared.db.AppDatabase/3.json").readText()
        ).jsonObject.getValue("database").jsonObject
        val entities = schema3.getValue("entities").jsonArray.map { it.jsonObject }
        val defaults = entities.flatMap { e ->
            e.getValue("fields").jsonArray.map { it.jsonObject }
                .filter { it.getValue("columnName").jsonPrimitive.content in setOf("personId", "personAt", "personBy", "groupName") }
                .map { Triple(e.getValue("tableName").jsonPrimitive.content, it.getValue("columnName").jsonPrimitive.content, it.getValue("defaultValue").jsonPrimitive.content) }
        }
        assertEquals(16, defaults.size)
        val expected = mapOf("personId" to "'person-default'", "personAt" to "0", "personBy" to "''", "groupName" to "''")
        defaults.forEach { (t, col, def) -> assertEquals(expected[col], def, "$t.$col") }
        val personSql = entities.first { it.getValue("tableName").jsonPrimitive.content == "person" }
            .getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", "person")
        assertEquals(personSql, Migrations.PERSON_CREATE_SQL)
    }

    /** The real path on the phone: a v2 file opened by the production builder migrates and reads back. */
    @Test fun productionBuilderOpensAV2FileWithTheMigration() = runTest {
        helper.createDatabase(2).let { c -> c.seedV2(); c.close() }
        val file = tmp.resolve("helper.db").toString()
        val db = Room.databaseBuilder<AppDatabase>(file)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
        try {
            val med = db.medications().byId("m1")!!
            assertEquals("person-default", med.personId)
            assertEquals(0L, med.personAt)
            assertEquals(100L, med.updatedAt)
            assertTrue(med.dirty)
            assertEquals(listOf("m1@1"), db.doses().dirty(10).map { it.id }, "nothing new is queued for push")
            assertEquals(com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT, db.people().byId("person-default"))
            assertEquals(0, db.people().anySynced("phone"))
        } finally {
            db.close()
        }
    }
}

package com.hazzatur.dosis.desktop

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.hazzatur.dosis.desktop.notify.NotifierCaps
import com.hazzatur.dosis.shared.db.PersonEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A v0.6 computer's database (Room v2, built from v0.6's exported schema `shared/schemas/…/2.json`, exactly what
 * v0.6 created) opened by the v0.7 desktop services: migrated to v3 in place, nothing lost, everything on the default
 * person, the next reminder still armed, and it rings with the numbered label. Synthetic data only.
 */
class DesktopUpgradeTest {
    private val root: Path = Files.createTempDirectory(Files.createDirectories(Paths.get("build/tmp")), "upgrade")

    @After fun clean() { root.toFile().deleteRecursively() }

    private val schemaV2: Path = Paths.get(System.getProperty("dosis.repoRoot") ?: "..")
        .resolve("shared/schemas/com.hazzatur.dosis.shared.db.AppDatabase/2.json")

    /** Creates a v2 database at [file] the way Room 2 did (tables, indices, identity), with one medicine and its doses. */
    private fun createV06Database(file: Path, scheduleJson: String) {
        val db = Json.parseToJsonElement(Files.readString(schemaV2)).jsonObject["database"]!!.jsonObject
        Files.createDirectories(file.parent)
        val c = BundledSQLiteDriver().open(file.toString())
        try {
            for (e in db["entities"]!!.jsonArray) {
                val o = e.jsonObject
                val table = o["tableName"]!!.jsonPrimitive.content
                c.execSQL(o["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                o["indices"]?.jsonArray?.forEach { i ->
                    c.execSQL(i.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            db["setupQueries"]!!.jsonArray.forEach { c.execSQL(it.jsonPrimitive.content) }
            c.execSQL("PRAGMA user_version = 2")
            c.prepare(
                "INSERT INTO medication (id, prescriptionId, name, strength, form, doseAmount, doseUnit, instructions, colorArgb, " +
                    "scheduleJson, stoppedAt, createdAt, updatedAt, updatedBy, deleted, dirty) VALUES " +
                    "('med-1', NULL, 'Testamol', '500 mg', 'TABLET', 1.0, 'tablet', '', NULL, ?, NULL, 1, 1, 'v06', 0, 0)",
            ).use { st -> st.bindText(1, scheduleJson); st.step() }
            for (h in listOf(8, 20)) {
                val at = mx(h, 0)
                c.execSQL(
                    "INSERT INTO dose (id, medicationId, plannedAt, status, actualAt, nextAlertAt, alertCount, note, updatedAt, " +
                        "updatedBy, deleted, dirty, amount, amountUnit) VALUES ('med-1@${at / 1000}', 'med-1', $at, 'PLANNED', NULL, $at, 0, '', 1, 'v06', 0, 0, NULL, NULL)",
                )
            }
        } finally {
            c.close()
        }
    }

    private fun userVersion(file: Path): Long {
        val c = BundledSQLiteDriver().open(file.toString())
        try {
            return c.prepare("PRAGMA user_version").use { it.step(); it.getLong(0) }
        } finally {
            c.close()
        }
    }

    @Test fun v06DatabaseUpgradesInPlaceAndStillRings() = runBlocking<Unit> {
        // A real ScheduleSpec JSON, written by the current code for the same synthetic schedule.
        val schedule = Harness(mx(7, 0)).let { h ->
            try {
                h.import(TWICE_DAILY)
                h.db.medications().all().single().scheduleJson
            } finally {
                h.close()
            }
        }
        val paths = DesktopPaths(root.resolve("data/dosis"), root.resolve("config"), root.resolve("state/dosis"), root.resolve("run/dosis"))
        createV06Database(paths.database, schedule)
        assertEquals(2L, userVersion(paths.database))

        val clock = FakeClock(mx(7, 0))
        val notifier = FakeNotifier()
        val s = DesktopServices(
            paths, notifier, FakeSound(), clock = clock, texts = FakeTexts(),
            autostart = Autostart(paths.autostartFile, null), zones = null,
        )
        try {
            val meds = s.db.medications().all()
            assertEquals(listOf("med-1"), meds.map { it.id })
            assertEquals(PersonEntity.DEFAULT_ID, meds.single().personId)
            assertEquals(0L, meds.single().personAt, "migrated rows keep stamp 0 (never pushed as a guess)")
            assertFalse(meds.single().dirty, "the upgrade re-dirties nothing")
            assertEquals(listOf(PersonEntity.DEFAULT_ID), s.repo.people().map { it.id })
            assertEquals(mx(8, 0), s.repo.nextAlertAt(), "the next reminder is still armed")
            assertFalse(s.settings.current().personPromptDone, "an upgraded computer may still get the naming prompt")
            clock.set(8, 0)
            s.engine.tick()
            assertEquals("Person 1 · 08:00 · 1 due", notifier.shown.single().notice.summary)
        } finally {
            s.close()
        }
        assertEquals(3L, userVersion(paths.database))
        val c = BundledSQLiteDriver().open(paths.database.toString())
        try {
            val n = c.prepare("SELECT COUNT(*) FROM person WHERE id = 'person-default'").use { it.step(); it.getLong(0) }
            assertEquals(1L, n)
            val doses = c.prepare("SELECT COUNT(*) FROM dose").use { it.step(); it.getLong(0) }
            assertTrue(doses >= 2, "doses kept")
        } finally {
            c.close()
        }
    }
}

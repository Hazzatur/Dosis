package com.hazzatur.dosis.shared

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

val MX: TimeZone = TimeZone.of("America/Mexico_City")

/** Local time in Mexico City, December 2026. */
fun at(d: Int, h: Int, m: Int = 0): Instant = LocalDateTime(2026, 12, d, h, m).toInstant(MX)
fun ms(d: Int, h: Int, m: Int = 0): Long = at(d, h, m).toEpochMilliseconds()

fun memoryDb(): AppDatabase = Room.inMemoryDatabaseBuilder<AppDatabase>().setDriver(BundledSQLiteDriver()).build()

/** Synthetic prescription (no personal data): two interval courses, first dose of each already taken. */
val SAMPLE_RX = """
{
  "prescription": { "title": "Sample" },
  "medications": [
    { "name": "Med A", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 10 }, "zoneId": "America/Mexico_City" },
      "alreadyTaken": ["2026-12-12T04:00:00Z"] },
    { "name": "Med B", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 480 }, "end": { "type": "days", "days": 5 }, "zoneId": "America/Mexico_City" },
      "alreadyTaken": ["2026-12-12T04:00:00Z"] }
  ],
  "instructions": [ { "kind": "ISOLATION", "text": "Stay home", "startDate": "2026-12-11", "endDate": "2026-12-18" } ],
  "appointments": [ { "title": "Follow-up", "date": "2026-12-18" } ]
}
""".trimIndent()

/** Same shape, plus a times-of-day course, an open-ended daily course and an as-needed medicine. */
val WIDE_RX = """
{
  "prescription": { "title": "Wide sample" },
  "medications": [
    { "name": "Med A", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 720 }, "end": { "type": "days", "days": 10 }, "zoneId": "America/Mexico_City" },
      "alreadyTaken": ["2026-12-12T04:00:00Z"] },
    { "name": "Med B", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-12T04:00:00Z", "everyMinutes": 480 }, "end": { "type": "days", "days": 5 }, "zoneId": "America/Mexico_City" } },
    { "name": "Med C", "schedule": { "rule": { "type": "times", "startDate": "2026-12-11", "times": ["08:00", "20:00"] }, "end": { "type": "count", "count": 14 }, "zoneId": "America/Mexico_City" } },
    { "name": "Med D", "schedule": { "rule": { "type": "interval", "anchor": "2026-12-10T15:00:00Z", "everyMinutes": 1440 }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } },
    { "name": "Med E", "schedule": { "rule": { "type": "prn", "minIntervalMinutes": 360, "maxPerDay": 3 }, "end": { "type": "never" }, "zoneId": "America/Mexico_City" } }
  ]
}
""".trimIndent()

suspend fun DosisRepository.med(name: String): MedicationEntity = db.medications().everything().first { it.name == name }
fun DosisRepository.spec(m: MedicationEntity): ScheduleSpec = specOf(m)
suspend fun DosisRepository.liveDoses(name: String): List<DoseEntity> = db.doses().forMedication(med(name).id)

/** In-memory cursor/epoch store. */
class MemoryStateStore : com.hazzatur.dosis.shared.sync.SyncStateStore {
    val cursors = HashMap<String, String?>()
    val epochs = HashMap<String, String?>()
    override suspend fun cursor(backendKey: String) = cursors[backendKey]
    override suspend fun setCursor(backendKey: String, cursor: String?) { cursors[backendKey] = cursor }
    override suspend fun epoch(backendKey: String) = epochs[backendKey]
    override suspend fun setEpoch(backendKey: String, epoch: String?) { epochs[backendKey] = epoch }
    /** v0.7 flag; true by default (a store that never ran v0.6), set false to model a phone that just upgraded. */
    var fullPullDone = true
    override suspend fun fullPullV7Done() = fullPullDone
    override suspend fun setFullPullV7Done(done: Boolean) { fullPullDone = done }
}

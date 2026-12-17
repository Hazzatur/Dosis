package com.hazzatur.dosis.shared

import androidx.room3.withWriteTransaction
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.DoseExpander
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * A faithful copy of the v0.1 repository's write paths (the version installed on the user's phone),
 * used to build a database exactly the way v0.1 does: every generated row carries a real stamp and
 * dirty = true. Only for the upgrade test.
 */
class LegacyV01(private val db: AppDatabase, private val deviceId: String, private val clock: Clock) {
    private fun now() = clock.now().toEpochMilliseconds()
    private val json = DosisRepository.scheduleJson

    suspend fun importPrescription(file: PrescriptionFile) {
        val t = now()
        val h = file.prescription
        val prescriptionId = DosisRepository.stableId("rx", h.title, h.issuedOn ?: "", h.prescriber)
        db.withWriteTransaction {
            if (db.prescriptions().byId(prescriptionId) == null) {
                db.prescriptions().upsert(PrescriptionEntity(id = prescriptionId, title = h.title, updatedAt = t, updatedBy = deviceId))
            }
            for (m in file.medications) {
                val medId = DosisRepository.stableId("med", prescriptionId, m.name, m.strength)
                if (db.medications().byId(medId) != null) continue
                val med = MedicationEntity(
                    id = medId, prescriptionId = prescriptionId, name = m.name, strength = m.strength, form = m.form,
                    doseAmount = m.doseAmount, doseUnit = m.doseUnit, instructions = m.instructions, colorArgb = m.colorArgb,
                    scheduleJson = json.encodeToString(ScheduleSpec.serializer(), m.schedule),
                    createdAt = t, updatedAt = t, updatedBy = deviceId,
                )
                db.medications().upsert(med)
                val taken = m.alreadyTaken.map { it.toEpochMilliseconds() }.toSet()
                materialize(med, t) { planned -> { d -> if (planned in taken) d.copy(status = DoseStatus.TAKEN, actualAt = planned, nextAlertAt = null) else d } }
            }
        }
    }

    private suspend fun materialize(med: MedicationEntity, t: Long, transform: (Long) -> (DoseEntity) -> DoseEntity = { { d -> d } }) {
        val spec = json.decodeFromString(ScheduleSpec.serializer(), med.scheduleJson)
        val horizon = Instant.fromEpochMilliseconds(t) + DoseExpander.OPEN_ENDED_HORIZON
        val stop = med.stoppedAt ?: Long.MAX_VALUE
        val rows = DoseExpander.expand(spec, horizon).map { it.toEpochMilliseconds() }.filter { it <= stop }.map { planned ->
            transform(planned)(DoseEntity(
                id = DoseEntity.idFor(med.id, planned), medicationId = med.id, plannedAt = planned,
                nextAlertAt = if (planned > t) planned else null, updatedAt = t, updatedBy = deviceId,
            ))
        }
        val existing = db.doses().byIds(rows.map { it.id }).associateBy { it.id }
        val revive = rows.filter { existing[it.id]?.deleted == true }
        if (revive.isNotEmpty()) db.doses().upsertAll(revive)
        db.doses().insertIgnore(rows.filter { it.id !in existing })
    }

    suspend fun extendHorizons() {
        val t = now()
        db.medications().all().filter { it.stoppedAt == null }.forEach { materialize(it, t) }
    }

    suspend fun take(doseId: String, atMs: Long = now()) = setStatus(doseId, DoseStatus.TAKEN, atMs)
    suspend fun skip(doseId: String) = setStatus(doseId, DoseStatus.SKIPPED, now())

    private suspend fun setStatus(doseId: String, status: DoseStatus, actualAt: Long?): DoseEntity? {
        val d = db.doses().byId(doseId) ?: return null
        val t = now()
        db.doses().upsert(d.copy(status = status, actualAt = actualAt, nextAlertAt = null, updatedAt = t, updatedBy = deviceId, dirty = true))
        return d
    }

    suspend fun restore(previous: List<DoseEntity>) {
        val t = now()
        db.doses().upsertAll(previous.map {
            val rearm = if (it.status == DoseStatus.PLANNED && it.nextAlertAt == null && it.plannedAt > t) it.plannedAt else it.nextAlertAt
            it.copy(nextAlertAt = rearm, updatedAt = t, updatedBy = deviceId, dirty = true)
        })
    }

    suspend fun snoozeSlot(plannedAt: Long, minutes: Int) {
        val until = now() + minutes * 60_000L
        db.doses().upsertAll(db.doses().pendingInSlot(plannedAt).map { it.copy(nextAlertAt = until) })
    }

    suspend fun stopMedication(medId: String) {
        val t = now()
        val med = db.medications().byId(medId) ?: return
        db.withWriteTransaction {
            db.medications().upsert(med.copy(stoppedAt = t, updatedAt = t, updatedBy = deviceId, dirty = true))
            db.doses().forMedication(medId).filter { it.status == DoseStatus.PLANNED && it.plannedAt > t }
                .forEach { db.doses().upsert(it.copy(deleted = true, nextAlertAt = null, updatedAt = t, updatedBy = deviceId, dirty = true)) }
        }
    }

    suspend fun collectDueAlerts(graceMs: Long = 30_000) {
        val t = now()
        val due = db.doses().dueAlerts(t + graceMs)
        db.withWriteTransaction {
            for ((medId, list) in due.groupBy { it.medicationId }) {
                val states = DoseLogic.classify(db.doses().forMedication(medId), t + graceMs)
                for (d in list) {
                    if (states[d.id] == DoseState.NOT_LOGGED) { db.doses().upsert(d.copy(nextAlertAt = null)); continue }
                    val count = d.alertCount + 1
                    db.doses().upsert(d.copy(alertCount = count, nextAlertAt = if (count < 4) t + 600_000L else null))
                }
            }
        }
    }
}

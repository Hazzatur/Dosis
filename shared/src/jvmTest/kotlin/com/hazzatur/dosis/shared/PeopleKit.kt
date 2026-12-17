package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.ImportResult

/** Synthetic people (plan v0.7: "Persona Uno", "Persona Dos", "Niño Prueba"). */
object People {
    const val UNO = "person-uno"
    const val DOS = "person-dos"
    const val NINO = "person-nino"
}

/** A one-medicine prescription taken daily at [times] from 2026-12-14 (Mexico City), [count] doses. */
fun dailyRx(title: String, med: String, vararg times: String, count: Int = 20, strength: String = "75 mg"): PrescriptionFile =
    PrescriptionFile.parse(
        """
        { "prescription": { "title": "$title" },
          "medications": [ { "name": "$med", "strength": "$strength", "schedule": { "rule": { "type": "times", "startDate": "2026-12-14",
            "times": [${times.joinToString { "\"$it\"" }}] }, "end": { "type": "count", "count": $count }, "zoneId": "America/Mexico_City" } } ],
          "instructions": [ { "kind": "QUESTION", "text": "Question about $med?" } ],
          "appointments": [ { "title": "Visit $title", "date": "2026-12-20" } ] }
        """.trimIndent()
    )

/** Insert the synthetic people with fixed ids (as if added on some device). */
suspend fun DosisRepository.seedPeople(vararg ids: String = arrayOf(People.UNO, People.DOS)) {
    ids.forEachIndexed { i, id ->
        val name = when (id) { People.UNO -> "Persona Uno"; People.DOS -> "Persona Dos"; People.NINO -> "Niño Prueba"; else -> id }
        db.people().upsert(PersonEntity(id = id, name = name, label = name.substringAfter(' '), sortOrder = i + 1, createdAt = 1, updatedAt = 1000L + i, updatedBy = "seed", dirty = false))
    }
}

/** Import [file] for [personId] and return its medication. */
suspend fun DosisRepository.importFor(personId: String, file: PrescriptionFile): Pair<ImportResult, MedicationEntity> {
    val r = importPrescriptionInto(file, personId)
    val med = db.medications().everything().first { it.prescriptionId == r.prescriptionId }
    return r to med
}

suspend fun DosisRepository.doseAt(med: MedicationEntity, plannedAtMs: Long): DoseEntity =
    requireNotNull(db.doses().byId(DoseEntity.idFor(med.id, plannedAtMs))) { "no dose at $plannedAtMs" }

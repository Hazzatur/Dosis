package com.hazzatur.dosis.shared.sync

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.db.VitalEntity

/**
 * The person fields of one row (merge rule 6, plan v0.7 §0.3/§4.2): whose row it is, its group (medications only;
 * "" elsewhere) and the stamp of that assignment. They merge independently of the row's last-write-wins: the side
 * with the newer (personAt, personBy) wins, ties keep local.
 */
data class PersonFields(val personId: String, val groupName: String, val personAt: Long, val personBy: String) {
    /** Strictly newer assignment than [other]. */
    fun newerThan(other: PersonFields): Boolean = MergeRules.newer(personAt, personBy, other.personAt, other.personBy)

    companion object {
        /** What a record WITHOUT the person keys (written by v0.6) stands for: the default person, never assigned. */
        val ABSENT = PersonFields(PersonEntity.DEFAULT_ID, "", 0L, "")
    }
}

fun PrescriptionEntity.personFields() = PersonFields(personId, "", personAt, personBy)
fun MedicationEntity.personFields() = PersonFields(personId, groupName, personAt, personBy)
fun VitalEntity.personFields() = PersonFields(personId, "", personAt, personBy)
fun InstructionEntity.personFields() = PersonFields(personId, "", personAt, personBy)
fun AppointmentEntity.personFields() = PersonFields(personId, "", personAt, personBy)

fun PrescriptionEntity.withPerson(p: PersonFields) = copy(personId = p.personId, personAt = p.personAt, personBy = p.personBy)
fun MedicationEntity.withPerson(p: PersonFields) = copy(personId = p.personId, groupName = p.groupName, personAt = p.personAt, personBy = p.personBy)
fun VitalEntity.withPerson(p: PersonFields) = copy(personId = p.personId, personAt = p.personAt, personBy = p.personBy)
fun InstructionEntity.withPerson(p: PersonFields) = copy(personId = p.personId, personAt = p.personAt, personBy = p.personBy)
fun AppointmentEntity.withPerson(p: PersonFields) = copy(personId = p.personId, personAt = p.personAt, personBy = p.personBy)

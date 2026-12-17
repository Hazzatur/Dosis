package com.hazzatur.dosis.shared.sync

import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Entity <-> [SyncRecord] (merge rule 5).
 *
 * `data` is the entity JSON WITHOUT the device-local fields (`dirty` everywhere, plus `nextAlertAt` and
 * `alertCount` on doses). On decode the envelope (`updatedAt`, `updatedBy`, `deleted`) is authoritative,
 * device-local fields get their defaults (the merger then derives them), and unknown keys are ignored
 * so newer clients can add fields.
 */
object SyncCodec {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

    private val COMMON_LOCAL = setOf("dirty")
    private val DOSE_LOCAL = setOf("dirty", "nextAlertAt", "alertCount")

    fun encode(p: PrescriptionEntity) = record(SyncTables.PRESCRIPTION, p.id, p.updatedAt, p.updatedBy, p.deleted, PrescriptionEntity.serializer(), p, COMMON_LOCAL)
    fun encode(m: MedicationEntity) = record(SyncTables.MEDICATION, m.id, m.updatedAt, m.updatedBy, m.deleted, MedicationEntity.serializer(), m, COMMON_LOCAL)
    fun encode(d: DoseEntity) = record(SyncTables.DOSE, d.id, d.updatedAt, d.updatedBy, d.deleted, DoseEntity.serializer(), d, DOSE_LOCAL)
    fun encode(v: VitalEntity) = record(SyncTables.VITAL, v.id, v.updatedAt, v.updatedBy, v.deleted, VitalEntity.serializer(), v, COMMON_LOCAL)
    fun encode(i: InstructionEntity) = record(SyncTables.INSTRUCTION, i.id, i.updatedAt, i.updatedBy, i.deleted, InstructionEntity.serializer(), i, COMMON_LOCAL)
    fun encode(a: AppointmentEntity) = record(SyncTables.APPOINTMENT, a.id, a.updatedAt, a.updatedBy, a.deleted, AppointmentEntity.serializer(), a, COMMON_LOCAL)
    fun encode(p: PersonEntity) = record(SyncTables.PERSON, p.id, p.updatedAt, p.updatedBy, p.deleted, PersonEntity.serializer(), p, COMMON_LOCAL)

    fun decodePrescription(r: SyncRecord) = decode(r, SyncTables.PRESCRIPTION, PrescriptionEntity.serializer(), COMMON_LOCAL)
    fun decodeMedication(r: SyncRecord) = decode(r, SyncTables.MEDICATION, MedicationEntity.serializer(), COMMON_LOCAL)
    fun decodeDose(r: SyncRecord) = decode(r, SyncTables.DOSE, DoseEntity.serializer(), DOSE_LOCAL)
    fun decodeVital(r: SyncRecord) = decode(r, SyncTables.VITAL, VitalEntity.serializer(), COMMON_LOCAL)
    fun decodeInstruction(r: SyncRecord) = decode(r, SyncTables.INSTRUCTION, InstructionEntity.serializer(), COMMON_LOCAL)
    fun decodeAppointment(r: SyncRecord) = decode(r, SyncTables.APPOINTMENT, AppointmentEntity.serializer(), COMMON_LOCAL)
    fun decodePerson(r: SyncRecord) = decode(r, SyncTables.PERSON, PersonEntity.serializer(), COMMON_LOCAL)

    /** v0.7 person fields inside `data` (rule 6). v0.6 writers never send them (and drop them when they re-encode). */
    val PERSON_KEYS: Set<String> = setOf("personId", "personAt", "personBy", "groupName")

    /**
     * Which of [PERSON_KEYS] are absent from [r]'s data (decoding can't tell an absent key from its default).
     * Empty for tables without person fields and for unreadable data.
     */
    fun missingKeys(r: SyncRecord): Set<String> {
        if (r.table !in SyncTables.PERSON_OWNED || r.enc != 0) return emptySet()
        val obj = try { json.parseToJsonElement(r.data).jsonObject } catch (e: Exception) { return emptySet() }
        val expected = if (r.table == SyncTables.MEDICATION) PERSON_KEYS else PERSON_KEYS - "groupName"
        return expected.filterTo(LinkedHashSet()) { it !in obj }
    }

    /** True when [r] carries a person assignment (its `personId` key). Records without it mean [PersonFields.ABSENT]. */
    fun hasPerson(r: SyncRecord): Boolean = r.table in SyncTables.PERSON_OWNED && "personId" !in missingKeys(r) && readable(r)

    private fun readable(r: SyncRecord): Boolean =
        r.enc == 0 && try { json.parseToJsonElement(r.data).jsonObject; true } catch (e: Exception) { false }

    /**
     * [r] without [PERSON_KEYS], as a v0.6 writer would send it. A v1 backup is restored through this (plan §3, RT H2):
     * decoding it filled in the default person, which must not count as an assignment.
     */
    fun stripPersonKeys(r: SyncRecord): SyncRecord {
        if (r.table !in SyncTables.PERSON_OWNED || r.enc != 0) return r
        val obj = try { json.parseToJsonElement(r.data).jsonObject } catch (e: Exception) { return r }
        if (PERSON_KEYS.none { it in obj }) return r
        return r.copy(data = json.encodeToString(JsonObject.serializer(), JsonObject(obj.filterKeys { it !in PERSON_KEYS })))
    }

    private fun <T> record(
        table: String, id: String, updatedAt: Long, updatedBy: String, deleted: Boolean,
        serializer: KSerializer<T>, value: T, strip: Set<String>,
    ): SyncRecord {
        val obj = json.encodeToJsonElement(serializer, value).jsonObject
        val data = JsonObject(obj.filterKeys { it !in strip })
        return SyncRecord(table, id, updatedAt, updatedBy, deleted, 0, json.encodeToString(JsonObject.serializer(), data))
    }

    /** Null when the record can't be read (wrong table, encrypted, malformed, id mismatch). */
    private fun <T> decode(r: SyncRecord, table: String, serializer: KSerializer<T>, strip: Set<String>): T? {
        if (r.table != table || r.enc != 0) return null
        return try {
            val obj = json.parseToJsonElement(r.data).jsonObject
            val idInData = (obj["id"] as? JsonPrimitive)?.content
            if (idInData != null && idInData != r.id) return null
            val fixed = JsonObject(
                obj.filterKeys { it !in strip } + mapOf(
                    "id" to JsonPrimitive(r.id),
                    "updatedAt" to JsonPrimitive(r.updatedAt),
                    "updatedBy" to JsonPrimitive(r.updatedBy),
                    "deleted" to JsonPrimitive(r.deleted),
                    "dirty" to JsonPrimitive(false),
                )
            )
            json.decodeFromJsonElement(serializer, fixed)
        } catch (e: Exception) {
            null
        }
    }
}

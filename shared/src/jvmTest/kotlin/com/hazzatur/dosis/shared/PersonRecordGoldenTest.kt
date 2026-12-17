package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.PersonFields
import com.hazzatur.dosis.shared.sync.SyncCodec
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncTables
import com.hazzatur.dosis.shared.sync.personFields
import com.hazzatur.dosis.shared.sync.withPerson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * protocol/person-record-golden.json (v0.7, additive): the client encodes people and person fields exactly as the file
 * says, and reads them back. The server's suite parses the same file (table-agnostic storage).
 */
class PersonRecordGoldenTest {
    private val golden: JsonObject = Json.parseToJsonElement(
        (File("../protocol/person-record-golden.json").takeIf { it.exists() } ?: File("protocol/person-record-golden.json")).readText()
    ).jsonObject
    private val json = HttpSyncBackend.json

    private val request = json.decodeFromJsonElement(SyncRequest.serializer(), golden.getValue("request"))
    private val response = json.decodeFromJsonElement(SyncResponse.serializer(), golden.getValue("response"))

    private val uno = PersonEntity(
        id = "person-0b6c3c1e-uno", name = "Persona Uno", label = "Uno", colorArgb = 4282339765, sortOrder = 1,
        createdAt = 1797134400000, updatedAt = 1797134460000, updatedBy = "device-a", dirty = true,
    )
    private val med = MedicationEntity(
        id = "med-1", name = "Testamol", strength = "75 mg", scheduleJson = "{}", createdAt = 1797134400000,
        updatedAt = 1797134470000, updatedBy = "device-a",
    ).withPerson(PersonFields(uno.id, "Vitaminas", 1797134470000, "device-a"))
    private val vital = VitalEntity(id = "v-1", takenAt = 1797134480000, pulse = 72, updatedAt = 1797134480000, updatedBy = "device-a")
        .withPerson(PersonFields(uno.id, "", 1797134480000, "device-a"))

    @Test fun theClientEncodesExactlyTheGoldenRecords() {
        assertEquals(listOf(SyncCodec.encode(uno), SyncCodec.encode(med), SyncCodec.encode(vital)), request.changes)
        // The request as a whole is plain protocol v1.
        assertEquals(golden.getValue("request"), json.encodeToJsonElement(SyncRequest.serializer(), request))
    }

    @Test fun theClientReadsThemBack() {
        assertEquals(uno.copy(dirty = false), SyncCodec.decodePerson(request.changes[0]))
        val m = SyncCodec.decodeMedication(request.changes[1])!!
        assertEquals(PersonFields(uno.id, "Vitaminas", 1797134470000, "device-a"), m.personFields())
        assertTrue(SyncCodec.missingKeys(request.changes[1]).isEmpty())
        assertEquals(uno.id, SyncCodec.decodeVital(request.changes[2])!!.personId)
        val tomb = SyncCodec.decodePerson(response.changes.single())!!
        assertTrue(tomb.deleted)
        assertEquals("Dos", tomb.label, "a deleted person keeps its label")
        assertEquals(SyncTables.PERSON, response.rejected.single().table)
        assertEquals("unknown_table", response.rejected.single().reason)
    }

    @Test fun aV06ReaderIgnoresThePersonKeys() {
        // What v0.6 does: ignoreUnknownKeys, so the medication still decodes (its person is simply not stored).
        val legacy = SyncCodec.stripPersonKeys(request.changes[1])
        assertEquals(m(legacy), med.withPerson(PersonFields.ABSENT).copy(dirty = false))
    }

    private fun m(r: com.hazzatur.dosis.shared.sync.SyncRecord) = SyncCodec.decodeMedication(r)
}

package com.hazzatur.dosis.server

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Keeps Protocol.kt in step with the frozen client contract (protocol/sync-v1-golden.json). */
class ProtocolGoldenTest {
    private val golden: JsonElement by lazy {
        val path = System.getProperty("dosis.golden") ?: "../protocol/sync-v1-golden.json"
        Json.parseToJsonElement(File(path).readText())
    }

    /** Strict decoding: an unknown key in the fixture means the copy has drifted. */
    private val strict = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    @Test
    fun requestParsesAndRoundTrips() {
        val json = golden.jsonObject.getValue("request")
        val req = strict.decodeFromJsonElement(SyncRequest.serializer(), json)
        assertEquals(1, req.protocol)
        assertEquals("device-a", req.deviceId)
        assertEquals("42", req.since)
        assertEquals(2, req.changes.size)
        val dose = req.changes[0]
        assertEquals(SyncTables.DOSE, dose.table)
        assertEquals("med-1@1797134400", dose.id)
        assertEquals(1797134460000, dose.updatedAt)
        assertEquals("device-a", dose.updatedBy)
        assertEquals(0, dose.enc)
        assertTrue(dose.data.contains("\"status\":\"TAKEN\""))
        assertTrue(req.changes[1].deleted)
        assertTrue(req.changes.all { it.table in SyncTables.ALL })
        assertEquals(json, strict.encodeToJsonElement(SyncRequest.serializer(), req))
    }

    @Test
    fun responseParsesAndRoundTrips() {
        val json = golden.jsonObject.getValue("response")
        val resp = strict.decodeFromJsonElement(SyncResponse.serializer(), json)
        assertEquals("57", resp.cursor)
        assertEquals("v-1", resp.changes.single().id)
        assertEquals(false, resp.hasMore)
        assertEquals(RejectedRecord("dose", "x", RejectReason.FUTURE_TIMESTAMP), resp.rejected.single())
        assertEquals(1797134600000, resp.serverTime)
        assertEquals("e1", resp.epoch)
        assertEquals(json, strict.encodeToJsonElement(SyncResponse.serializer(), resp))
    }

    @Test
    fun infoParsesAndRoundTrips() {
        val json = golden.jsonObject.getValue("info")
        val info = strict.decodeFromJsonElement(ServerInfo.serializer(), json)
        // The fixture's "version" is sample data (the release that froze it), not part of the wire
        // contract, so it is not tied to SERVER_VERSION; only the shape and the protocol number are.
        assertEquals(ServerInfo(1797134600000, "0.2.0", PROTOCOL_VERSION), info)
        assertEquals(json, strict.encodeToJsonElement(ServerInfo.serializer(), info))
    }

    @Test
    fun defaultsMatchTheClient() {
        val req = DosisJson.decodeFromString(SyncRequest.serializer(), """{"deviceId":"d"}""")
        assertEquals(SyncRequest(protocol = 1, deviceId = "d", since = null, changes = emptyList()), req)
        assertNull(req.since)
        val rec = DosisJson.decodeFromString(
            SyncRecord.serializer(),
            """{"table":"dose","id":"i","updatedAt":1,"updatedBy":"b","data":"{}"}""",
        )
        assertEquals(false, rec.deleted)
        assertEquals(0, rec.enc)
        val resp = DosisJson.decodeFromString(SyncResponse.serializer(), """{"serverTime":5}""")
        assertEquals(SyncResponse(cursor = null, changes = emptyList(), hasMore = false, rejected = emptyList(), serverTime = 5, epoch = ""), resp)
        // v0.7 adds "person" (additive; protocol stays 1). Must equal the client's SyncTables.ALL.
        assertEquals(setOf("prescription", "medication", "dose", "vital", "instruction", "appointment", "person"), SyncTables.ALL)
    }
}

package com.hazzatur.dosis.server

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * protocol/person-record-golden.json (v0.7, additive; the client's PersonRecordGoldenTest reads the same file).
 * The server is table-agnostic: it must accept the `person` table, store every record's `data` byte for byte
 * (person keys included) and serve it back unchanged. Synthetic data only.
 */
class PersonRecordGoldenTest {
    private val golden: JsonObject by lazy {
        val path = System.getProperty("dosis.personGolden") ?: "../protocol/person-record-golden.json"
        Json.parseToJsonElement(File(path).readText()).jsonObject
    }

    /** Strict decoding: an unknown key in the fixture means the envelope changed, which protocol 1 forbids. */
    private val strict = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    private val request by lazy { strict.decodeFromJsonElement(SyncRequest.serializer(), golden.getValue("request")) }
    private val response by lazy { strict.decodeFromJsonElement(SyncResponse.serializer(), golden.getValue("response")) }

    @Test
    fun requestParsesStrictlyAndRoundTrips() {
        assertEquals(PROTOCOL_VERSION, request.protocol)
        assertEquals(listOf(SyncTables.PERSON, SyncTables.MEDICATION, SyncTables.VITAL), request.changes.map { it.table })
        assertEquals(golden.getValue("request"), strict.encodeToJsonElement(SyncRequest.serializer(), request))
        // The person keys live inside the opaque data; the envelope is plain protocol v1.
        val med = Json.parseToJsonElement(request.changes[1].data).jsonObject
        assertEquals("person-0b6c3c1e-uno", med.getValue("personId").jsonPrimitive.content)
        assertEquals("Vitaminas", med.getValue("groupName").jsonPrimitive.content)
    }

    @Test
    fun responseParsesStrictlyAndRoundTrips() {
        assertEquals(golden.getValue("response"), strict.encodeToJsonElement(SyncResponse.serializer(), response))
        val tomb = response.changes.single()
        assertEquals(SyncTables.PERSON, tomb.table)
        assertTrue(tomb.deleted)
        // What a v0.6 server answers for a person record: the same reason code this server uses.
        assertEquals(RejectedRecord(SyncTables.PERSON, "person-0b6c3c1e-uno", RejectReason.UNKNOWN_TABLE), response.rejected.single())
    }

    @Test
    fun thisServerAcceptsEveryGoldenRecord() {
        for (r in request.changes + response.changes) {
            assertNull(rejectReason(r, response.serverTime, Limits()), "${r.table}/${r.id}")
        }
    }

    @Test
    fun goldenRequestRoundTripsThroughTheServer() = serverTest {
        // Posted verbatim, as the client would send it (since "42" is past this empty server: epoch rotates, page from 0).
        val body = golden.getValue("request").toString()
        val pushed = client.syncRaw("tok-a1", body)
        assertEquals(HttpStatusCode.OK, pushed.status, pushed.bodyAsText())
        val echo = pushed.syncBody()
        assertTrue(echo.rejected.isEmpty(), "rejected: ${echo.rejected}")
        assertEquals(request.changes, echo.changes)

        // Another device of the household pulls exactly the same records, data byte for byte.
        val pulled = client.sync("tok-a2", device = "device-b").syncBody()
        assertEquals(request.changes, pulled.changes)
        assertEquals(request.changes.map { it.data }, pulled.changes.map { it.data })

        // The person tombstone of the golden response is stored and served as a tombstone that keeps its label.
        val tomb = response.changes.single()
        client.sync("tok-a2", since = pulled.cursor, changes = listOf(tomb), device = "device-b")
        val after = client.sync("tok-a1", since = pulled.cursor).syncBody().changes.single()
        assertEquals(tomb, after)
        assertTrue(after.deleted)
        assertEquals("Dos", Json.parseToJsonElement(after.data).jsonObject.getValue("label").jsonPrimitive.content)
    }
}

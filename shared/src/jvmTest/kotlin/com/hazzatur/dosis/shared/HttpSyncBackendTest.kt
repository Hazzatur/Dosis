package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncPayloadTooLargeException
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncResponse
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HttpSyncBackendTest {
    private val golden: JsonObject = Json.parseToJsonElement(
        (File("../protocol/sync-v1-golden.json").takeIf { it.exists() } ?: File("protocol/sync-v1-golden.json")).readText()
    ).jsonObject
    private val json = HttpSyncBackend.json
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun backend(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpSyncBackend("https://sync.example.test/", "dsk_secret", HttpClient(MockEngine(handler)))

    @Test fun requestMatchesTheGoldenFileAndResponseParses() = runTest {
        val request = json.decodeFromJsonElement(SyncRequest.serializer(), golden["request"]!!)
        var seen: HttpRequestData? = null
        val b = backend { req ->
            seen = req
            respond(golden["response"].toString(), HttpStatusCode.OK, jsonHeaders)
        }
        val response = b.exchange(request)
        val req = seen!!
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("https://sync.example.test/api/v1/sync", req.url.toString())
        assertEquals("Bearer dsk_secret", req.headers[HttpHeaders.Authorization])
        val body = Json.parseToJsonElement((req.body as TextContent).text)
        assertEquals(golden["request"], body)
        assertEquals(json.decodeFromJsonElement(SyncResponse.serializer(), golden["response"]!!), response)
        assertEquals("57", response.cursor)
        assertEquals("future_timestamp", response.rejected.single().reason)
        assertEquals("e1", response.epoch)
    }

    @Test fun infoAndKey() = runTest {
        val b = backend { req ->
            assertEquals("/api/v1/info", req.url.encodedPath)
            assertEquals(HttpMethod.Get, req.method)
            respond(golden["info"].toString(), HttpStatusCode.OK, jsonHeaders)
        }
        assertEquals("0.2.0", b.info().version)
        val sha = MessageDigest.getInstance("SHA-256").digest("dsk_secret".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("server:https://sync.example.test#" + sha.take(8), b.key)
        assertTrue("dsk_secret" !in b.key)
    }

    @Test fun errorsMapToTheContract() = runTest {
        val req = SyncRequest(deviceId = "d")
        fun err(code: String) = "{\"error\":\"$code\",\"message\":\"m\"}"
        assertFailsWith<SyncAuthException> { backend { respond(err("unauthorized"), HttpStatusCode.Unauthorized, jsonHeaders) }.exchange(req) }
        assertFailsWith<SyncAuthException> { backend { respond("", HttpStatusCode.Forbidden) }.exchange(req) }
        assertFailsWith<SyncPayloadTooLargeException> { backend { respond(err("body_too_large"), HttpStatusCode.PayloadTooLarge, jsonHeaders) }.exchange(req) }
        val bad = assertFailsWith<SyncRequestException> { backend { respond(err("invalid_cursor"), HttpStatusCode.BadRequest, jsonHeaders) }.exchange(req) }
        assertEquals("invalid_cursor", bad.code)
        assertFailsWith<SyncUnavailableException> { backend { respond("", HttpStatusCode.BadGateway) }.exchange(req) }
        assertFailsWith<SyncUnavailableException> { backend { throw IOException("offline") }.exchange(req) }
        assertFailsWith<SyncUnavailableException> { backend { respond("<html>", HttpStatusCode.OK) }.exchange(req) }
    }

    @Test fun rateLimitHonoursRetryAfter() = runTest {
        var calls = 0
        val b = backend {
            calls++
            if (calls == 1) respond("{\"error\":\"rate_limited\"}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "7"))
            else respond(golden["response"].toString(), HttpStatusCode.OK, jsonHeaders)
        }
        val start = testScheduler.currentTime
        b.exchange(SyncRequest(deviceId = "d"))
        assertEquals(2, calls)
        assertEquals(7_000, testScheduler.currentTime - start)
        assertEquals(null, b.retryAfterMs)

        val slow = backend { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "3600")) }
        assertFailsWith<SyncUnavailableException> { slow.exchange(SyncRequest(deviceId = "d")) }
        assertEquals(3_600_000, slow.retryAfterMs)
    }
}

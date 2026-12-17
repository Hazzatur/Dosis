package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.sync.DeleteDataResult
import com.hazzatur.dosis.shared.sync.HttpSyncBackend
import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncRequest
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import com.hazzatur.dosis.shared.sync.syncClientDefaults
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** v0.3 additions to [HttpSyncBackend]: DELETE /api/v1/data and "never follow redirects". */
class SyncBackendExtrasTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @Test fun deleteRemoteDataCallsTheServerContract() = runTest {
        var calls = 0
        val b = HttpSyncBackend("https://sync.example.test/base/", "dsk_secret", HttpClient(MockEngine { req ->
            calls++
            assertEquals(HttpMethod.Delete, req.method)
            assertEquals("https://sync.example.test/base/api/v1/data", req.url.toString())
            assertEquals("Bearer dsk_secret", req.headers[HttpHeaders.Authorization])
            respond("""{"deleted":12,"epoch":"e2"}""", HttpStatusCode.OK, jsonHeaders)
        }))
        assertEquals(DeleteDataResult(deleted = 12, epoch = "e2"), b.deleteRemoteData())
        assertEquals(1, calls)
    }

    @Test fun deleteRemoteDataErrorsMapLikeSync() = runTest {
        fun backend(status: HttpStatusCode, body: String = "") =
            HttpSyncBackend("https://h.test", "t", HttpClient(MockEngine { respond(body, status, jsonHeaders) }), maxRateLimitRetries = 0)
        assertFailsWith<SyncAuthException> { backend(HttpStatusCode.Unauthorized, """{"error":"unauthorized"}""").deleteRemoteData() }
        assertFailsWith<SyncUnavailableException> { backend(HttpStatusCode.InternalServerError).deleteRemoteData() }
        assertFailsWith<SyncUnavailableException> { backend(HttpStatusCode.TooManyRequests).deleteRemoteData() }
        assertFailsWith<SyncUnavailableException> { backend(HttpStatusCode.OK, "not json").deleteRemoteData() }
    }

    @Test fun redirectsAreNeverFollowed() = runTest {
        val seen = mutableListOf<String>()
        // Same configuration as the production OkHttp client, on a mock engine.
        val client = HttpClient(MockEngine { req ->
            seen += req.url.toString()
            if (req.url.host == "sync.example.test") {
                respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "http://evil.example.test/api/v1/info"))
            } else {
                respond("""{"serverTime":1,"version":"x","protocol":1}""", HttpStatusCode.OK, jsonHeaders)
            }
        }) { syncClientDefaults() }
        val b = HttpSyncBackend("https://sync.example.test", "dsk_secret", client)
        val e = assertFailsWith<SyncRequestException> { b.info() }
        assertEquals(HttpSyncBackend.REDIRECT, e.code)
        assertFailsWith<SyncRequestException> { b.exchange(SyncRequest(deviceId = "d")) }
        assertEquals(listOf("https://sync.example.test/api/v1/info", "https://sync.example.test/api/v1/sync"), seen)
    }
}

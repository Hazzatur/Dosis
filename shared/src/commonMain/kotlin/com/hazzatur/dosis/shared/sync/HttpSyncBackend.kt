package com.hazzatur.dosis.shared.sync

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Self-hosted server client (POST {base}/api/v1/sync, Bearer token), matching `server/` (rule 14).
 *
 * Errors:
 *  - 401/403 → [SyncAuthException];
 *  - 429 → waits `Retry-After` and retries (at most [maxRateLimitRetries] times, each wait at most
 *    [maxRetryWaitSeconds]); otherwise [SyncUnavailableException], with [retryAfterMs] set for the scheduler;
 *  - 413 → [SyncPayloadTooLargeException] (the engine splits the batch);
 *  - 3xx → [SyncRequestException] "redirect": redirects are never followed (the Authorization header
 *    must not travel to another URL, possibly over http); the user has to enter the final address;
 *  - other 4xx → [SyncRequestException] with the server's error code (e.g. "invalid_cursor");
 *  - network errors, timeouts, 5xx, unreadable answers → [SyncUnavailableException].
 * The token is only ever sent in the Authorization header and never logged.
 */
class HttpSyncBackend(
    baseUrl: String,
    private val token: String,
    private val client: HttpClient? = null,
    private val maxRateLimitRetries: Int = 2,
    private val maxRetryWaitSeconds: Long = 60,
) : SyncBackend {
    private val base = baseUrl.trim().trimEnd('/')
    private val http: HttpClient by lazy { client ?: defaultSyncHttpClient() }

    /** "server:<url>#<first 8 hex of sha256(token)>": a new URL or token gets its own cursor. */
    override val key: String = "server:$base#" + Sha256.hex(token.encodeToByteArray()).take(8)

    /** Set when the server asked us to slow down (429); null otherwise. */
    var retryAfterMs: Long? = null
        private set

    override suspend fun exchange(request: SyncRequest): SyncResponse = call(SyncResponse.serializer()) {
        http.post("$base/api/v1/sync") {
            auth()
            setBody(TextContent(json.encodeToString(SyncRequest.serializer(), request), ContentType.Application.Json))
        }
    }

    suspend fun info(): ServerInfo = call(ServerInfo.serializer()) {
        http.get("$base/api/v1/info") { auth() }
    }

    /**
     * DELETE {base}/api/v1/data: removes every record of this token's user on the server and rotates
     * the user's epoch (other connected devices then push all their data again). Local data is untouched.
     */
    suspend fun deleteRemoteData(): DeleteDataResult = call(DeleteDataResult.serializer()) {
        http.delete("$base/api/v1/data") { auth() }
    }

    private fun HttpRequestBuilder.auth() {
        header(HttpHeaders.Authorization, "Bearer $token")
        header(HttpHeaders.Accept, ContentType.Application.Json.toString())
    }

    private suspend fun <T> call(serializer: KSerializer<T>, send: suspend () -> HttpResponse): T {
        var retries = 0
        while (true) {
            val (status, body, retryAfter) = try {
                val r = send()
                Triple(r.status.value, r.bodyAsText(), r.headers[HttpHeaders.RetryAfter])
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SyncUnavailableException("network error (${e::class.simpleName})", e)
            }
            when (status) {
                in 200..299 -> {
                    retryAfterMs = null
                    return try {
                        json.decodeFromString(serializer, body)
                    } catch (e: Exception) {
                        throw SyncUnavailableException("unreadable server answer", e)
                    }
                }
                401, 403 -> throw SyncAuthException(errorCode(body) ?: "unauthorized")
                429 -> {
                    val wait = retryAfter?.trim()?.toLongOrNull()?.coerceAtLeast(1) ?: 60
                    retryAfterMs = wait * 1000
                    if (retries < maxRateLimitRetries && wait <= maxRetryWaitSeconds) {
                        retries++
                        delay(wait * 1000)
                        continue
                    }
                    throw SyncUnavailableException("rate limited; retry after $wait s")
                }
                413 -> throw SyncPayloadTooLargeException(errorCode(body) ?: "body_too_large")
                // 0 = fetch's opaque redirect on the web (redirect: "manual"); never seen on OkHttp.
                0, in 300..399 -> throw SyncRequestException(REDIRECT, "the server redirected the request ($status)")
                in 400..499 -> throw SyncRequestException(errorCode(body) ?: "http_$status", "server refused the request ($status)")
                else -> throw SyncUnavailableException("server error $status")
            }
        }
    }

    private fun errorCode(body: String): String? =
        runCatching { json.decodeFromString(ErrorBody.serializer(), body).error }.getOrNull()?.takeIf { it.isNotBlank() }

    @Serializable
    private data class ErrorBody(val error: String = "", val message: String = "")

    companion object {
        /** [SyncRequestException.code] for a 3xx answer (redirects are not followed). */
        const val REDIRECT = "redirect"

        /**
         * For callers without Ktor on their compile classpath (the Android app): the default OkHttp client.
         * The app uses [maxRateLimitRetries] = 0 so a 429 never holds its sync lock; it backs off instead.
         */
        fun create(baseUrl: String, token: String, maxRateLimitRetries: Int = 0): HttpSyncBackend =
            HttpSyncBackend(baseUrl, token, client = null, maxRateLimitRetries = maxRateLimitRetries)

        /** Wire JSON: defaults are written (protocol, enc, deleted…), unknown keys tolerated. */
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }
    }
}

/** Answer of DELETE /api/v1/data (same shape as the server's `DeleteDataResponse`). */
@Serializable
data class DeleteDataResult(val deleted: Int, val epoch: String)

/** OkHttp-based client (per platform) configured with [syncClientDefaults]. */
internal expect fun defaultSyncHttpClient(): HttpClient

/**
 * Settings every sync HTTP client uses: status codes are handled by [HttpSyncBackend] (no
 * expectSuccess), redirects are NOT followed (a redirect could carry the bearer token to another
 * host or downgrade to http), and sane timeouts so a dead server fails in seconds, not minutes.
 * No logging plugin: requests carry a token and health data.
 */
fun HttpClientConfig<*>.syncClientDefaults() {
    expectSuccess = false
    followRedirects = false
    install(HttpTimeout) {
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
        requestTimeoutMillis = 45_000
    }
}

package com.hazzatur.dosis.server

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.PayloadTooLargeException
import io.ktor.server.plugins.bodylimit.RequestBodyLimit
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import org.slf4j.event.Level

/** JSON settings shared by server and tests. Defaults are always encoded so clients see every field. */
val DosisJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** A 4xx answer with a stable error code. */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    message: String = "",
    val retryAfterSeconds: Long? = null,
) : RuntimeException(message)

private val log = LoggerFactory.getLogger("com.hazzatur.dosis.server")

/**
 * The whole HTTP API. Everything the module needs is passed in, so tests run it against a
 * temp-file database with a fake clock.
 */
fun Application.dosisModule(
    config: ServerConfig,
    tokens: TokenRegistry,
    store: SyncStore,
    clock: () -> Long = System::currentTimeMillis,
) {
    val limits = config.limits
    val perToken = RateLimiter(limits.requestsPerMinute, 60_000, clock)
    val failedAuth = RateLimiter(limits.failedAuthPerMinute, 60_000, clock)

    install(ContentNegotiation) { json(DosisJson) }
    install(RequestBodyLimit) { bodyLimit { limits.maxBodyBytes } }
    install(CallLogging) {
        level = Level.INFO
        // Method, path and status only: never headers (bearer token) or bodies (health data).
        format { call -> "${call.response.status()?.value} ${call.request.httpMethod.value} ${call.request.path()}" }
    }
    install(StatusPages) {
        exception<ApiException> { call, e ->
            if (e.status == HttpStatusCode.Unauthorized) call.response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            e.retryAfterSeconds?.let { call.response.header(HttpHeaders.RetryAfter, it.toString()) }
            call.respond(e.status, ErrorResponse(e.code, e.message ?: ""))
        }
        exception<PayloadTooLargeException> { call, _ ->
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("body_too_large", "request body exceeds ${limits.maxBodyBytes} bytes"))
        }
        exception<Throwable> { call, e ->
            // Class name only: exception messages may quote request content.
            log.error("unhandled {} on {} {}", e.javaClass.name, call.request.httpMethod.value, call.request.path())
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("internal_error"))
        }
    }

    fun clientIp(call: ApplicationCall): String {
        if (config.trustProxy) {
            // The right-most entry was added by our own proxy; entries to its left are client-supplied.
            call.request.headers[HttpHeaders.XForwardedFor]?.split(',')?.map { it.trim() }
                ?.lastOrNull { it.isNotEmpty() }?.let { return it }
        }
        return call.request.local.remoteAddress
    }

    /** Bearer auth + per-IP failed-auth limit + per-token rate limit. */
    fun authenticate(call: ApplicationCall): Caller {
        val ip = clientIp(call)
        if (failedAuth.isExhausted(ip)) {
            throw ApiException(HttpStatusCode.TooManyRequests, "too_many_auth_failures", "too many failed attempts", failedAuth.retryAfterSeconds(ip))
        }
        val header = call.request.headers[HttpHeaders.Authorization]
        val token = header?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()
        val caller = token?.takeIf { it.isNotEmpty() }?.let(tokens::authenticate)
        if (caller == null) {
            failedAuth.tryAcquire(ip)
            throw ApiException(HttpStatusCode.Unauthorized, "unauthorized", "missing or invalid bearer token")
        }
        if (!perToken.tryAcquire(caller.tokenId)) {
            throw ApiException(HttpStatusCode.TooManyRequests, "rate_limited", "too many requests", perToken.retryAfterSeconds(caller.tokenId))
        }
        return caller
    }

    routing {
        get("/health") {
            call.respondText("""{"status":"ok"}""", ContentType.Application.Json)
        }
        route("/api/v1") {
            get("/info") {
                authenticate(call)
                call.respond(ServerInfo(serverTime = clock(), version = SERVER_VERSION, protocol = PROTOCOL_VERSION))
            }
            post("/sync") {
                val caller = authenticate(call)
                val text = call.receiveText()
                val req = try {
                    DosisJson.decodeFromString(SyncRequest.serializer(), text)
                } catch (e: SerializationException) {
                    throw ApiException(HttpStatusCode.BadRequest, "invalid_json", "request body is not a valid SyncRequest")
                } catch (e: IllegalArgumentException) {
                    throw ApiException(HttpStatusCode.BadRequest, "invalid_json", "request body is not a valid SyncRequest")
                }
                if (req.protocol != PROTOCOL_VERSION) {
                    throw ApiException(HttpStatusCode.BadRequest, "unsupported_protocol", "this server speaks protocol $PROTOCOL_VERSION")
                }
                if (req.deviceId.isBlank() || req.deviceId.length > limits.maxDeviceIdLength) {
                    throw ApiException(HttpStatusCode.BadRequest, "invalid_device_id")
                }
                if (req.changes.size > limits.maxChanges) {
                    throw ApiException(HttpStatusCode.BadRequest, "too_many_changes", "at most ${limits.maxChanges} changes per request")
                }
                val since = when {
                    req.since.isNullOrEmpty() -> 0L
                    else -> req.since.toLongOrNull()?.takeIf { it >= 0 }
                        ?: throw ApiException(HttpStatusCode.BadRequest, "invalid_cursor")
                }
                val now = clock()
                val accepted = ArrayList<SyncRecord>(req.changes.size)
                val rejected = ArrayList<RejectedRecord>()
                for (r in req.changes) {
                    val reason = rejectReason(r, now, limits)
                    if (reason == null) accepted += r
                    else rejected += RejectedRecord(r.table.take(limits.maxIdLength), r.id.take(limits.maxIdLength), reason)
                }
                val page = store.sync(caller.user, since, accepted, limits.pageSize)
                call.respond(
                    SyncResponse(
                        cursor = page.cursor.toString(),
                        changes = page.changes,
                        hasMore = page.hasMore,
                        rejected = rejected,
                        serverTime = now,
                        epoch = page.epoch,
                    ),
                )
            }
            delete("/data") {
                val caller = authenticate(call)
                val (n, epoch) = store.deleteUser(caller.user)
                log.info("namespace wiped: {} records, epoch rotated", n)
                call.respond(DeleteDataResponse(deleted = n, epoch = epoch))
            }
        }
    }
}

/** Null when the record is acceptable, otherwise a [RejectReason]. */
fun rejectReason(r: SyncRecord, now: Long, limits: Limits): String? = when {
    r.table !in SyncTables.ALL -> RejectReason.UNKNOWN_TABLE
    r.id.isEmpty() || r.id.length > limits.maxIdLength -> RejectReason.INVALID_ID
    r.updatedAt < 0 || r.updatedBy.length > limits.maxDeviceIdLength || r.enc < 0 -> RejectReason.INVALID_STAMP
    r.data.length > limits.maxDataBytes || r.data.toByteArray(Charsets.UTF_8).size > limits.maxDataBytes ->
        RejectReason.DATA_TOO_LARGE
    r.updatedAt > now + limits.maxFutureMs -> RejectReason.FUTURE_TIMESTAMP
    else -> null
}

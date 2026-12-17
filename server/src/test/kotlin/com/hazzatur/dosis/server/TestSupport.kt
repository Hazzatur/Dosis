package com.hazzatur.dosis.server

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files

const val T0 = 1_797_134_600_000L

/** Synthetic tokens only. */
val TEST_TOKENS = TokenRegistry.parse(
    listOf("test" to "alice:tok-a1", "test" to "alice:tok-a2", "test" to "bob:tok-b"),
)

class Ctx(val store: SyncStore, private val clockRef: LongArray) {
    var now: Long
        get() = clockRef[0]
        set(v) { clockRef[0] = v }
}

/** Runs a testApplication against a fresh temp-file database. */
fun serverTest(
    limits: Limits = Limits(),
    trustProxy: Boolean = false,
    block: suspend ApplicationTestBuilder.(Ctx) -> Unit,
) {
    val dir = Files.createTempDirectory("dosis-server-test")
    val store = SyncStore(dir.resolve("dosis.db").toString())
    val clock = longArrayOf(T0)
    try {
        testApplication {
            application {
                dosisModule(ServerConfig(limits = limits, trustProxy = trustProxy), TEST_TOKENS, store) { clock[0] }
            }
            block(Ctx(store, clock))
        }
    } finally {
        store.close()
        dir.toFile().deleteRecursively()
    }
}

fun rec(
    id: String,
    updatedAt: Long = T0,
    by: String = "device-a",
    table: String = SyncTables.DOSE,
    data: String = """{"id":"$id"}""",
    deleted: Boolean = false,
) = SyncRecord(table = table, id = id, updatedAt = updatedAt, updatedBy = by, deleted = deleted, data = data)

suspend fun HttpClient.syncRaw(token: String?, body: String, ip: String? = null): HttpResponse =
    post("/api/v1/sync") {
        if (token != null) bearerAuth(token)
        if (ip != null) header("X-Forwarded-For", ip)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

suspend fun HttpClient.sync(token: String, since: String? = null, changes: List<SyncRecord> = emptyList(), device: String = "device-a"): HttpResponse =
    syncRaw(token, DosisJson.encodeToString(SyncRequest.serializer(), SyncRequest(deviceId = device, since = since, changes = changes)))

suspend fun HttpResponse.syncBody(): SyncResponse = DosisJson.decodeFromString(SyncResponse.serializer(), bodyAsText())

suspend fun HttpClient.info(token: String?, ip: String? = null): HttpResponse =
    get("/api/v1/info") {
        if (token != null) bearerAuth(token)
        if (ip != null) header("X-Forwarded-For", ip)
    }

suspend fun HttpClient.deleteData(token: String): HttpResponse = delete("/api/v1/data") { bearerAuth(token) }

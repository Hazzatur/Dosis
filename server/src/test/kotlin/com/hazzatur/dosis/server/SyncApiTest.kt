package com.hazzatur.dosis.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SyncApiTest {

    @Test
    fun healthNeedsNoAuth() = serverTest {
        val r = client.get("/health")
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(r.bodyAsText().contains("\"ok\""))
    }

    @Test
    fun unauthorizedWithoutOrWithBadToken() = serverTest {
        for (token in listOf(null, "nope", "")) {
            val i = client.info(token)
            assertEquals(HttpStatusCode.Unauthorized, i.status, "info token=$token")
            assertEquals("Bearer", i.headers[HttpHeaders.WWWAuthenticate])
            val s = client.syncRaw(token, """{"deviceId":"d"}""")
            assertEquals(HttpStatusCode.Unauthorized, s.status, "sync token=$token")
        }
        val d = client.deleteData("tok-a1x")
        assertEquals(HttpStatusCode.Unauthorized, d.status)
    }

    @Test
    fun infoWithToken() = serverTest { ctx ->
        val r = client.info("tok-a1")
        assertEquals(HttpStatusCode.OK, r.status)
        val info = DosisJson.decodeFromString(ServerInfo.serializer(), r.bodyAsText())
        assertEquals(ServerInfo(ctx.now, SERVER_VERSION, 1), info)
        assertEquals("0.8.0", info.version)
    }

    @Test
    fun pushThenPullFromOtherDevice() = serverTest {
        val a = listOf(rec("m1", table = SyncTables.MEDICATION), rec("m1@1", data = """{"status":"TAKEN"}"""))
        val pushed = client.sync("tok-a1", changes = a).syncBody()
        assertTrue(pushed.rejected.isEmpty())
        assertTrue(pushed.epoch.isNotEmpty())
        assertEquals(a, pushed.changes, "echo of own pushes")

        // Second device of the same user, from the beginning.
        val pulled = client.sync("tok-a2", since = null, device = "device-b").syncBody()
        assertEquals(a, pulled.changes)
        assertFalse(pulled.hasMore)
        assertEquals(pushed.epoch, pulled.epoch)
        assertEquals("2", pulled.cursor)

        // Nothing new: empty page, cursor stays (never goes back to 0).
        val again = client.sync("tok-a2", since = pulled.cursor, device = "device-b").syncBody()
        assertTrue(again.changes.isEmpty())
        assertEquals(pulled.cursor, again.cursor)
    }

    @Test
    fun lastWriteWinsAndEqualIsNoop() = serverTest { ctx ->
        client.sync("tok-a1", changes = listOf(rec("x", updatedAt = 100, by = "a", data = "v1")))
        val c1 = client.sync("tok-a1").syncBody().cursor

        // Older stamp: ignored, no new seq.
        client.sync("tok-a1", since = c1, changes = listOf(rec("x", updatedAt = 50, by = "z", data = "old")))
        // Equal stamp (a replayed push): no-op even if data differs.
        client.sync("tok-a1", since = c1, changes = listOf(rec("x", updatedAt = 100, by = "a", data = "replay")))
        assertEquals(1, ctx.store.maxSeq())
        val unchanged = client.sync("tok-a2", since = c1).syncBody()
        assertTrue(unchanged.changes.isEmpty())
        assertEquals("v1", client.sync("tok-a2").syncBody().changes.single().data)

        // Same time, larger device id wins the tie.
        client.sync("tok-a1", changes = listOf(rec("x", updatedAt = 100, by = "b", data = "tie")))
        assertEquals("tie", client.sync("tok-a2").syncBody().changes.single().data)

        // Newer stamp wins, and the pull since the old cursor returns only the new version.
        client.sync("tok-a1", changes = listOf(rec("x", updatedAt = 200, by = "a", data = "v2", deleted = true)))
        val latest = client.sync("tok-a2", since = c1).syncBody().changes.single()
        assertEquals("v2", latest.data)
        assertTrue(latest.deleted)
        assertEquals(1, ctx.store.count("alice")) // one row per (table, id)
    }

    @Test
    fun duplicatesInOneRequestKeepTheNewest() = serverTest {
        val body = client.sync(
            "tok-a1",
            changes = listOf(rec("x", updatedAt = 5, data = "b"), rec("x", updatedAt = 9, data = "c"), rec("x", updatedAt = 1, data = "a")),
        ).syncBody()
        assertEquals(listOf("c"), body.changes.map { it.data })
    }

    @Test
    fun namespacesAreIsolated() = serverTest { ctx ->
        client.sync("tok-a1", changes = listOf(rec("shared-id", data = "alice")))
        val bob = client.sync("tok-b").syncBody()
        assertTrue(bob.changes.isEmpty())
        assertNotEquals(client.sync("tok-a1").syncBody().epoch, bob.epoch)

        client.sync("tok-b", changes = listOf(rec("shared-id", updatedAt = T0 + 1, data = "bob")))
        assertEquals("alice", client.sync("tok-a2").syncBody().changes.single().data)
        assertEquals("bob", client.sync("tok-b").syncBody().changes.single().data)
        assertEquals(1, ctx.store.count("alice"))
        assertEquals(1, ctx.store.count("bob"))
    }

    @Test
    fun paginationWithHasMore() = serverTest {
        val records = (1..600).map { rec("d$it", updatedAt = T0 - 1000 + it) }
        client.sync("tok-a1", changes = records)

        val p1 = client.sync("tok-a2").syncBody()
        assertEquals(500, p1.changes.size)
        assertTrue(p1.hasMore)
        assertEquals("500", p1.cursor)
        assertEquals(records.take(500), p1.changes)

        val p2 = client.sync("tok-a2", since = p1.cursor).syncBody()
        assertEquals(records.drop(500), p2.changes)
        assertFalse(p2.hasMore)
        assertEquals("600", p2.cursor)
    }

    @Test
    fun futureTimestampsAreRejected() = serverTest { ctx ->
        val ok = rec("ok", updatedAt = ctx.now + 23 * 3_600_000L)
        val future = rec("future", updatedAt = ctx.now + 25 * 3_600_000L)
        val r = client.sync("tok-a1", changes = listOf(ok, future)).syncBody()
        assertEquals(listOf(RejectedRecord(SyncTables.DOSE, "future", RejectReason.FUTURE_TIMESTAMP)), r.rejected)
        assertEquals(listOf(ok), r.changes)
        assertEquals(ctx.now, r.serverTime)
    }

    @Test
    fun invalidRecordsAreRejectedOneByOne() = serverTest(limits = Limits(maxDataBytes = 100)) {
        val good = rec("good")
        val r = client.sync(
            "tok-a1",
            changes = listOf(
                rec("t", table = "secrets"),
                rec("x".repeat(201)),
                rec(""),
                rec("big", data = "é".repeat(60)), // 120 bytes in UTF-8
                rec("neg", updatedAt = -1),
                good,
            ),
        ).syncBody()
        assertEquals(
            listOf(RejectReason.UNKNOWN_TABLE, RejectReason.INVALID_ID, RejectReason.INVALID_ID, RejectReason.DATA_TOO_LARGE, RejectReason.INVALID_STAMP),
            r.rejected.map { it.reason },
        )
        assertEquals(listOf(good), r.changes)
    }

    @Test
    fun badRequests() = serverTest(limits = Limits(maxChanges = 3)) {
        assertEquals(HttpStatusCode.BadRequest, client.syncRaw("tok-a1", """{"protocol":2,"deviceId":"d"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.syncRaw("tok-a1", "not json").status)
        assertEquals(HttpStatusCode.BadRequest, client.syncRaw("tok-a1", """{"since":"1"}""").status) // no deviceId
        assertEquals(HttpStatusCode.BadRequest, client.syncRaw("tok-a1", """{"deviceId":"d","since":"abc"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.syncRaw("tok-a1", """{"deviceId":"d","since":"-1"}""").status)
        val tooMany = client.sync("tok-a1", changes = (1..4).map { rec("r$it") })
        assertEquals(HttpStatusCode.BadRequest, tooMany.status)
        assertTrue(tooMany.bodyAsText().contains("too_many_changes"))
        assertEquals(HttpStatusCode.OK, client.sync("tok-a1", changes = (1..3).map { rec("r$it") }).status)
    }

    @Test
    fun bodyLimit() = serverTest {
        val huge = """{"deviceId":"d","changes":[],"pad":"${"x".repeat(1_100_000)}"}"""
        assertEquals(HttpStatusCode.PayloadTooLarge, client.syncRaw("tok-a1", huge).status)
        // Just under the limit is accepted (unknown keys are ignored).
        val fits = """{"deviceId":"d","pad":"${"x".repeat(1_000_000)}"}"""
        assertEquals(HttpStatusCode.OK, client.syncRaw("tok-a1", fits).status)
    }

    @Test
    fun deleteDataWipesNamespaceAndRotatesEpoch() = serverTest { ctx ->
        client.sync("tok-a1", changes = listOf(rec("a1"), rec("a2")))
        client.sync("tok-b", changes = listOf(rec("b1")))
        val before = client.sync("tok-a1").syncBody()
        val bobBefore = client.sync("tok-b").syncBody().epoch

        val del = client.deleteData("tok-a2")
        assertEquals(HttpStatusCode.OK, del.status)
        val body = DosisJson.decodeFromString(DeleteDataResponse.serializer(), del.bodyAsText())
        assertEquals(2, body.deleted)
        assertNotEquals(before.epoch, body.epoch)

        val after = client.sync("tok-a1", since = before.cursor).syncBody()
        assertEquals(body.epoch, after.epoch)
        assertTrue(client.sync("tok-a1").syncBody().changes.isEmpty())
        assertEquals(0, ctx.store.count("alice"))

        val bob = client.sync("tok-b").syncBody()
        assertEquals(bobBefore, bob.epoch)
        assertEquals(1, bob.changes.size)
    }

    @Test
    fun cursorBeyondServerRotatesEpoch() = serverTest {
        val first = client.sync("tok-a1", changes = listOf(rec("a"))).syncBody()
        // A cursor the server never issued: its database went back in time (old backup restored).
        val r = client.sync("tok-a1", since = "999").syncBody()
        assertNotEquals(first.epoch, r.epoch)
        assertEquals(listOf(rec("a")), r.changes)
        assertEquals("1", r.cursor)
    }

    @Test
    fun rateLimitPerToken() = serverTest(limits = Limits(requestsPerMinute = 3)) { ctx ->
        repeat(3) { assertEquals(HttpStatusCode.OK, client.info("tok-a1").status) }
        val limited = client.info("tok-a1")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertTrue((limited.headers[HttpHeaders.RetryAfter]?.toLong() ?: 0) > 0)
        // Other tokens (even of the same user) have their own bucket.
        assertEquals(HttpStatusCode.OK, client.info("tok-a2").status)
        ctx.now += 20_000 // refills one request
        assertEquals(HttpStatusCode.OK, client.info("tok-a1").status)
        assertEquals(HttpStatusCode.TooManyRequests, client.info("tok-a1").status)
    }

    @Test
    fun failedAuthIsLimitedPerIp() = serverTest(limits = Limits(failedAuthPerMinute = 2), trustProxy = true) { ctx ->
        val attacker = "203.0.113.7"
        repeat(2) { assertEquals(HttpStatusCode.Unauthorized, client.info("guess$it", ip = attacker).status) }
        assertEquals(HttpStatusCode.TooManyRequests, client.info("guess3", ip = attacker).status)
        // Even a valid token is refused from the blocked IP while blocked...
        assertEquals(HttpStatusCode.TooManyRequests, client.info("tok-a1", ip = attacker).status)
        // ...but other IPs are unaffected (proxy-supplied right-most entry is used).
        assertEquals(HttpStatusCode.OK, client.info("tok-a1", ip = "$attacker, 198.51.100.2").status)
        ctx.now += 60_000
        assertEquals(HttpStatusCode.OK, client.info("tok-a1", ip = attacker).status)
    }
}

package com.hazzatur.dosis.server

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TokensAndConfigTest {
    @Test
    fun envAndFileTokens() {
        val file = Files.createTempFile("tokens", ".txt")
        val hashed = TokenRegistry.hex(TokenRegistry.sha256("tok-hashed"))
        Files.writeString(
            file,
            """
            # comment line
            carol:tok-c   # trailing comment

            carol:sha256:$hashed
            """.trimIndent(),
        )
        val reg = TokenRegistry.load(" alice:tok-a , bob:tok-b", file)
        assertEquals(4, reg.tokenCount)
        assertEquals(3, reg.userCount)
        assertEquals("alice", reg.authenticate("tok-a")?.user)
        assertEquals("bob", reg.authenticate("tok-b")?.user)
        assertEquals("carol", reg.authenticate("tok-c")?.user)
        assertEquals("carol", reg.authenticate("tok-hashed")?.user)
        assertNull(reg.authenticate("tok-x"))
        assertNull(reg.authenticate("sha256:$hashed")) // the hash itself is not a valid token
        assertNotEquals(reg.authenticate("tok-c")?.tokenId, reg.authenticate("tok-hashed")?.tokenId)
        Files.delete(file)
    }

    @Test
    fun tokenWithColonsIsKept() {
        val reg = TokenRegistry.parse(listOf("x" to "a:b:c"))
        assertEquals("a", reg.authenticate("b:c")?.user)
    }

    @Test
    fun invalidLinesFailWithoutEchoingTheToken() {
        val e1 = assertFailsWith<IllegalArgumentException> { TokenRegistry.parse(listOf("env" to "no-colon-secret")) }
        assertTrue("no-colon-secret" !in e1.message!!)
        assertFailsWith<IllegalArgumentException> { TokenRegistry.parse(listOf("env" to "bad user:tok")) }
        assertFailsWith<IllegalArgumentException> { TokenRegistry.parse(listOf("env" to "alice:")) }
        val dup = assertFailsWith<IllegalArgumentException> {
            TokenRegistry.parse(listOf("1" to "alice:same-secret", "2" to "bob:same-secret"))
        }
        assertTrue("same-secret" !in dup.message!!)
        assertFailsWith<IllegalArgumentException> { TokenRegistry.load(null, Files.createTempDirectory("t").resolve("missing")) }
    }

    @Test
    fun generatedTokenFormat() {
        val t = TokenRegistry.generate()
        assertTrue(Regex("dsk_[A-Za-z0-9_-]{43}").matches(t), t)
        assertNotEquals(t, TokenRegistry.generate())
    }

    @Test
    fun configFromEnvAndFlags() {
        val env = mapOf("DOSIS_DB" to "/data/x.db", "DOSIS_PORT" to "9000", "DOSIS_HOST" to "127.0.0.1", "DOSIS_TRUST_PROXY" to "TRUE")
        val c = ServerConfig.from(env, emptyList())
        assertEquals(ServerConfig(dbPath = "/data/x.db", host = "127.0.0.1", port = 9000, trustProxy = true), c)
        val d = ServerConfig.from(emptyMap(), emptyList())
        assertEquals(ServerConfig(), d)
        assertEquals("./dosis.db", d.dbPath)
        assertEquals(8080, d.port)
        assertEquals("0.0.0.0", d.host)
        val f = ServerConfig.from(env, listOf("--port", "7000", "--db=/tmp/y.db", "--tokens-file", "t.txt"))
        assertEquals(7000, f.port)
        assertEquals("/tmp/y.db", f.dbPath)
        assertEquals("t.txt", f.tokensFile)
        assertFailsWith<IllegalArgumentException> { ServerConfig.from(emptyMap(), listOf("--port", "0")) }
        assertFailsWith<IllegalArgumentException> { ServerConfig.from(emptyMap(), listOf("--bogus")) }
        assertFailsWith<IllegalArgumentException> { ServerConfig.from(emptyMap(), listOf("--db")) }
    }

    @Test
    fun rejectReasons() {
        val l = Limits()
        assertNull(rejectReason(rec("ok"), T0, l))
        assertEquals(RejectReason.FUTURE_TIMESTAMP, rejectReason(rec("f", updatedAt = T0 + l.maxFutureMs + 1), T0, l))
        assertNull(rejectReason(rec("edge", updatedAt = T0 + l.maxFutureMs), T0, l))
        assertNull(rejectReason(rec("x".repeat(200)), T0, l))
        assertEquals(RejectReason.DATA_TOO_LARGE, rejectReason(rec("d", data = "x".repeat(64 * 1024 + 1)), T0, l))
        assertNull(rejectReason(rec("d", data = "x".repeat(64 * 1024)), T0, l))
    }
}

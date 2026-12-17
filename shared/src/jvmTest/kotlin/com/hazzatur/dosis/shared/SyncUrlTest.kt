package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.sync.SyncUrl
import com.hazzatur.dosis.shared.sync.SyncUrl.Problem
import com.hazzatur.dosis.shared.sync.SyncUrl.Result
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncUrlTest {
    private fun ok(input: String, debug: Boolean = false): String {
        val r = SyncUrl.normalize(input, debug)
        check(r is Result.Ok) { "$input -> $r" }
        return r.url
    }

    private fun problem(input: String, debug: Boolean = false): Problem? = (SyncUrl.normalize(input, debug) as? Result.Invalid)?.problem

    @Test fun normalizes() {
        assertEquals("https://dosis.example.com", ok("dosis.example.com"))
        assertEquals("https://dosis.example.com", ok("  https://Dosis.Example.COM/  "))
        assertEquals("https://dosis.example.com:8443/sync", ok("HTTPS://dosis.example.com:8443/sync///"))
        assertEquals("https://dosis.example.com/a/b", ok("https://dosis.example.com/a/b/"))
        assertEquals("https://192.168.1.10:8080", ok("192.168.1.10:8080"))
        assertEquals("https://[fd00::1]:8080", ok("https://[FD00::1]:8080/"))
        assertEquals("https://dosis.example.com", ok("https://dosis.example.com."))
    }

    @Test fun rejects() {
        assertEquals(Problem.EMPTY, problem("   "))
        assertEquals(Problem.BAD_SCHEME, problem("ftp://x.example.com"))
        assertEquals(Problem.BAD_SCHEME, problem("mailto:a"))
        assertEquals(Problem.HAS_USERINFO, problem("https://user:pass@example.com"))
        assertEquals(Problem.HAS_USERINFO, problem("https://user@example.com/x"))
        assertEquals(Problem.HAS_QUERY_OR_FRAGMENT, problem("https://example.com/?a=1"))
        assertEquals(Problem.HAS_QUERY_OR_FRAGMENT, problem("https://example.com#frag"))
        assertEquals(Problem.BAD_PORT, problem("https://example.com:0"))
        assertEquals(Problem.BAD_PORT, problem("https://example.com:70000"))
        assertEquals(Problem.BAD_PORT, problem("https://example.com:"))
        assertEquals(Problem.BAD_HOST, problem("https://"))
        assertEquals(Problem.BAD_HOST, problem("https://exa mple.com".replace(" ", "!")))
        assertEquals(Problem.BAD_PATH, problem("https://exa mple.com"))
        assertEquals(Problem.BAD_PATH, problem("https://example.com/a/../b"))
    }

    @Test fun cleartextOnlyForEmulatorAndLoopbackInDebug() {
        assertEquals("http://10.0.2.2:8080", ok("http://10.0.2.2:8080/", debug = true))
        assertEquals("http://localhost:8080", ok("http://LOCALHOST:8080", debug = true))
        assertEquals("http://127.0.0.1:8080", ok("http://127.0.0.1:8080", debug = true))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://10.0.2.2:8080", debug = false))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://localhost:8080", debug = false))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://192.168.1.10:8080", debug = true))
        assertEquals(Problem.CLEARTEXT_NOT_ALLOWED, problem("http://dosis.example.com", debug = true))
        // No scheme = https, also for the emulator host.
        assertEquals("https://10.0.2.2:8080", ok("10.0.2.2:8080", debug = true))
    }

    @Test fun hostOf() {
        assertEquals("dosis.example.com", SyncUrl.hostOf("https://dosis.example.com:8443/x"))
        assertEquals("[fd00::1]", SyncUrl.hostOf("https://[fd00::1]:8080"))
        assertEquals("10.0.2.2", SyncUrl.hostOf("http://10.0.2.2:8080"))
    }

    @Test fun localNetworkHosts() {
        listOf("10.0.2.2", "192.168.1.10", "172.16.0.1", "172.31.255.255", "169.254.1.1", "nas.local", "pi.lan", "x.home.arpa", "[fd12::1]", "[fe80::1]")
            .forEach { assertTrue(SyncUrl.isLocalNetworkHost(it), it) }
        listOf("dosis.example.com", "8.8.8.8", "172.32.0.1", "localhost", "127.0.0.1", "[2001:db8::1]", "local.example.com")
            .forEach { assertFalse(SyncUrl.isLocalNetworkHost(it), it) }
    }

    @Test fun cgnatIsPrivate() {
        // 100.64.0.0/10 (CGNAT, Tailscale): Android 17 gates it as local network.
        listOf("100.64.0.1", "100.100.100.100", "100.127.255.255").forEach { assertTrue(SyncUrl.isLocalNetworkHost(it), it) }
        listOf("100.63.255.255", "100.128.0.1", "100.0.0.1").forEach { assertFalse(SyncUrl.isLocalNetworkHost(it), it) }
    }

    @Test fun connectStrings() {
        assertEquals("https://dosis.example.com/x" to "dsk_abc-_1", SyncUrl.parseConnectString("dosis://connect?url=https%3A%2F%2Fdosis.example.com%2Fx&token=dsk_abc-_1"))
        assertEquals("https://dosis.example.com" to "dsk_abc", SyncUrl.parseConnectString(" https://dosis.example.com#dsk_abc "))
        assertEquals("https://h.example.com/p" to "dsk_x", SyncUrl.parseConnectString("dosis1:https://h.example.com/p#dsk_x"))
        assertEquals("http://10.0.2.2:8080" to "dsk_t+1", SyncUrl.parseConnectString("dosis://connect?token=dsk_t+1&url=http://10.0.2.2:8080"))
        assertNull(SyncUrl.parseConnectString("https://dosis.example.com"))
        assertNull(SyncUrl.parseConnectString("dsk_only_a_token"))
        assertNull(SyncUrl.parseConnectString("dosis://connect?url=https://x.example.com"))
        assertNull(SyncUrl.parseConnectString("#dsk_x"))
        assertNull(SyncUrl.parseConnectString("https://h.example.com#two words"))
    }
}

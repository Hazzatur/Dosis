package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.sync.SyncAuthException
import com.hazzatur.dosis.shared.sync.SyncRequestException
import com.hazzatur.dosis.shared.sync.SyncUnavailableException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownServiceException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncPolicyTest {
    @Test fun errorsMapToStatesAndCodesOnly() {
        assertEquals(SyncPolicy.Failure(SyncState.AUTH_FAILED, "unauthorized"), SyncPolicy.classify(SyncAuthException("unauthorized"), null))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "unavailable"), SyncPolicy.classify(SyncUnavailableException("server error 502"), null))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "rate_limited", 60_000), SyncPolicy.classify(SyncUnavailableException("x"), 60_000))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "timeout"), SyncPolicy.classify(RunTimeoutException(), null))
        assertEquals(SyncPolicy.Failure(SyncState.ERROR, "redirect"), SyncPolicy.classify(SyncRequestException("redirect", "m"), null))
        assertEquals(SyncPolicy.Failure(SyncState.AUTH_FAILED, "token_unreadable"), SyncPolicy.classify(TokenUnreadableException(), null))
        // Never an exception message (could hold a URL or data).
        assertEquals(SyncPolicy.Failure(SyncState.ERROR, "internal"), SyncPolicy.classify(IllegalStateException("Aspirin 100 mg"), null))
        assertEquals("bad_code_1", SyncPolicy.sanitizeCode("Bad_Code_1"))
        assertEquals("badcode1script", SyncPolicy.sanitizeCode("Bad Code-1 <script>"))
        assertEquals("unknown", SyncPolicy.sanitizeCode("!!!"))
        assertEquals("0.3.0", SyncPolicy.sanitizeVersion("0.3.0\n"))
    }

    // HttpSyncBackend wraps every network error as SyncUnavailableException("network error (…)", cause).
    private fun wrapped(cause: Throwable) = SyncUnavailableException("network error (${cause::class.simpleName})", cause)

    @Test fun sslHandshakeIsTls() {
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "tls"), SyncPolicy.classify(wrapped(SSLHandshakeException("handshake")), null))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "tls"), SyncPolicy.classify(wrapped(SSLPeerUnverifiedException("Hostname x not verified")), null))
    }

    @Test fun certPathInCauseChainIsTls() {
        // Android: SSLHandshakeException ← CertificateException ← CertPathValidatorException; here deeper, under an IOException.
        val certPath = CertPathValidatorException("Trust anchor for certification path not found.")
        val chain = IOException("io", CertificateException("cert", certPath))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "tls"), SyncPolicy.classify(wrapped(chain), null))
    }

    @Test fun cleartextIsCleartext() {
        val e = UnknownServiceException("CLEARTEXT communication to 10.0.2.2 not permitted by network security policy")
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "cleartext"), SyncPolicy.classify(wrapped(e), null))
        // Another UnknownServiceException is just "unavailable".
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "unavailable"), SyncPolicy.classify(wrapped(UnknownServiceException("other")), null))
    }

    @Test fun plainIoExceptionStaysOffline() {
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "unavailable"), SyncPolicy.classify(wrapped(ConnectException("refused")), null))
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "unavailable"), SyncPolicy.classify(wrapped(IOException("reset")), null))
        // Rate limiting still wins (its Retry-After drives the scheduler), whatever the cause.
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "rate_limited", 5_000), SyncPolicy.classify(wrapped(SSLHandshakeException("x")), 5_000))
        // TLS outside the SyncUnavailableException branch keeps its old mapping.
        assertEquals(SyncPolicy.Failure(SyncState.ERROR, "internal"), SyncPolicy.classify(SSLHandshakeException("x"), null))
        // A cause cycle terminates.
        val a = IOException("a")
        val b = IOException("b", a)
        a.initCause(b)
        assertEquals(SyncPolicy.Failure(SyncState.OFFLINE, "unavailable"), SyncPolicy.classify(wrapped(b), null))
    }

    @Test fun backoffGrowsAndIsCapped() {
        assertEquals(0, SyncPolicy.backoffMs(0))
        assertEquals(30_000, SyncPolicy.backoffMs(1))
        assertEquals(60_000, SyncPolicy.backoffMs(2))
        assertEquals(120_000, SyncPolicy.backoffMs(3))
        assertEquals(30 * 60_000L, SyncPolicy.backoffMs(50))
    }

    @Test fun whoMayAttemptDuringBackoff() {
        val now = 1_000_000L
        val later = now + 10_000
        // plain offline back-off
        assertFalse(SyncPolicy.shouldAttempt(SyncReason.LOCAL, now, backoffUntil = later, rateLimitedUntil = 0))
        assertFalse(SyncPolicy.shouldAttempt(SyncReason.PERIODIC, now, later, 0))
        assertFalse(SyncPolicy.shouldAttempt(SyncReason.APP_OPEN, now, later, 0))
        assertTrue(SyncPolicy.shouldAttempt(SyncReason.RINGING, now, later, 0))
        assertTrue(SyncPolicy.shouldAttempt(SyncReason.WORKER, now, later, 0))
        assertTrue(SyncPolicy.shouldAttempt(SyncReason.USER, now, later, 0))
        // server said Retry-After
        assertFalse(SyncPolicy.shouldAttempt(SyncReason.RINGING, now, 0, later))
        assertFalse(SyncPolicy.shouldAttempt(SyncReason.WORKER, now, 0, later))
        assertTrue(SyncPolicy.shouldAttempt(SyncReason.USER, now, 0, later))
        assertTrue(SyncPolicy.shouldAttempt(SyncReason.LOCAL, later, later, later))
    }

    @Test fun appOpenAfterFiveMinutes() {
        assertTrue(SyncPolicy.isAppOpenDue(1_000_000, null))
        assertFalse(SyncPolicy.isAppOpenDue(1_000_000, 1_000_000 - 60_000))
        assertTrue(SyncPolicy.isAppOpenDue(1_000_000, 1_000_000 - 6 * 60_000))
        assertTrue(SyncPolicy.isAppOpenDue(1_000_000, 2_000_000)) // clock went back
    }

    @Test fun localNetworkPermissionOnlyOnApi37ForLanHosts() {
        assertTrue(SyncPolicy.needsLocalNetworkPermission(37, "192.168.1.10", granted = false))
        assertTrue(SyncPolicy.needsLocalNetworkPermission(37, "10.0.2.2", granted = false))
        assertFalse(SyncPolicy.needsLocalNetworkPermission(37, "192.168.1.10", granted = true))
        assertFalse(SyncPolicy.needsLocalNetworkPermission(36, "192.168.1.10", granted = false))
        assertFalse(SyncPolicy.needsLocalNetworkPermission(37, "dosis.example.com", granted = false))
    }

    @Test fun silentPhoneOnlyWhileSyncReallyWorks() {
        val now = 10L * 24 * 3600_000
        assertTrue(SyncPolicy.connectedForReminders(true, false, now - 60_000, now))
        assertFalse(SyncPolicy.connectedForReminders(false, false, now - 60_000, now))
        assertFalse(SyncPolicy.connectedForReminders(true, true, now - 60_000, now))
        assertFalse(SyncPolicy.connectedForReminders(true, false, null, now))
        assertFalse(SyncPolicy.connectedForReminders(true, false, now - SyncPolicy.STALE_AFTER_MS, now))
        assertFalse(SyncPolicy.connectedForReminders(true, false, now + 60_000, now)) // future = clock trouble
    }

    @Test fun accountSwitchWarning() {
        assertNull(SyncPolicy.switchWarning(hasExchangedData = false, previousKey = null, newKey = "server:a#1"))
        assertEquals(SyncPolicy.SwitchWarning.OTHER_SOURCE, SyncPolicy.switchWarning(true, null, "server:a#1"))
        assertEquals(SyncPolicy.SwitchWarning.OTHER_SOURCE, SyncPolicy.switchWarning(true, "server:b#2", "server:a#1"))
        assertEquals(SyncPolicy.SwitchWarning.OTHER_SOURCE, SyncPolicy.switchWarning(false, "server:b#2", "server:a#1"))
        assertEquals(SyncPolicy.SwitchWarning.SAME_SERVER_AGAIN, SyncPolicy.switchWarning(true, "server:a#1", "server:a#1"))
        val k1 = SyncPolicy.backendKey("https://h.example.com", "dsk_one")
        val k2 = SyncPolicy.backendKey("https://h.example.com", "dsk_two")
        assertTrue(k1 != k2 && "dsk_one" !in k1)
    }

    @Test fun statusFromStoredValues() {
        assertEquals(SyncStatus(), SyncPolicy.statusOf(SyncPrefs.Snapshot(), busy = true))
        val s = SyncPrefs.Snapshot(url = "https://h.example.com:8443/x", tokenEnc = "enc", lastOkAt = 5, state = "OFFLINE", error = "timeout")
        assertEquals(SyncStatus(SyncState.OFFLINE, 5, null, "timeout", "h.example.com"), SyncPolicy.statusOf(s, busy = false))
        assertEquals(SyncState.SYNCING, SyncPolicy.statusOf(s, busy = true).state)
        assertEquals(SyncState.AUTH_FAILED, SyncPolicy.statusOf(s.copy(authFailed = true), busy = true).state)
        assertEquals(SyncState.IDLE, SyncPolicy.statusOf(s.copy(state = null), busy = false).state)
        assertEquals(SyncState.IDLE, SyncPolicy.statusOf(s.copy(state = "BOGUS"), busy = false).state)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun coalescerFoldsBurstsAndNeverDropsALateChange() = runTest {
        var runs = 0
        val c = Coalescer(backgroundScope, 3_000) { runs++; delay(5_000) }
        repeat(10) { c.trigger(); advanceTimeBy(100) }   // a burst within the 3 s window
        advanceTimeBy(3_000); runCurrent()
        assertEquals(1, runs)
        c.trigger(); c.trigger()                          // during the run: one follow-up, not two
        advanceTimeBy(5_000 + 3_000 + 1); runCurrent()
        assertEquals(2, runs)
        advanceTimeBy(60_000); runCurrent()
        assertEquals(2, runs)                             // nothing pending → no extra runs
    }
}

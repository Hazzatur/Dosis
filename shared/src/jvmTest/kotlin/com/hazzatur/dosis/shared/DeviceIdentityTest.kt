package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.sync.DeviceIdentity
import com.hazzatur.dosis.shared.sync.DeviceIdentity.Decision
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceIdentityTest {
    @Test fun decisions() {
        assertEquals(Decision.KEEP, DeviceIdentity.decide(null, null, syncStatePresent = true), "unknown fingerprint never wipes")
        assertEquals(Decision.KEEP, DeviceIdentity.decide("a", "a", syncStatePresent = true))
        assertEquals(Decision.CLONE, DeviceIdentity.decide("a", "b", syncStatePresent = false))
        assertEquals(Decision.CLONE, DeviceIdentity.decide(null, "b", syncStatePresent = true), "sync state without our marker")
        assertEquals(Decision.KEEP, DeviceIdentity.decide(null, "b", syncStatePresent = false), "fresh install")
        assertEquals(Decision.KEEP, DeviceIdentity.decide("a", "", syncStatePresent = true))
    }

    @Test fun fingerprintIsSaltedHashNotTheRawId() {
        val raw = "0123456789abcdef0123456789abcdef\n"
        val f = DeviceIdentity.fingerprint("dosis-v1", raw)
        assertEquals(64, f.length)
        assertTrue(raw.trim() !in f)
        assertEquals(f, DeviceIdentity.fingerprint("dosis-v1", raw.trim()))
        assertNotEquals(f, DeviceIdentity.fingerprint("other", raw))
    }

    @Test fun resolveClonesOnceThenKeeps() = runTest {
        var saved: String? = "machine-a"
        var adopted = 0
        val id = DeviceIdentity.resolve(saved, "machine-b", syncStatePresent = true, storedDeviceId = "old",
            adoptAsNewDevice = { old -> assertEquals("old", old); adopted++; "new" }, saveFingerprint = { saved = it })
        assertEquals("new", id)
        assertEquals(1, adopted)
        assertEquals("machine-b", saved)
        val again = DeviceIdentity.resolve(saved, "machine-b", syncStatePresent = true, storedDeviceId = "new",
            adoptAsNewDevice = { adopted++; "newer" }, saveFingerprint = { saved = it })
        assertEquals("new", again)
        assertEquals(1, adopted)
    }

    @Test fun resolveNeverThrows() = runTest {
        val id = DeviceIdentity.resolve("a", "b", true, "old", adoptAsNewDevice = { error("disk full") }, saveFingerprint = { error("x") })
        assertEquals("old", id)
        var saved: String? = null
        val fresh = DeviceIdentity.resolve(null, null, false, "kept", adoptAsNewDevice = { "no" }, saveFingerprint = { saved = it })
        assertEquals("kept", fresh)
        assertNull(saved, "nothing saved when the fingerprint is unknown")
    }
}

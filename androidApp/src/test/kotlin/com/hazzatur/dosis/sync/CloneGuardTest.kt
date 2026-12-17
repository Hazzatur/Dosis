package com.hazzatur.dosis.sync

import com.hazzatur.dosis.sync.CloneGuard.Decision
import org.junit.Test
import kotlin.test.assertEquals

class CloneGuardTest {
    @Test fun decisionTable() {
        // Same install as before: keep, whatever else is there.
        assertEquals(Decision.KEEP, CloneGuard.decide(noBackupMarker = true, transferMarker = true, syncStatePresent = true))
        assertEquals(Decision.KEEP, CloneGuard.decide(true, false, false))
        // Fresh install, or v0.2 → v0.3 upgrade (no markers yet, sync never configured): keep the id.
        assertEquals(Decision.KEEP, CloneGuard.decide(false, false, false))
        // Device-transfer of a v0.3 phone: filesDir marker came along, no_backup marker did not.
        assertEquals(Decision.CLONE, CloneGuard.decide(false, true, false))
        // A tool copied the (transfer-excluded) sync DataStore too.
        assertEquals(Decision.CLONE, CloneGuard.decide(false, false, true))
        assertEquals(Decision.CLONE, CloneGuard.decide(false, true, true))
    }
}

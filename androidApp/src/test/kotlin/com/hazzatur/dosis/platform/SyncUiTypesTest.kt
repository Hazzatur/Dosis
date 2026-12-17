package com.hazzatur.dosis.platform

import com.hazzatur.dosis.sync.SyncPolicy
import com.hazzatur.dosis.sync.SyncState
import com.hazzatur.dosis.sync.SyncStatus
import com.hazzatur.dosis.platform.AndroidSyncUi.Companion.toUi
import org.junit.Test
import kotlin.test.assertEquals

/** :ui's SyncUi types are copies of the Android sync types: same names, same cases, same staleness rule. */
class SyncUiTypesTest {
    @Test fun enumsMatch() {
        assertEquals(SyncState.entries.map { it.name }, SyncUiState.entries.map { it.name })
        assertEquals(SyncPolicy.SwitchWarning.entries.map { it.name }, SyncSwitchWarning.entries.map { it.name })
        SyncState.entries.forEach { assertEquals(it.name, it.toUi().name) }
    }

    @Test fun statusMaps() {
        val s = SyncStatus(SyncState.OK, 1L, 2L, "timeout", "example.org")
        assertEquals(SyncUiStatus(SyncUiState.OK, 1L, 2L, "timeout", "example.org"), s.toUi())
        assertEquals(s.configured, s.toUi().configured)
    }

    @Test fun stalenessRuleMatches() {
        assertEquals(SyncPolicy.STALE_AFTER_MS, SyncUi.STALE_AFTER_MS)
        val now = 10 * SyncPolicy.STALE_AFTER_MS
        for (configured in listOf(true, false)) for (auth in listOf(true, false))
            for (last in listOf(null, now, now - 1, now - SyncPolicy.STALE_AFTER_MS, now - SyncPolicy.STALE_AFTER_MS + 1, now + 5)) {
                assertEquals(
                    SyncPolicy.connectedForReminders(configured, auth, last, now),
                    SyncUi.connectedForReminders(configured, auth, last, now),
                )
            }
    }
}

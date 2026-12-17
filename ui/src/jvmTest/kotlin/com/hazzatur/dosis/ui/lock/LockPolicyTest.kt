package com.hazzatur.dosis.ui.lock

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LockPolicyTest {
    private val t0 = 5_000_000L

    @Test fun lockedOnlyWhenEnabledOnboardedAndNotUnlocked() {
        assertTrue(LockPolicy.isLocked(lockEnabled = true, onboarded = true, unlockedThisSession = false))
        assertFalse(LockPolicy.isLocked(lockEnabled = false, onboarded = true, unlockedThisSession = false))
        assertFalse(LockPolicy.isLocked(lockEnabled = true, onboarded = true, unlockedThisSession = true))
        // The setup wizard is never behind the lock.
        assertFalse(LockPolicy.isLocked(lockEnabled = true, onboarded = false, unlockedThisSession = false))
    }

    @Test fun relockThreshold() {
        assertFalse(LockPolicy.shouldRelock(null, t0))
        assertFalse(LockPolicy.shouldRelock(t0, t0))
        assertFalse(LockPolicy.shouldRelock(t0, t0 + 59_999))
        assertTrue(LockPolicy.shouldRelock(t0, t0 + 60_000))
        assertTrue(LockPolicy.shouldRelock(t0, t0 + 3_600_000))
        assertTrue(LockPolicy.shouldRelock(t0, t0 - 1), "clock going backwards locks")
        assertTrue(LockPolicy.shouldRelock(t0, t0 + 10, relockAfterMs = 0))
    }

    @Test fun coldStartIsLockedUntilUnlocked() {
        val s = LockSession()
        assertFalse(s.unlocked)
        assertFalse(s.onForeground(t0)) // first onStart: nothing to "relock", already locked
        assertFalse(s.unlocked)
        s.onUnlocked()
        assertTrue(s.unlocked)
    }

    @Test fun shortTripAwayStaysUnlocked() {
        val s = LockSession().apply { onUnlocked() }
        s.onBackground(t0, changingConfigurations = false)
        assertFalse(s.onForeground(t0 + 30_000))
        assertTrue(s.unlocked)
    }

    @Test fun minuteAwayRelocksAndReArmsAutoPrompt() {
        val s = LockSession().apply { onUnlocked(); autoPromptDone = true }
        s.onBackground(t0, changingConfigurations = false)
        assertTrue(s.onForeground(t0 + 70_000))
        assertFalse(s.unlocked)
        assertFalse(s.autoPromptDone)
        // A second start without a stop in between does not count the old trip again.
        s.onUnlocked()
        assertFalse(s.onForeground(t0 + 500_000))
        assertTrue(s.unlocked)
    }

    @Test fun rotationIsNotLeaving() {
        val s = LockSession().apply { onUnlocked() }
        s.onBackground(t0, changingConfigurations = true)
        assertFalse(s.onForeground(t0 + 120_000))
        assertTrue(s.unlocked)
    }

    @Test fun ownAuthScreenIsNotLeavingAndFlagDoesNotStick() {
        val s = LockSession().apply { onUnlocked() }
        s.authInProgress = true
        s.pendingPurpose = AuthPurpose.ENABLE
        s.onBackground(t0, changingConfigurations = false) // confirm-credential screen covers MainActivity
        assertFalse(s.onForeground(t0 + 120_000))
        assertFalse(s.authInProgress, "cleared on return so a lost callback can't disable relocking")
        assertEquals(AuthPurpose.ENABLE, s.pendingPurpose, "the result arrives after onStart")
        // Next real trip away relocks normally.
        s.onBackground(t0 + 200_000, changingConfigurations = false)
        assertTrue(s.onForeground(t0 + 300_000))
    }

    @Test fun unlockClearsPending() {
        val s = LockSession()
        s.authInProgress = true
        s.pendingPurpose = AuthPurpose.UNLOCK
        s.onUnlocked()
        assertFalse(s.authInProgress)
        assertNull(s.pendingPurpose)
    }

    @Test fun alarmNamesVsCount() {
        // Unlocked phone: always names, whatever the settings.
        for (names in listOf(true, false)) for (lock in listOf(true, false)) {
            assertTrue(LockPolicy.alarmShowsNames(names, lock, keyguardLocked = false))
        }
        // Over the keyguard: default (names, no app lock) keeps today's behaviour.
        assertTrue(LockPolicy.alarmShowsNames(namesOnLockScreen = true, appLockEnabled = false, keyguardLocked = true))
        assertFalse(LockPolicy.alarmShowsNames(namesOnLockScreen = false, appLockEnabled = false, keyguardLocked = true))
        // App lock on: count only over the keyguard, even with "names" chosen.
        assertFalse(LockPolicy.alarmShowsNames(namesOnLockScreen = true, appLockEnabled = true, keyguardLocked = true))
        assertFalse(LockPolicy.alarmShowsNames(namesOnLockScreen = false, appLockEnabled = true, keyguardLocked = true))
    }
}

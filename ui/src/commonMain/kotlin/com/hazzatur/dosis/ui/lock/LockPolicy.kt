package com.hazzatur.dosis.ui.lock

/**
 * Pure decisions for the app lock and the alarm's lock-screen privacy (no Android types, unit-tested).
 * All times are monotonic milliseconds (SystemClock.elapsedRealtime on the device).
 */
object LockPolicy {
    /** Dosis locks again when it comes back after at least this long out of sight. */
    const val RELOCK_AFTER_MS: Long = 60_000L

    /**
     * Whether MainActivity's content must be replaced by the lock screen. The setup wizard is never gated
     * (a fresh install has the lock off anyway), so the lock can never sit in front of first-run setup.
     */
    fun isLocked(lockEnabled: Boolean, onboarded: Boolean, unlockedThisSession: Boolean): Boolean =
        lockEnabled && onboarded && !unlockedThisSession

    /**
     * Whether a return to the foreground must lock again. A clock that went backwards (cannot happen with
     * elapsedRealtime within one process, but costs nothing) counts as "long enough".
     */
    fun shouldRelock(backgroundedAtMs: Long?, nowMs: Long, relockAfterMs: Long = RELOCK_AFTER_MS): Boolean {
        if (backgroundedAtMs == null) return false
        val away = nowMs - backgroundedAtMs
        return away < 0 || away >= relockAfterMs
    }

    /**
     * Whether the ringing alarm screen may list medicine names. Off the lock screen it always does. Over the
     * lock screen it does only when the user chose "medicine names" and the app lock is off.
     */
    fun alarmShowsNames(namesOnLockScreen: Boolean, appLockEnabled: Boolean, keyguardLocked: Boolean): Boolean =
        !keyguardLocked || (namesOnLockScreen && !appLockEnabled)
}

/** What a pending authentication is for. */
enum class AuthPurpose { UNLOCK, ENABLE }

/**
 * Process-wide lock state machine. Lives as long as the process, so a cold start is always locked and an
 * activity re-creation (rotation, theme change) never is. Not thread-safe: main thread only.
 */
class LockSession(private val relockAfterMs: Long = LockPolicy.RELOCK_AFTER_MS) {
    var unlocked: Boolean = false
        private set

    /** Set while the system prompt (or the confirm-credential screen) is up: its onStop is not "away". */
    var authInProgress: Boolean = false
    var pendingPurpose: AuthPurpose? = null

    /** The lock screen shows the prompt by itself once per lock; the button shows it again. */
    var autoPromptDone: Boolean = false

    private var backgroundedAt: Long? = null

    fun onUnlocked() {
        unlocked = true
        backgroundedAt = null
        authInProgress = false
        pendingPurpose = null
    }

    /** MainActivity.onStop. Configuration changes and our own auth screens don't count as leaving. */
    fun onBackground(nowMs: Long, changingConfigurations: Boolean) {
        if (changingConfigurations || authInProgress) return
        backgroundedAt = nowMs
    }

    /** MainActivity.onStart. Returns true when this return locked the app again. */
    fun onForeground(nowMs: Long): Boolean {
        val at = backgroundedAt
        backgroundedAt = null
        // A callback that never came must not keep "authInProgress" (and so the relock) disabled forever.
        authInProgress = false
        if (unlocked && LockPolicy.shouldRelock(at, nowMs, relockAfterMs)) {
            unlocked = false
            autoPromptDone = false
            return true
        }
        return false
    }
}

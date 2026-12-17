package com.hazzatur.dosis.shared.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.hours

/**
 * Hybrid logical clock for `updatedAt` stamps of user writes (merge rule 9).
 *
 * - [stamp] = max(wall, last + 1): strictly increasing on this device, close to wall time.
 * - [observe] moves `last` forward to a remote stamp, but never further than wall + [MAX_SKEW_MS],
 *   so one device with a wrong clock cannot drag every later write into the far future.
 * - Seeded lazily (first use) from [seed], normally `MAX(updatedAt)` across all tables, so stamps keep
 *   increasing across process restarts without persisting anything.
 *
 * Business times (plannedAt, actualAt, stoppedAt…) never come from here: they stay wall-clock.
 * Call it OUTSIDE database transactions the first time (seeding reads the database).
 */
class HybridClock(
    private val wall: () -> Long,
    private val seed: suspend () -> Long = { 0L },
) {
    private val mutex = Mutex()
    private var last = 0L
    private var seeded = false

    private suspend fun ensureSeeded() {
        if (!seeded) {
            // Not clamped: a row's next local stamp must beat its previous one. A far-future seed is
            // pulled back by the sync engine when a backend rejects it ([clampTo]).
            last = maxOf(last, seed())
            seeded = true
        }
    }

    suspend fun stamp(): Long = mutex.withLock {
        ensureSeeded()
        val s = maxOf(wall(), last + 1)
        last = s
        s
    }

    suspend fun observe(remote: Long) = mutex.withLock {
        ensureSeeded()
        last = maxOf(last, minOf(remote, wall() + MAX_SKEW_MS))
    }

    /** Pull the clock back (after a backend rejected our stamps as `future_timestamp`). */
    suspend fun clampTo(maxMs: Long) = mutex.withLock {
        ensureSeeded()
        if (last > maxMs) last = maxMs
    }

    /** Make sure the seed has been read (cheap after the first call). */
    suspend fun warmUp() = mutex.withLock { ensureSeeded() }

    suspend fun peek(): Long = mutex.withLock { ensureSeeded(); last }

    companion object {
        val MAX_SKEW_MS = 24.hours.inWholeMilliseconds
    }
}

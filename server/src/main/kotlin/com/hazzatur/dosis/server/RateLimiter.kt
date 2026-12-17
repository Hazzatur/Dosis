package com.hazzatur.dosis.server

import java.util.concurrent.ConcurrentHashMap

/**
 * Token bucket per key: [capacity] requests, refilled continuously over [periodMs].
 * Memory is bounded: when more than [maxKeys] keys exist, fully refilled buckets are dropped.
 */
class RateLimiter(
    private val capacity: Int,
    private val periodMs: Long = 60_000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxKeys: Int = 10_000,
) {
    private class Bucket(var tokens: Double, var last: Long)

    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val refillPerMs = capacity.toDouble() / periodMs

    /** Consumes one token; false when the bucket is empty. */
    fun tryAcquire(key: String): Boolean = withBucket(key) { b ->
        if (b.tokens >= 1.0) { b.tokens -= 1.0; true } else false
    }

    /** True when the next [tryAcquire] would fail (does not consume). */
    fun isExhausted(key: String): Boolean {
        val b = buckets[key] ?: return false
        return synchronized(b) { refill(b); b.tokens < 1.0 }
    }

    /** Whole seconds until one token is available again (for Retry-After). */
    fun retryAfterSeconds(key: String): Long {
        val b = buckets[key] ?: return 0
        return synchronized(b) {
            refill(b)
            if (b.tokens >= 1.0) 0 else ((1.0 - b.tokens) / refillPerMs / 1000.0).toLong() + 1
        }
    }

    private inline fun <T> withBucket(key: String, f: (Bucket) -> T): T {
        if (buckets.size > maxKeys) evictIdle()
        val b = buckets.computeIfAbsent(key) { Bucket(capacity.toDouble(), clock()) }
        return synchronized(b) { refill(b); f(b) }
    }

    private fun refill(b: Bucket) {
        val now = clock()
        if (now > b.last) {
            b.tokens = minOf(capacity.toDouble(), b.tokens + (now - b.last) * refillPerMs)
            b.last = now
        }
    }

    private fun evictIdle() {
        buckets.entries.removeIf { (_, b) -> synchronized(b) { refill(b); b.tokens >= capacity } }
    }
}

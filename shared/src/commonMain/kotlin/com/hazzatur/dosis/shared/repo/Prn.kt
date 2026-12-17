package com.hazzatur.dosis.shared.repo

enum class PrnBlock { MIN_INTERVAL, MAX_PER_DAY }

/** A dose actually taken recently (any medication), shown in the PRN guard dialog. */
data class RecentDose(val medicationId: String, val medicationName: String, val strength: String, val takenAt: Long)

/**
 * Result of checking an as-needed dose. The app RECORDS, it doesn't dispense: a block is a warning,
 * the UI offers "Log it anyway".
 */
data class PrnCheck(
    val allowed: Boolean,
    val block: PrnBlock? = null,
    val lastTakenAt: Long? = null,
    val nextAllowedAt: Long? = null,
    val takenLast24h: Int = 0,
    val maxPerDay: Int? = null,
    /** Everything (all medications) taken in the last 24 h, so the user can spot stacking (e.g. two paracetamol products). */
    val recentAll: List<RecentDose> = emptyList(),
    /** The medication's minimum spacing, if it has one (additive field, requested by the UI). */
    val minIntervalMinutes: Int? = null,
)

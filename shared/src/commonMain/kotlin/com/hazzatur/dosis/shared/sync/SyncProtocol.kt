package com.hazzatur.dosis.shared.sync

import kotlinx.serialization.Serializable

/*
 * Wire format v1 (frozen). The server keeps an identical copy in server/.../Protocol.kt;
 * both test suites parse protocol/sync-v1-golden.json to catch drift.
 */

/** One row of any table. [data] is the entity JSON, opaque to the server. */
@Serializable
data class SyncRecord(
    val table: String,
    val id: String,
    /** Hybrid-logical-clock stamp (epoch-ms based). LWW key part 1. */
    val updatedAt: Long,
    /** Device id. LWW key part 2 (tie-breaker). */
    val updatedBy: String,
    val deleted: Boolean = false,
    /** 0 = plain JSON in [data]; reserved for end-to-end encryption later. */
    val enc: Int = 0,
    /** Entity JSON WITHOUT device-local fields (dirty, nextAlertAt, alertCount). */
    val data: String,
)

@Serializable
data class SyncRequest(
    val protocol: Int = 1,
    val deviceId: String,
    /** Opaque cursor returned by the previous response; null = from the beginning. */
    val since: String? = null,
    val changes: List<SyncRecord> = emptyList(),
)

@Serializable
data class SyncResponse(
    val cursor: String? = null,
    val changes: List<SyncRecord> = emptyList(),
    val hasMore: Boolean = false,
    val rejected: List<RejectedRecord> = emptyList(),
    /** Server wall clock (epoch ms), used by clients to detect clock skew. */
    val serverTime: Long,
    /** Changes when the server namespace was wiped; clients must then push everything again. */
    val epoch: String = "",
)

@Serializable
data class RejectedRecord(val table: String, val id: String, val reason: String)

@Serializable
data class ServerInfo(val serverTime: Long, val version: String, val protocol: Int = 1)

object SyncTables {
    const val PRESCRIPTION = "prescription"
    const val MEDICATION = "medication"
    const val DOSE = "dose"
    const val VITAL = "vital"
    const val INSTRUCTION = "instruction"
    const val APPOINTMENT = "appointment"
    /** v0.7 (additive): people. A v0.6 server rejects it as `unknown_table`; a v0.6 client skips it. */
    const val PERSON = "person"
    val ALL = setOf(PRESCRIPTION, MEDICATION, DOSE, VITAL, INSTRUCTION, APPOINTMENT, PERSON)

    /** The tables whose rows carry the person fields (merge rule 6). */
    val PERSON_OWNED = setOf(PRESCRIPTION, MEDICATION, VITAL, INSTRUCTION, APPOINTMENT)
}

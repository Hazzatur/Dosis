package com.hazzatur.dosis.server

import kotlinx.serialization.Serializable

/*
 * Wire format v1 (frozen). This is a COPY of shared/.../sync/SyncProtocol.kt with identical
 * field names, types and defaults. The server must not depend on :shared (it has an Android
 * target), so ProtocolGoldenTest parses protocol/sync-v1-golden.json to catch drift.
 *
 * Any change to the envelope needs a protocol bump: the server ignores unknown keys, so an
 * extra field sent under protocol 1 would be silently dropped.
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
    /**
     * v0.7 (server 0.7.0): the people of a household. Additive: a v0.6 server answers `unknown_table` for it
     * (clients keep the row local and report `rejectedTables`), and a v0.6 client skips it when pulling. Person
     * fields inside other tables' `data` need nothing here: `data` is opaque. See protocol/person-record-golden.json.
     */
    const val PERSON = "person"
    /** Every table this server stores. Anything else is rejected one by one with [RejectReason.UNKNOWN_TABLE]. */
    val ALL = setOf(PRESCRIPTION, MEDICATION, DOSE, VITAL, INSTRUCTION, APPOINTMENT, PERSON)
}

// ---- Server-only DTOs (not part of the frozen client contract) ----

/** Body of every 4xx/5xx answer. [error] is a stable machine code, [message] is for humans. */
@Serializable
data class ErrorResponse(val error: String, val message: String = "")

/** Answer of DELETE /api/v1/data. */
@Serializable
data class DeleteDataResponse(val deleted: Int, val epoch: String)

/** Reasons used in [RejectedRecord.reason]. */
object RejectReason {
    const val FUTURE_TIMESTAMP = "future_timestamp"
    const val UNKNOWN_TABLE = "unknown_table"
    const val INVALID_ID = "invalid_id"
    const val INVALID_STAMP = "invalid_stamp"
    const val DATA_TOO_LARGE = "data_too_large"
}

const val PROTOCOL_VERSION = 1
/** Clients allow "Add person" only from 0.7.0 on (or once a `person` record was accepted). */
const val SERVER_VERSION = "0.8.0"

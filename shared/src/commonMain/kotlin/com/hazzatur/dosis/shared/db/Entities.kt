package com.hazzatur.dosis.shared.db

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * Every table carries the same sync columns:
 *  - updatedAt  epoch ms of last local/remote change (LWW key)
 *  - updatedBy  device id that made the change (LWW tie-breaker)
 *  - deleted    tombstone; rows are never hard-deleted so deletions can sync
 *  - dirty      changed locally since last successful push
 * All timestamps are epoch milliseconds (UTC).
 */

@Serializable
@Entity(tableName = "prescription")
data class PrescriptionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val prescriber: String = "",
    /** ISO date, e.g. 2026-12-11 */
    val issuedOn: String? = null,
    val diagnosis: String = "",
    val notes: String = "",
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * v0.7: whose row this is ([PersonEntity.id]; [PersonEntity.DEFAULT_ID] for everything that existed before).
     * The person fields ([personId], [personAt], [personBy]) merge by their own stamp (personAt, personBy),
     * independently of the row's last-write-wins (plan v0.7 §0.3, merge rule 6). Declared last so v0.6 readers
     * and writers simply don't see them.
     */
    @ColumnInfo(defaultValue = "person-default")
    val personId: String = PersonEntity.DEFAULT_ID,
    /** Stamp of the last person assignment (HLC ms); 0 = never assigned (migrated or synced without the key). */
    @ColumnInfo(defaultValue = "0")
    val personAt: Long = 0,
    /** Device that made the last person assignment ("" with [personAt] 0). */
    @ColumnInfo(defaultValue = "")
    val personBy: String = "",
)

enum class MedForm { TABLET, CAPSULE, SUSPENSION, SYRUP, INHALER, DROPS, INJECTION, CREAM, OTHER }

@Serializable
@Entity(tableName = "medication", indices = [Index("prescriptionId")])
data class MedicationEntity(
    @PrimaryKey val id: String,
    val prescriptionId: String? = null,
    val name: String,
    /** Free text strength, e.g. "75 mg", "600 mg/100 mL". */
    val strength: String = "",
    val form: MedForm = MedForm.TABLET,
    val doseAmount: Double = 1.0,
    /** "tablet", "mL", "puff" … */
    val doseUnit: String = "tablet",
    /** Shown with every reminder: "with food", "rinse mouth after". */
    val instructions: String = "",
    val colorArgb: Long? = null,
    /** JSON-encoded [com.hazzatur.dosis.shared.schedule.ScheduleSpec]. */
    val scheduleJson: String,
    /** Set when the course was stopped early; no doses are planned after it. */
    val stoppedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * v0.7: whose row this is ([PersonEntity.id]; [PersonEntity.DEFAULT_ID] for everything that existed before).
     * The person fields ([personId], [personAt], [personBy], [groupName]) merge by their own stamp (personAt, personBy),
     * independently of the row's last-write-wins (plan v0.7 §0.3, merge rule 6). Declared last so v0.6 readers
     * and writers simply don't see them.
     */
    @ColumnInfo(defaultValue = "person-default")
    val personId: String = PersonEntity.DEFAULT_ID,
    /** Stamp of the last person assignment (HLC ms); 0 = never assigned (migrated or synced without the key). */
    @ColumnInfo(defaultValue = "0")
    val personAt: Long = 0,
    /** Device that made the last person assignment ("" with [personAt] 0). */
    @ColumnInfo(defaultValue = "")
    val personBy: String = "",
    /** Optional free-text group inside the person ("" = none). A person field: merges with [personAt]. */
    @ColumnInfo(defaultValue = "")
    val groupName: String = "",
)

enum class DoseStatus {
    /** Scheduled, not yet acted upon. */
    PLANNED,
    TAKEN,
    SKIPPED,
    /** Back-filled as "not sure". Never auto-assigned. */
    UNKNOWN,
}

@Serializable
@Entity(
    tableName = "dose",
    indices = [
        Index(value = ["medicationId", "plannedAt"], unique = true),
        Index("plannedAt"),
        Index("nextAlertAt"),
    ],
)
data class DoseEntity(
    /** Deterministic: "$medicationId@$plannedAtEpochSeconds" so regeneration and sync never duplicate. */
    @PrimaryKey val id: String,
    val medicationId: String,
    val plannedAt: Long,
    val status: DoseStatus = DoseStatus.PLANNED,
    /** When it was actually taken (or skipped / logged). */
    val actualAt: Long? = null,
    /** When the next reminder for this dose should ring; null = no more reminders. Device-local. */
    val nextAlertAt: Long? = null,
    /** How many times we have alerted for this dose. Device-local. */
    val alertCount: Int = 0,
    val note: String = "",
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * Snapshot of the medication's dose amount when this dose was logged (TAKEN / SKIPPED / UNKNOWN), so
     * editing the medication never rewrites history. Null while PLANNED, and for rows logged before v0.3
     * that had no medication to copy from (then [com.hazzatur.dosis.shared.repo.DoseLogic.amountOf] falls back).
     * Declared last so older readers/writers (v0.2 backups and sync peers) simply don't see it.
     */
    val amount: Double? = null,
    /** Snapshot of the medication's dose unit, set together with [amount]. */
    val amountUnit: String? = null,
) {
    companion object {
        fun idFor(medicationId: String, plannedAtMs: Long) = "$medicationId@${plannedAtMs / 1000}"
    }
}

@Serializable
@Entity(tableName = "vital", indices = [Index("takenAt")])
data class VitalEntity(
    @PrimaryKey val id: String,
    val takenAt: Long,
    val systolic: Int? = null,
    val diastolic: Int? = null,
    val pulse: Int? = null,
    /** Canonical °C, used for charts/comparisons. */
    val temperatureC: Double? = null,
    /** Exactly what the user typed and in which unit ("C"/"F"), so values round-trip unchanged. */
    val temperatureEntered: Double? = null,
    val temperatureUnit: String? = null,
    val spo2: Int? = null,
    val weightKg: Double? = null,
    /** Taken within a few hours after a fever reducer (paracetamol/naproxen…). */
    val afterAntipyretic: Boolean = false,
    val note: String = "",
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * v0.7: whose row this is ([PersonEntity.id]; [PersonEntity.DEFAULT_ID] for everything that existed before).
     * The person fields ([personId], [personAt], [personBy]) merge by their own stamp (personAt, personBy),
     * independently of the row's last-write-wins (plan v0.7 §0.3, merge rule 6). Declared last so v0.6 readers
     * and writers simply don't see them.
     */
    @ColumnInfo(defaultValue = "person-default")
    val personId: String = PersonEntity.DEFAULT_ID,
    /** Stamp of the last person assignment (HLC ms); 0 = never assigned (migrated or synced without the key). */
    @ColumnInfo(defaultValue = "0")
    val personAt: Long = 0,
    /** Device that made the last person assignment ("" with [personAt] 0). */
    @ColumnInfo(defaultValue = "")
    val personBy: String = "",
)

enum class InstructionKind { ISOLATION, DIET, QUESTION, GENERAL }

@Serializable
@Entity(tableName = "instruction", indices = [Index("prescriptionId")])
data class InstructionEntity(
    @PrimaryKey val id: String,
    val prescriptionId: String? = null,
    val kind: InstructionKind,
    val text: String,
    val startDate: String? = null,
    val endDate: String? = null,
    /** For QUESTION: answered / dismissed. */
    val done: Boolean = false,
    @ColumnInfo(defaultValue = "")
    val answer: String = "",
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * v0.7: whose row this is ([PersonEntity.id]; [PersonEntity.DEFAULT_ID] for everything that existed before).
     * The person fields ([personId], [personAt], [personBy]) merge by their own stamp (personAt, personBy),
     * independently of the row's last-write-wins (plan v0.7 §0.3, merge rule 6). Declared last so v0.6 readers
     * and writers simply don't see them.
     */
    @ColumnInfo(defaultValue = "person-default")
    val personId: String = PersonEntity.DEFAULT_ID,
    /** Stamp of the last person assignment (HLC ms); 0 = never assigned (migrated or synced without the key). */
    @ColumnInfo(defaultValue = "0")
    val personAt: Long = 0,
    /** Device that made the last person assignment ("" with [personAt] 0). */
    @ColumnInfo(defaultValue = "")
    val personBy: String = "",
)

@Serializable
@Entity(tableName = "appointment", indices = [Index("date")])
data class AppointmentEntity(
    @PrimaryKey val id: String,
    val prescriptionId: String? = null,
    val title: String,
    /** ISO date */
    val date: String,
    /** ISO local time or null for all-day */
    val time: String? = null,
    val location: String = "",
    val notes: String = "",
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
    /**
     * v0.7: whose row this is ([PersonEntity.id]; [PersonEntity.DEFAULT_ID] for everything that existed before).
     * The person fields ([personId], [personAt], [personBy]) merge by their own stamp (personAt, personBy),
     * independently of the row's last-write-wins (plan v0.7 §0.3, merge rule 6). Declared last so v0.6 readers
     * and writers simply don't see them.
     */
    @ColumnInfo(defaultValue = "person-default")
    val personId: String = PersonEntity.DEFAULT_ID,
    /** Stamp of the last person assignment (HLC ms); 0 = never assigned (migrated or synced without the key). */
    @ColumnInfo(defaultValue = "0")
    val personAt: Long = 0,
    /** Device that made the last person assignment ("" with [personAt] 0). */
    @ColumnInfo(defaultValue = "")
    val personBy: String = "",
)

/**
 * v0.7: a person whose medicines, vitals and care plan the app tracks. Synced like any table (plain LWW, plan
 * §4.5); a delete is a tombstone that KEEPS [name]/[label], so rows that still point at it can show who they were.
 * [DEFAULT_ID] is fixed on every device (everything from before v0.7 belongs to it, so separate upgrades converge);
 * its migrated row is blank with stamp 0 (never pushed until renamed; any stamp beats it).
 */
@Serializable
@Entity(tableName = "person")
data class PersonEntity(
    @PrimaryKey val id: String,
    /** Full name ("" only for the not-yet-named default person: shown as the numbered fallback). */
    val name: String = "",
    /** Short tag shown on every dose surface (≤ 12 chars, e.g. a first name or an initial). */
    val label: String = "",
    val colorArgb: Long? = null,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long,
    val updatedBy: String,
    val deleted: Boolean = false,
    val dirty: Boolean = true,
) {
    companion object {
        /** The person every pre-v0.7 row belongs to. Same id on every device. */
        const val DEFAULT_ID = "person-default"

        /** The default person as the migration writes it (blank, stamp 0, clean). */
        val DEFAULT = PersonEntity(id = DEFAULT_ID, updatedAt = 0, updatedBy = "", dirty = false)
    }
}

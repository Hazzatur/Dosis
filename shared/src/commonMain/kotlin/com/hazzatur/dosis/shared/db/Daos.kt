package com.hazzatur.dosis.shared.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MedicationDao {
    @Upsert suspend fun upsert(vararg m: MedicationEntity)

    @Query("SELECT * FROM medication WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<MedicationEntity>>

    @Query("SELECT * FROM medication WHERE deleted = 0")
    suspend fun all(): List<MedicationEntity>

    @Query("SELECT * FROM medication WHERE id = :id")
    suspend fun byId(id: String): MedicationEntity?

    @Query("SELECT * FROM medication WHERE id = :id")
    fun observe(id: String): Flow<MedicationEntity?>

    /** Every medication including tombstones (backups must carry deletions). */
    @Query("SELECT * FROM medication")
    suspend fun everything(): List<MedicationEntity>

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM medication WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<MedicationEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE medication SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE medication SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE medication SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM medication")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM medication WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

@Dao
interface DoseDao {
    @Upsert suspend fun upsert(vararg d: DoseEntity)
    @Upsert suspend fun upsertAll(d: List<DoseEntity>)

    /** Insert generated doses without touching existing rows (keeps TAKEN/SKIPPED history). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(d: List<DoseEntity>)

    @Query("SELECT * FROM dose WHERE id = :id")
    suspend fun byId(id: String): DoseEntity?

    @Query("SELECT * FROM dose WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND plannedAt >= :from AND plannedAt < :to ORDER BY plannedAt")
    fun observeRange(from: Long, to: Long): Flow<List<DoseEntity>>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND plannedAt >= :from AND plannedAt < :to ORDER BY plannedAt")
    suspend fun range(from: Long, to: Long): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND medicationId = :medId ORDER BY plannedAt")
    suspend fun forMedication(medId: String): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND medicationId = :medId ORDER BY plannedAt")
    fun observeForMedication(medId: String): Flow<List<DoseEntity>>

    /** Earliest pending reminder time, for the single alarm. */
    @Query("SELECT MIN(nextAlertAt) FROM dose WHERE deleted = 0 AND status = 'PLANNED' AND nextAlertAt IS NOT NULL")
    suspend fun nextAlertAt(): Long?

    /**
     * A dose that is not due yet must have its first reminder at its planned time. Repairs doses that were
     * alerted or written off while the clock ran ahead (wrong time at boot, manual change) and then went back.
     * Device-local bookkeeping only: never touches updatedAt/updatedBy/dirty.
     */
    @Query("UPDATE dose SET nextAlertAt = plannedAt, alertCount = 0 WHERE deleted = 0 AND status = 'PLANNED' AND plannedAt > :now AND (nextAlertAt IS NULL OR nextAlertAt != plannedAt OR alertCount != 0)")
    suspend fun rearmFuture(now: Long): Int

    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'PLANNED' AND nextAlertAt IS NOT NULL AND nextAlertAt <= :upTo ORDER BY plannedAt")
    suspend fun dueAlerts(upTo: Long): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'PLANNED' AND plannedAt = :plannedAt")
    suspend fun pendingInSlot(plannedAt: Long): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'PLANNED' AND plannedAt < :before ORDER BY plannedAt")
    fun observePendingBefore(before: Long): Flow<List<DoseEntity>>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'PLANNED' AND plannedAt >= :from ORDER BY plannedAt LIMIT :limit")
    suspend fun upcoming(from: Long, limit: Int): List<DoseEntity>

    @Query("SELECT MIN(plannedAt) FROM dose WHERE deleted = 0")
    suspend fun firstPlanned(): Long?

    @Query("SELECT MAX(plannedAt) FROM dose WHERE deleted = 0")
    suspend fun lastPlanned(): Long?

    @Query("SELECT * FROM dose")
    suspend fun everything(): List<DoseEntity>

    /** Plain insert (ABORT on conflict). Used for as-needed doses: never upsert, or a unique-index clash would drop the row silently. */
    @Insert
    suspend fun insert(d: DoseEntity)

    /** Every row of a medication, tombstones included (reconciliation revives them). */
    @Query("SELECT * FROM dose WHERE medicationId = :medId ORDER BY plannedAt")
    suspend fun allForMedication(medId: String): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE medicationId = :medId AND plannedAt = :plannedAt")
    suspend fun inSlot(medId: String, plannedAt: Long): List<DoseEntity>

    /** TAKEN doses whose taken time (actualAt, else plannedAt) is in (from, to]. */
    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'TAKEN' AND COALESCE(actualAt, plannedAt) > :from AND COALESCE(actualAt, plannedAt) <= :to ORDER BY COALESCE(actualAt, plannedAt)")
    suspend fun takenBetween(from: Long, to: Long): List<DoseEntity>

    @Query("SELECT * FROM dose WHERE deleted = 0 AND status = 'TAKEN' AND medicationId = :medId ORDER BY COALESCE(actualAt, plannedAt)")
    suspend fun takenForMedication(medId: String): List<DoseEntity>

    /**
     * One-time adoption of v0.1 rows: PLANNED rows with a real stamp that were never pushed become
     * generated rows (updatedAt = 0, updatedBy = "", clean). Only called while the database has never synced.
     */
    @Query("UPDATE dose SET updatedAt = 0, updatedBy = '', dirty = 0 WHERE status = 'PLANNED' AND dirty = 1 AND updatedAt > 0")
    suspend fun adoptLegacyPlanned(): Int

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM dose WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<DoseEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE dose SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE dose SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE dose SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM dose")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM dose WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

@Dao
interface VitalDao {
    @Upsert suspend fun upsert(vararg v: VitalEntity)

    @Query("SELECT * FROM vital WHERE deleted = 0 ORDER BY takenAt DESC")
    fun observeAll(): Flow<List<VitalEntity>>

    @Query("SELECT * FROM vital WHERE deleted = 0 AND takenAt >= :from AND takenAt < :to ORDER BY takenAt")
    fun observeRange(from: Long, to: Long): Flow<List<VitalEntity>>

    @Query("SELECT * FROM vital WHERE id = :id")
    suspend fun byId(id: String): VitalEntity?

    @Query("SELECT * FROM vital")
    suspend fun everything(): List<VitalEntity>

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM vital WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<VitalEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE vital SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE vital SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE vital SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM vital")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM vital WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

@Dao
interface PrescriptionDao {
    @Upsert suspend fun upsert(vararg p: PrescriptionEntity)

    @Query("SELECT * FROM prescription WHERE deleted = 0 ORDER BY issuedOn DESC")
    fun observeAll(): Flow<List<PrescriptionEntity>>

    @Query("SELECT * FROM prescription WHERE id = :id")
    suspend fun byId(id: String): PrescriptionEntity?

    @Query("SELECT * FROM prescription")
    suspend fun everything(): List<PrescriptionEntity>

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM prescription WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<PrescriptionEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE prescription SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE prescription SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE prescription SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM prescription")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM prescription WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

@Dao
interface InstructionDao {
    @Upsert suspend fun upsert(vararg i: InstructionEntity)

    @Query("SELECT * FROM instruction WHERE deleted = 0 ORDER BY kind, startDate")
    fun observeAll(): Flow<List<InstructionEntity>>

    @Query("SELECT * FROM instruction WHERE id = :id")
    suspend fun byId(id: String): InstructionEntity?

    @Query("SELECT * FROM instruction")
    suspend fun everything(): List<InstructionEntity>

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM instruction WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<InstructionEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE instruction SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE instruction SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE instruction SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM instruction")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM instruction WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

@Dao
interface AppointmentDao {
    @Upsert suspend fun upsert(vararg a: AppointmentEntity)

    @Query("SELECT * FROM appointment WHERE deleted = 0 ORDER BY date, time")
    fun observeAll(): Flow<List<AppointmentEntity>>

    @Query("SELECT * FROM appointment WHERE id = :id")
    suspend fun byId(id: String): AppointmentEntity?

    @Query("SELECT * FROM appointment")
    suspend fun everything(): List<AppointmentEntity>

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM appointment WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<AppointmentEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE appointment SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE appointment SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE appointment SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM appointment")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. */
    @Query("SELECT EXISTS(SELECT 1 FROM appointment WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int

}

/** v0.7 people. Reads go through `DosisRepository.people()`, which always includes the default person. */
@Dao
interface PersonDao {
    @Upsert suspend fun upsert(vararg p: PersonEntity)

    @Query("SELECT * FROM person WHERE deleted = 0 ORDER BY sortOrder, createdAt, id")
    fun observeAll(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM person WHERE deleted = 0 ORDER BY sortOrder, createdAt, id")
    suspend fun all(): List<PersonEntity>

    @Query("SELECT * FROM person WHERE id = :id")
    suspend fun byId(id: String): PersonEntity?

    /** Every person including tombstones (backups, labels of removed people). */
    @Query("SELECT * FROM person ORDER BY sortOrder, createdAt, id")
    suspend fun everything(): List<PersonEntity>

    @Query("SELECT * FROM person ORDER BY sortOrder, createdAt, id")
    fun observeEverything(): Flow<List<PersonEntity>>

    /** Insert the default person if it's missing (never overwrites). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(p: PersonEntity)

    // ---- sync bookkeeping (see com.hazzatur.dosis.shared.sync.MergeRules) ----
    @Query("SELECT * FROM person WHERE dirty = 1 AND updatedAt > 0 ORDER BY updatedAt LIMIT :limit")
    suspend fun dirty(limit: Int): List<PersonEntity>

    /** Race-safe: only clears the flag if the row still carries the pushed stamp. */
    @Query("UPDATE person SET dirty = 0 WHERE id = :id AND updatedAt = :updatedAt AND updatedBy = :updatedBy")
    suspend fun markPushed(id: String, updatedAt: Long, updatedBy: String): Int

    @Query("UPDATE person SET dirty = 1 WHERE updatedAt > 0")
    suspend fun markAllDirty(): Int

    @Query("UPDATE person SET updatedAt = :newAt WHERE id = :id AND updatedAt = :oldAt AND updatedBy = :updatedBy")
    suspend fun restamp(id: String, oldAt: Long, updatedBy: String, newAt: Long): Int

    @Query("SELECT MAX(updatedAt) FROM person")
    suspend fun maxUpdatedAt(): Long?

    /** 1 if any row has been exchanged with a sync backend (clean with a real stamp) or came from another device. The migrated default row (0, '', clean) never counts. */
    @Query("SELECT EXISTS(SELECT 1 FROM person WHERE (dirty = 0 AND updatedAt > 0) OR (updatedBy != '' AND updatedBy != :deviceId))")
    suspend fun anySynced(deviceId: String): Int
}

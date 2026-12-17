package com.hazzatur.dosis.ui.settings

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.RestoreCheck

/** Whether "Replace all data…" (restore preview) may run now. */
enum class ReplaceMode {
    ALLOWED,

    /** Allowed with a warning: this data was synced before, so reconnecting merges the server's data back. */
    ALLOWED_SYNCED_BEFORE,

    /** Sync is on: the server would bring back what the replace removes. */
    BLOCKED_SYNC,

    /** An alarm is ringing: it must be handled first (a replace recalculates every reminder). */
    BLOCKED_RINGING,
}

/** Pure rules and parsing for restoring a backup (common code, unit-tested on the JVM). */
object RestoreMode {
    fun replace(syncConnected: Boolean, touchedServer: Boolean, ringing: Boolean): ReplaceMode = when {
        ringing -> ReplaceMode.BLOCKED_RINGING
        syncConnected -> ReplaceMode.BLOCKED_SYNC
        touchedServer -> ReplaceMode.ALLOWED_SYNCED_BEFORE
        else -> ReplaceMode.ALLOWED
    }

    val ReplaceMode.allowed: Boolean get() = this == ReplaceMode.ALLOWED || this == ReplaceMode.ALLOWED_SYNCED_BEFORE

    /** What a restore preview counts. */
    data class Counts(val meds: Int, val loggedDoses: Int, val readings: Int)

    fun counts(b: Backup) = Counts(
        meds = b.medications.count { !it.deleted },
        loggedDoses = b.doses.count { !it.deleted && it.status != DoseStatus.PLANNED },
        readings = b.vitals.count { !it.deleted },
    )

    /**
     * A file the user picked, already read: decoded (a leading byte order mark is fine, as in v0.4's
     * AutoBackup.decode) and checked.
     */
    fun parse(bytes: ByteArray): PendingRestore {
        val b = try { Backup.decode(bytes.decodeToString().removePrefix(CsvExport.BOM)) } catch (e: Exception) { throw NotABackup() }
        return pendingFrom(b)
    }

    fun pendingFrom(b: Backup): PendingRestore {
        if (b.format != "dosis.backup") throw NotABackup()
        if (b.version > com.hazzatur.dosis.shared.importer.Backup.MAX_VERSION) throw NewerBackup()
        val liveMeds = b.medications.filter { !it.deleted }
        return PendingRestore(
            backup = b,
            medNames = liveMeds.map { m -> if (m.strength.isBlank()) m.name else "${m.name} ${m.strength}" }.distinct().sorted(),
            counts = counts(b),
        )
    }
}

/**
 * v0.7 person rules of a merge restore (plan §3; the repository's checkRestore decides, this says what the dialog
 * shows). Pure.
 */
object RestorePeople {
    /** What the collision guard found. */
    sealed interface Collision {
        data object None : Collision
        /** v1: the backup's rows already belong to this one person here: `restore_collision` + `restore_into`. */
        data class Into(val owner: String) : Collision
        /** v2, or 2+ owners: `restore_collision_mixed` (only "Replace all data…" or cancel). */
        data object Mixed : Collision
    }

    fun collision(check: RestoreCheck?): Collision = when {
        check == null || !check.refused -> Collision.None
        check.version < 2 && check.collisionOwners.size == 1 -> Collision.Into(check.collisionOwners.first())
        else -> Collision.Mixed
    }

    /** A v1 backup says nothing about people: with 2+ people the user picks whose it is (`restore_whose_*`). */
    fun asksWhose(b: Backup, people: Int): Boolean = b.version < 2 && people > 1

    /** Whether Merge may run: a v1 file needs its person; the guard must have passed. */
    fun canMerge(b: Backup, v1Target: String?, check: RestoreCheck?): Boolean =
        (b.version >= 2 || v1Target != null) && check != null && !check.refused

    /** Whether "Replace all data…" may open: a v1 file needs its person (every row goes to it). */
    fun canReplace(b: Backup, v1Target: String?): Boolean = b.version >= 2 || v1Target != null

    /**
     * The person a v1 safety copy goes back to when "Undo last restore" replaces with it: the only person here, else the
     * default person (the confirm lists who loses data, `replace_removes_person`).
     */
    fun undoTarget(visible: List<PersonEntity>): String = visible.singleOrNull()?.id ?: PersonEntity.DEFAULT_ID
}

/** A parsed backup waiting for the user's confirmation. */
class PendingRestore(
    val backup: Backup,
    val medNames: List<String>,
    val counts: RestoreMode.Counts,
)

class BackupTooLarge : Exception()
class NotABackup : Exception()
class NewerBackup : Exception()

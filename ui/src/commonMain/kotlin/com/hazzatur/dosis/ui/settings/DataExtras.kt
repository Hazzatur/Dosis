package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.FileTooLarge
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.LocalSettingsSlots
import com.hazzatur.dosis.platform.SafetyCopy
import com.hazzatur.dosis.platform.SafetyUndoTarget
import com.hazzatur.dosis.platform.SaveTarget
import com.hazzatur.dosis.platform.rememberOpenFile
import com.hazzatur.dosis.platform.rememberSaveFile
import com.hazzatur.dosis.shared.importer.Backup
import com.hazzatur.dosis.shared.importer.CsvExport
import com.hazzatur.dosis.shared.importer.ReplaceRestore
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.repo.RestoreCheck
import com.hazzatur.dosis.shared.repo.RestoreCollisionException
import com.hazzatur.dosis.ui.report.ChoosePerson
import com.hazzatur.dosis.ui.report.PersonChoice
import com.hazzatur.dosis.ui.report.numberedPerson
import com.hazzatur.dosis.ui.report.rememberPeople
import com.hazzatur.dosis.ui.res.csv_whose
import com.hazzatur.dosis.ui.res.pinned_v06_copy
import com.hazzatur.dosis.ui.res.replace_removes_person
import com.hazzatur.dosis.ui.res.restore_collision
import com.hazzatur.dosis.ui.res.restore_collision_mixed
import com.hazzatur.dosis.ui.res.restore_into
import com.hazzatur.dosis.ui.res.restore_new_people
import com.hazzatur.dosis.ui.res.restore_whose_body
import com.hazzatur.dosis.ui.res.restore_whose_title
import com.hazzatur.dosis.ui.common.announceChanges
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.backup_pre_restore_failed
import com.hazzatur.dosis.ui.res.backup_restore_done_safety
import com.hazzatur.dosis.ui.res.backup_safety_note
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.copies_empty
import com.hazzatur.dosis.ui.res.copies_help
import com.hazzatur.dosis.ui.res.copies_hide
import com.hazzatur.dosis.ui.res.copies_show
import com.hazzatur.dosis.ui.res.copy_reason_other
import com.hazzatur.dosis.ui.res.copy_reason_pre_replace
import com.hazzatur.dosis.ui.res.copy_reason_pre_restore
import com.hazzatur.dosis.ui.res.copy_reason_pre_sync
import com.hazzatur.dosis.ui.res.copy_reason_pre_undo
import com.hazzatur.dosis.ui.res.copy_restore
import com.hazzatur.dosis.ui.res.csv_failed
import com.hazzatur.dosis.ui.res.csv_saved
import com.hazzatur.dosis.ui.res.csv_warning_body
import com.hazzatur.dosis.ui.res.csv_warning_continue
import com.hazzatur.dosis.ui.res.csv_warning_title
import com.hazzatur.dosis.ui.res.data_working
import com.hazzatur.dosis.ui.res.export_doses_csv
import com.hazzatur.dosis.ui.res.export_vitals_csv
import com.hazzatur.dosis.ui.res.replace_blocked_ringing
import com.hazzatur.dosis.ui.res.replace_blocked_sync
import com.hazzatur.dosis.ui.res.replace_body
import com.hazzatur.dosis.ui.res.replace_confirm
import com.hazzatur.dosis.ui.res.replace_confirm_title
import com.hazzatur.dosis.ui.res.replace_counts
import com.hazzatur.dosis.ui.res.replace_done
import com.hazzatur.dosis.ui.res.replace_failed
import com.hazzatur.dosis.ui.res.replace_no_meds
import com.hazzatur.dosis.ui.res.replace_open
import com.hazzatur.dosis.ui.res.replace_pre_failed
import com.hazzatur.dosis.ui.res.replace_stops_label
import com.hazzatur.dosis.ui.res.replace_synced_warning
import com.hazzatur.dosis.ui.res.restore_backup
import com.hazzatur.dosis.ui.res.restore_backup_from
import com.hazzatur.dosis.ui.res.restore_confirm_title
import com.hazzatur.dosis.ui.res.restore_count_doses
import com.hazzatur.dosis.ui.res.restore_count_meds
import com.hazzatur.dosis.ui.res.restore_count_readings
import com.hazzatur.dosis.ui.res.restore_error_newer
import com.hazzatur.dosis.ui.res.restore_error_not_backup
import com.hazzatur.dosis.ui.res.restore_error_read
import com.hazzatur.dosis.ui.res.restore_error_too_large
import com.hazzatur.dosis.ui.res.restore_explain
import com.hazzatur.dosis.ui.res.restore_failed
import com.hazzatur.dosis.ui.res.restore_med_names_label
import com.hazzatur.dosis.ui.res.restore_merge
import com.hazzatur.dosis.ui.res.restore_old_warning
import com.hazzatur.dosis.ui.res.restore_result_applied
import com.hazzatur.dosis.ui.res.restore_result_kept
import com.hazzatur.dosis.ui.res.restore_result_reminders
import com.hazzatur.dosis.ui.res.restore_result_skipped
import com.hazzatur.dosis.ui.res.undo_confirm_body
import com.hazzatur.dosis.ui.res.undo_confirm_title
import com.hazzatur.dosis.ui.res.undo_done
import com.hazzatur.dosis.ui.res.undo_failed
import com.hazzatur.dosis.ui.res.undo_missing
import com.hazzatur.dosis.ui.res.undo_pre_failed
import com.hazzatur.dosis.ui.res.undo_read_failed
import com.hazzatur.dosis.ui.res.undo_restore
import com.hazzatur.dosis.ui.res.undo_restore_button
import com.hazzatur.dosis.ui.res.undo_restore_row
import com.hazzatur.dosis.ui.res.undo_unavailable_sync
import com.hazzatur.dosis.ui.res.undo_unavailable_synced
import com.hazzatur.dosis.ui.settings.RestoreMode.allowed
import com.hazzatur.dosis.ui.text.isoMinute
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.todayIn
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

private const val MAX_BACKUP_BYTES = 50L * 1024 * 1024
private const val DAY_MS = 86_400_000L
private const val OLD_BACKUP_DAYS = 2

internal enum class CsvKind { DOSES, VITALS }

private sealed interface Status {
    data object Idle : Status
    data object Working : Status
    /** [offerUndo]: show an "Undo restore" button under the message (right after a restore). */
    data class Message(val text: String, val error: Boolean = false, val offerUndo: Boolean = false) : Status
}

/**
 * "Undo last restore" waiting for the user's confirmation: the pre-restore copy, already read and checked.
 * [syncedBefore]: only possible when undoing a "Replace all data" (see startUndo); the dialog then warns.
 */
private class PendingUndo(
    val target: SafetyUndoTarget,
    val backup: Backup,
    val syncedBefore: Boolean = false,
    /** v1 copy: the person its rows go back to (v0.7). */
    val personForV1: String = PersonEntity.DEFAULT_ID,
    /** Names of the people who would lose all their data (`replace_removes_person`). */
    val removes: List<String> = emptyList(),
)

/** "Replace all data" waiting for the second confirm: counts now and after, medicines whose reminders stop. */
private class PendingReplace(
    val restore: PendingRestore,
    val now: RestoreMode.Counts,
    val remindersStop: List<String>,
    val syncedBefore: Boolean,
    /** v1 file: the person every row goes to (v0.7, plan §3). */
    val personForV1: String = PersonEntity.DEFAULT_ID,
    /** Names of the people who would lose all their data (`replace_removes_person`, RT copy 6). */
    val removes: List<String> = emptyList(),
)

/**
 * One person's CSV (DECIDED 4, RT H4): [all] is every row; only [personId]'s doses (of their medicines) or readings
 * are written, nothing in the future. [person] = their NAME for the last `person` column (2+ people), null = v0.6
 * columns. @return the text (UTF-8 BOM first) and its row count.
 */
internal fun personCsv(kind: CsvKind, all: Backup, personId: String, person: String?, nowMs: Long, iso: (Long) -> String): Pair<String, Int> {
    val b = all.forPerson(personId)
    return when (kind) {
        CsvKind.DOSES -> {
            val doses = b.doses.filter { !it.deleted && it.plannedAt <= nowMs }
            CsvExport.doses(doses, b.medications.associateBy { it.id }, iso, bom = true, person = person) to doses.size
        }
        CsvKind.VITALS -> {
            val vitals = b.vitals.filter { !it.deleted && it.takenAt <= nowMs }
            CsvExport.vitals(vitals, iso, bom = true, person = person) to vitals.size
        }
    }
}

/** Sync counts as on when it is connected; a failed check counts as on (v0.4: getOrDefault(true)). No sync: off. */
private suspend fun AppServices.syncConnected(): Boolean =
    sync?.let { s -> runCatching { s.isConnected() }.getOrDefault(true) } ?: false

/**
 * Restore from a JSON backup (merge; or "Replace all data", behind a second confirm), undo the last restore,
 * safety copies, and CSV exports of dose history and vitals. Sits under "Export backup" in Settings > Data.
 */
@Composable
fun DataExtras() {
    val services = LocalServices.current
    val copiesStore = services.safetyCopies
    // Text for messages built in handlers/coroutines: the composition's resource environment (follows the app
    // language, like v0.4's LocalResources).
    val env = rememberResourceEnvironment()
    val dt = dateTimeText
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Status>(Status.Idle) }
    var pending by remember { mutableStateOf<PendingRestore?>(null) }
    var csvWarning by remember { mutableStateOf<CsvKind?>(null) }
    var pendingUndo by remember { mutableStateOf<PendingUndo?>(null) }
    var pendingReplace by remember { mutableStateOf<PendingReplace?>(null) }
    // Replace availability for the open restore preview (null while it is being checked).
    var replaceMode by remember { mutableStateOf<ReplaceMode?>(null) }
    val ringing by services.reminders.ringing.collectAsState()
    // Safety copies and the undo target, re-read after every restore / undo.
    var refresh by remember { mutableIntStateOf(0) }
    var undoTarget by remember { mutableStateOf<SafetyUndoTarget?>(null) }
    var copies by remember { mutableStateOf<List<SafetyCopy>>(emptyList()) }
    var showCopies by remember { mutableStateOf(false) }
    var syncConnected by remember { mutableStateOf(false) }
    // v0.7 people (plan §3): a v1 restore asks whose data it is, the CSV asks whose data to export (2+ people, no
    // preselection, RT H5); with one person both go to that person without asking, as in v0.6.
    val people = rememberPeople()
    val numbered = numberedPerson()
    val everyone = people?.everyone.orEmpty()
    val choices = remember(people) { people?.let { PersonChoice.choices(it.visible, it.everyone) }.orEmpty() }
    val several = choices.size > 1
    var restoreFor by remember { mutableStateOf<String?>(null) }
    val v1Target = PersonChoice.bulk(choices, restoreFor)
    var restoreCheck by remember { mutableStateOf<RestoreCheck?>(null) }
    var csvFor by remember { mutableStateOf<String?>(null) }
    // The person chosen in the CSV dialog, kept for the file picker's callback.
    var csvPerson by remember { mutableStateOf<String?>(null) }
    fun nameOf(id: String) = PersonChoice.name(id, everyone, numbered)
    // Connecting sync saves a safety copy first ("before the first sync"): re-read when the sync status changes too.
    val syncStatus = services.sync?.status?.collectAsState()?.value
    LaunchedEffect(refresh, syncStatus?.configured, syncStatus?.lastSuccessAt) {
        syncConnected = services.syncConnected()
        undoTarget = runCatching { copiesStore.undoTarget() }.getOrNull()
        copies = runCatching { copiesStore.list() }.getOrDefault(emptyList())
    }
    val busy = status == Status.Working
    fun formatDateTime(ms: Long): String = dt.dateTimeMedium(ms)
    fun nowMs(): Long = services.clock.now().toEpochMilliseconds()
    suspend fun text(res: StringResource, vararg args: Any): String = getString(env, res, *args)

    /** Re-reads sync and the ringing alarm: called when the preview opens, on tap and right before replacing. */
    suspend fun replaceModeFor(b: Backup): ReplaceMode = RestoreMode.replace(
        syncConnected = services.syncConnected(),
        touchedServer = runCatching { ReplaceRestore.touchedServer(services.db, b) }.getOrDefault(true),
        ringing = services.reminders.ringing.value,
    )
    LaunchedEffect(pending, ringing) {
        replaceMode = null
        pending?.let { p -> replaceMode = replaceModeFor(p.backup) }
    }
    // The collision guard and the v2 person mapping (plan §3), re-run when the v1 person changes. Never writes.
    LaunchedEffect(pending, v1Target) {
        restoreCheck = null
        val p = pending ?: return@LaunchedEffect
        if (p.backup.version < 2 && v1Target == null) return@LaunchedEffect
        restoreCheck = runCatching { services.repo.checkRestore(p.backup, v1Target ?: PersonEntity.DEFAULT_ID) }.getOrNull()
    }

    /** The collision refusal in words (RT copy 6b, UX `restore_collision`); never the ids. */
    suspend fun collisionText(owners: Set<String>, v1: Boolean): String =
        if (v1 && owners.size == 1) text(Res.string.restore_collision, nameOf(owners.first())) else text(Res.string.restore_collision_mixed)

    suspend fun restoreReadError(e: Throwable): String = text(
        when (e) {
            is BackupTooLarge, is FileTooLarge -> Res.string.restore_error_too_large
            is NotABackup -> Res.string.restore_error_not_backup
            is NewerBackup -> Res.string.restore_error_newer
            else -> Res.string.restore_error_read
        },
    )

    // ---- Restore ----
    val restorePicker = rememberOpenFile(listOf("application/json", "text/plain", "*/*")) { file ->
        if (file == null) return@rememberOpenFile
        status = Status.Working
        scope.launch {
            // Reads the file (size-limited) and validates it before anything is asked or written.
            val parsed = runCatching {
                val bytes = file.read(MAX_BACKUP_BYTES)
                withContext(Dispatchers.Default) { RestoreMode.parse(bytes) }
            }
            parsed.onSuccess { b ->
                restoreFor = null
                pending = b
                status = Status.Idle
            }.onFailure { e ->
                status = Status.Message(restoreReadError(e), error = true)
            }
        }
    }

    fun doRestore(p: PendingRestore, target: String?) {
        pending = null
        status = Status.Working
        scope.launch {
            val forNew = target ?: PersonEntity.DEFAULT_ID
            val v1 = p.backup.version < 2
            // The guard again (data may have changed since the dialog opened): refused = nothing written, no copy.
            val check = runCatching { services.repo.checkRestore(p.backup, forNew) }.getOrNull()
            if (check != null && check.refused) {
                status = Status.Message(collisionText(check.collisionOwners, v1), error = true)
                return@launch
            }
            // Safety copy first; without it, nothing is restored.
            val safety = copiesStore.write(REASON_PRE_RESTORE)
            if (safety == null) {
                status = Status.Message(text(Res.string.backup_pre_restore_failed), error = true)
                return@launch
            }
            val result = runCatching {
                val report = services.repo.restoreBackup(p.backup, forNew)
                services.reminders.reconcile()
                report
            }
            // Even a restore that failed half-way can be undone from the copy.
            runCatching { copiesStore.markRestored(safety) }
            refresh++
            // People this restore brought were added here, not "on another device" (no DECIDED 9 notice for them).
            if (result.isSuccess) runCatching { services.settings.addKnownPeople(p.backup.people.mapTo(HashSet()) { it.id }) }
            result.onSuccess { r ->
                val msg = listOf(
                    getPluralString(env, Res.plurals.restore_result_applied, r.applied, r.applied),
                    getPluralString(env, Res.plurals.restore_result_kept, r.keptLocal, r.keptLocal),
                    getPluralString(env, Res.plurals.restore_result_skipped, r.skipped, r.skipped),
                ).joinToString(" · ") + "\n" + text(Res.string.restore_result_reminders) +
                    "\n" + text(Res.string.backup_restore_done_safety)
                status = Status.Message(msg, offerUndo = true)
            }.onFailure { e ->
                // Message only; never the payload (it may contain medicine names).
                status = if (e is RestoreCollisionException) Status.Message(collisionText(e.owners, v1), error = true, offerUndo = true)
                else Status.Message(text(Res.string.restore_failed, e::class.simpleName ?: ""), error = true, offerUndo = true)
            }
        }
    }

    // ---- Undo last restore (replace from the pre-restore copy) ----
    fun startUndo() {
        status = Status.Working
        scope.launch {
            val target = runCatching { copiesStore.undoTarget() }.getOrNull()
            val blocked: StringResource? = when {
                target == null -> Res.string.undo_missing
                // A replace while syncing would be undone by the server (or push surprises): never offered then.
                services.syncConnected() -> Res.string.undo_unavailable_sync
                else -> null
            }
            if (blocked != null || target == null) {
                refresh++
                status = Status.Message(text(blocked ?: Res.string.undo_missing), error = true)
                return@launch
            }
            val backup = runCatching { copiesStore.read(target.copy) }.getOrElse { e ->
                status = Status.Message(text(Res.string.undo_read_failed, e::class.simpleName ?: ""), error = true)
                return@launch
            }
            val synced = runCatching { ReplaceRestore.touchedServer(services.db, backup) }.getOrDefault(true)
            // Undoing a "Replace all data" goes back to the data as it was, synced before or not: the replace itself
            // was allowed on such data (with a warning), so its undo is too. Other restores keep the rule.
            if (synced && target.copy.reason != REASON_PRE_REPLACE) {
                status = Status.Message(text(Res.string.undo_unavailable_synced), error = true)
                return@launch
            }
            val forV1 = RestorePeople.undoTarget(people?.visible.orEmpty())
            val removes = runCatching {
                ReplaceRestore.peopleLosingData(Backup.from(services.db, nowMs()), backup, forV1).map(::nameOf)
            }.getOrDefault(emptyList())
            status = Status.Idle
            pendingUndo = PendingUndo(target, backup, syncedBefore = synced, personForV1 = forV1, removes = removes)
        }
    }

    fun doUndo(u: PendingUndo) {
        pendingUndo = null
        status = Status.Working
        scope.launch {
            if (services.syncConnected()) {
                status = Status.Message(text(Res.string.undo_unavailable_sync), error = true)
                return@launch
            }
            // The undo itself can be undone: the current data is saved first (merge it back from Safety copies).
            if (copiesStore.write(REASON_PRE_UNDO) == null) {
                status = Status.Message(text(Res.string.undo_pre_failed), error = true)
                return@launch
            }
            runCatching {
                ReplaceRestore.replace(services.repo, u.backup, u.personForV1)
                services.reminders.reconcile()
            }.onSuccess {
                runCatching { copiesStore.clearUndo() }
                status = Status.Message(text(Res.string.undo_done, formatDateTime(u.target.copy.at)))
            }.onFailure { e ->
                status = Status.Message(text(Res.string.undo_failed, e::class.simpleName ?: ""), error = true)
            }
            refresh++
        }
    }

    // ---- Replace all data (secondary action of the restore preview) ----
    fun openReplace(p: PendingRestore, target: String?) {
        pending = null
        status = Status.Working
        scope.launch {
            val mode = replaceModeFor(p.backup)
            if (!mode.allowed) {
                status = Status.Message(text(blockedText(mode)), error = true)
                return@launch
            }
            runCatching {
                val now = nowMs()
                val current = Backup.from(services.db, now)
                val forV1 = target ?: PersonEntity.DEFAULT_ID
                // 2+ people: "Uno: Testamol 75 mg" (RT M3); one person: v0.6's lines.
                val labelOf: ((String) -> String)? = if (several) { id -> PersonChoice.label(id, everyone, numbered) } else null
                PendingReplace(
                    restore = p,
                    now = RestoreMode.counts(current),
                    remindersStop = ReplaceRestore.remindersStopped(current, p.backup, now, labelOf, forV1),
                    syncedBefore = mode == ReplaceMode.ALLOWED_SYNCED_BEFORE,
                    personForV1 = forV1,
                    removes = ReplaceRestore.peopleLosingData(current, p.backup, forV1).map(::nameOf),
                )
            }.onSuccess { r ->
                pendingReplace = r
                status = Status.Idle
            }.onFailure { e ->
                status = Status.Message(text(Res.string.replace_failed, e::class.simpleName ?: ""), error = true)
            }
        }
    }

    fun doReplace(r: PendingReplace) {
        pendingReplace = null
        status = Status.Working
        scope.launch {
            val backup = r.restore.backup
            replaceModeFor(backup).takeUnless { it.allowed }?.let { mode ->
                status = Status.Message(text(blockedText(mode)), error = true)
                return@launch
            }
            // Safety copy first; without it, nothing is replaced. It is what "Undo restore" goes back to.
            val safety = copiesStore.write(REASON_PRE_REPLACE)
            if (safety == null) {
                status = Status.Message(text(Res.string.replace_pre_failed), error = true)
                return@launch
            }
            // Sync could have been turned on (or an alarm started) while the copy was written: check again.
            replaceModeFor(backup).takeUnless { it.allowed }?.let { mode ->
                status = Status.Message(text(blockedText(mode)), error = true)
                return@launch
            }
            val result = runCatching {
                ReplaceRestore.replace(services.repo, backup, r.personForV1)
                services.reminders.reconcile()
            }
            // Even a replace that failed half-way can be undone from the copy.
            runCatching { copiesStore.markRestored(safety) }
            refresh++
            result.onSuccess {
                val msg = text(Res.string.replace_done, formatDateTime(backup.exportedAt)) +
                    "\n" + text(Res.string.backup_restore_done_safety)
                status = Status.Message(msg, offerUndo = true)
            }.onFailure { e ->
                // Message only; never the payload (it may contain medicine names).
                status = Status.Message(text(Res.string.replace_failed, e::class.simpleName ?: ""), error = true, offerUndo = true)
            }
        }
    }

    /** "Restore this copy": the same path as a file (confirm, pre-restore copy, merge). */
    fun restoreCopy(e: SafetyCopy) {
        status = Status.Working
        scope.launch {
            runCatching { RestoreMode.pendingFrom(copiesStore.read(e)) }
                .onSuccess { p ->
                    restoreFor = null
                    pending = p
                    status = Status.Idle
                }.onFailure { err ->
                    status = Status.Message(restoreReadError(err), error = true)
                }
        }
    }

    // ---- CSV ----
    fun writeCsv(kind: CsvKind, target: SaveTarget) {
        val personId = csvPerson ?: return
        val personName = if (several) nameOf(personId) else null
        status = Status.Working
        scope.launch {
            runCatching {
                val now = nowMs()
                val zone = services.zone
                // Backup.from reads every table, including stopped/deleted medicines so their history keeps a name.
                val b = Backup.from(services.db, now)
                // ISO local date-time in the device's time zone, to the minute: 2026-12-12T14:00.
                val iso = { ms: Long -> isoMinute(ms, zone) }
                val (csv, rows) = withContext(Dispatchers.Default) { personCsv(kind, b, personId, personName, now, iso) }
                // The text starts with a UTF-8 BOM (bom = true), so Excel shows accents.
                target.write(csv.encodeToByteArray())
                rows
            }.onSuccess { rows ->
                status = Status.Message(getPluralString(env, Res.plurals.csv_saved, rows, rows))
            }.onFailure { e ->
                status = Status.Message(text(Res.string.csv_failed, e::class.simpleName ?: ""), error = true)
            }
        }
    }
    val dosesCsv = rememberSaveFile("text/csv") { target -> if (target != null) writeCsv(CsvKind.DOSES, target) }
    val vitalsCsv = rememberSaveFile("text/csv") { target -> if (target != null) writeCsv(CsvKind.VITALS, target) }

    // ---- UI ----
    Column(Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { restorePicker.launch() },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(Res.string.restore_backup)) }
        OutlinedButton(onClick = { csvFor = null; csvWarning = CsvKind.DOSES }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.export_doses_csv))
        }
        OutlinedButton(onClick = { csvFor = null; csvWarning = CsvKind.VITALS }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.export_vitals_csv))
        }
        when (val st = status) {
            Status.Working -> Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.data_working), style = MaterialTheme.typography.bodySmall)
            }
            is Status.Message -> {
                Text(
                    st.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (st.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 6.dp).announceChanges(),
                )
                if (st.offerUndo && undoTarget != null) {
                    TextButton(onClick = { startUndo() }, enabled = !busy) { Text(stringResource(Res.string.undo_restore_button)) }
                }
            }
            Status.Idle -> {}
        }

        // ---- Undo last restore ----
        undoTarget?.let { t ->
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                OutlinedButton(onClick = { startUndo() }, enabled = !busy && !syncConnected, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.undo_restore))
                }
                Text(
                    if (syncConnected) stringResource(Res.string.undo_unavailable_sync)
                    else stringResource(Res.string.undo_restore_row, formatDateTime(t.restoredAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---- Safety copies ----
        TextButton(onClick = { showCopies = !showCopies }, modifier = Modifier.padding(top = 4.dp)) {
            Text(
                if (showCopies) stringResource(Res.string.copies_hide)
                else pluralStringResource(Res.plurals.copies_show, copies.size, copies.size),
            )
        }
        if (showCopies) {
            Text(
                pluralStringResource(Res.plurals.copies_help, copiesStore.kept, copiesStore.kept),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (copies.isEmpty()) {
                Text(stringResource(Res.string.copies_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
            copies.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(formatDateTime(e.at), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            stringResource(reasonLabel(e.reason)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { restoreCopy(e) }, enabled = !busy) { Text(stringResource(Res.string.copy_restore)) }
                }
            }
        }

        // ---- Platform extras (Android: automatic backup to a folder, default off) ----
        LocalSettingsSlots.current.BackupExtras(enabled = !busy)
    }

    pendingUndo?.let { u -> UndoConfirmDialog(u, formatDateTime(u.target.copy.at), onConfirm = { doUndo(u) }, onDismiss = { pendingUndo = null }) }

    pending?.let { p ->
        val check = restoreCheck
        RestoreConfirmDialog(
            p,
            replaceMode = replaceMode,
            nowMs = nowMs(),
            exportedText = formatDateTime(p.backup.exportedAt),
            whose = if (RestorePeople.asksWhose(p.backup, choices.size)) choices else null,
            v1Target = v1Target,
            onPick = { restoreFor = it },
            collision = RestorePeople.collision(check),
            nameOf = ::nameOf,
            newPeople = check?.newPeople.orEmpty().map { PersonLabel.name(it, check?.newPeople.orEmpty() + everyone, numbered) },
            canMerge = RestorePeople.canMerge(p.backup, v1Target, check),
            canReplace = RestorePeople.canReplace(p.backup, v1Target),
            onConfirm = { doRestore(p, v1Target) },
            onReplace = { openReplace(p, v1Target) },
            onDismiss = { pending = null },
        )
    }

    pendingReplace?.let { r ->
        ReplaceConfirmDialog(r, formatDateTime(r.restore.backup.exportedAt), onConfirm = { doReplace(r) }, onDismiss = { pendingReplace = null })
    }

    csvWarning?.let { kind ->
        val csvTarget = PersonChoice.bulk(choices, csvFor)
        AlertDialog(
            onDismissRequest = { csvWarning = null },
            title = { Text(stringResource(Res.string.csv_warning_title)) },
            text = {
                Column {
                    // RT H4 + copy 8: one person's data per file, chosen first (2+ people, no preselection).
                    if (several) {
                        Text(stringResource(Res.string.csv_whose), style = MaterialTheme.typography.bodyLarge)
                        ChoosePerson(csvTarget, choices, { csvFor = it }, Modifier.padding(vertical = 8.dp))
                    }
                    Text(stringResource(Res.string.csv_warning_body))
                }
            },
            confirmButton = {
                TextButton(enabled = csvTarget != null, onClick = {
                    csvWarning = null
                    csvPerson = csvTarget
                    val day = services.clock.todayIn(services.zone)
                    when (kind) {
                        CsvKind.DOSES -> dosesCsv.launch("dosis-doses-$day.csv")
                        CsvKind.VITALS -> vitalsCsv.launch("dosis-vitals-$day.csv")
                    }
                }) { Text(stringResource(Res.string.csv_warning_continue)) }
            },
            dismissButton = { TextButton(onClick = { csvWarning = null }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}

/**
 * The merge-restore preview. v0.7 (plan §3): [whose] = the people to choose from when a v1 file needs its person
 * (null = not asked); [collision] = the guard's refusal (Merge disabled; one owner offers "Restore into …");
 * [newPeople] = names a v2 file adds.
 */
@Composable
private fun RestoreConfirmDialog(
    p: PendingRestore,
    replaceMode: ReplaceMode?,
    nowMs: Long,
    exportedText: String,
    whose: List<PersonEntity>?,
    v1Target: String?,
    onPick: (String) -> Unit,
    collision: RestorePeople.Collision,
    nameOf: (String) -> String,
    newPeople: List<String>,
    canMerge: Boolean,
    canReplace: Boolean,
    onConfirm: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit,
) {
    val exportedAt = p.backup.exportedAt
    val ageDays = remember(exportedAt) { ((nowMs - exportedAt) / DAY_MS).toInt() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.restore_confirm_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                if (whose != null) {
                    Text(stringResource(Res.string.restore_whose_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(Res.string.restore_whose_body), style = MaterialTheme.typography.bodyMedium)
                    ChoosePerson(v1Target, whose, onPick, Modifier.padding(top = 4.dp, bottom = 8.dp))
                }
                when (collision) {
                    is RestorePeople.Collision.Into -> {
                        val owner = nameOf(collision.owner)
                        Text(
                            stringResource(Res.string.restore_collision, owner), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 4.dp),
                        )
                        TextButton(onClick = { onPick(collision.owner) }) { Text(stringResource(Res.string.restore_into, owner)) }
                    }
                    RestorePeople.Collision.Mixed -> Text(
                        stringResource(Res.string.restore_collision_mixed), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp),
                    )
                    RestorePeople.Collision.None -> {}
                }
                if (newPeople.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.restore_new_people, newPeople.joinToString(", ")),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Text(stringResource(Res.string.restore_backup_from, exportedText), style = MaterialTheme.typography.bodyLarge)
                if (ageDays > OLD_BACKUP_DAYS) {
                    Text(
                        pluralStringResource(Res.plurals.restore_old_warning, ageDays, ageDays),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    countsText(p.counts),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (p.medNames.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.restore_med_names_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    p.medNames.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
                Text(
                    stringResource(Res.string.restore_explain),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    stringResource(Res.string.backup_safety_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                // Merge stays the main action; "Replace all data…" is secondary (at the end of the text, so it never
                // crowds the buttons) and leads to a second confirm.
                TextButton(
                    onClick = onReplace,
                    enabled = replaceMode?.allowed == true && canReplace,
                    modifier = Modifier.padding(top = 4.dp),
                ) { Text(stringResource(Res.string.replace_open)) }
                if (replaceMode != null && !replaceMode.allowed) {
                    Text(
                        stringResource(blockedText(replaceMode)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = canMerge) { Text(stringResource(Res.string.restore_merge)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun countsText(c: RestoreMode.Counts): String = listOf(
    pluralStringResource(Res.plurals.restore_count_meds, c.meds, c.meds),
    pluralStringResource(Res.plurals.restore_count_doses, c.loggedDoses, c.loggedDoses),
    pluralStringResource(Res.plurals.restore_count_readings, c.readings, c.readings),
).joinToString(" · ")

@Composable
private fun ReplaceConfirmDialog(r: PendingReplace, exportedText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val when_ = exportedText
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.replace_confirm_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.replace_counts, countsText(r.now), countsText(r.restore.counts), when_),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (r.restore.counts.meds == 0) {
                    Text(
                        stringResource(Res.string.replace_no_meds),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                r.removes.forEach { name ->
                    Text(
                        stringResource(Res.string.replace_removes_person, name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (r.remindersStop.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.replace_stops_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    r.remindersStop.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
                Text(
                    stringResource(Res.string.replace_body, when_),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp),
                )
                if (r.syncedBefore) {
                    Text(
                        stringResource(Res.string.replace_synced_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    stringResource(Res.string.backup_safety_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(Res.string.replace_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun UndoConfirmDialog(u: PendingUndo, copyAtText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.undo_confirm_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(Res.string.undo_confirm_body, copyAtText),
                    style = MaterialTheme.typography.bodyMedium,
                )
                u.removes.forEach { name ->
                    Text(
                        stringResource(Res.string.replace_removes_person, name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (u.syncedBefore) {
                    Text(
                        stringResource(Res.string.replace_synced_warning),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(Res.string.undo_restore_button)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

private const val REASON_PRE_RESTORE = "pre-restore"
private const val REASON_PRE_UNDO = "pre-undo"
private const val REASON_PRE_REPLACE = "pre-replace"
/** The pinned pre-v0.7 copy (Android data/AutoBackup.PINNED_V06; RT M4): never rotated away. */
internal const val REASON_PINNED_V06 = "pinned-v06"

private fun reasonLabel(reason: String): StringResource = when (reason) {
    REASON_PRE_RESTORE -> Res.string.copy_reason_pre_restore
    REASON_PRE_UNDO -> Res.string.copy_reason_pre_undo
    REASON_PRE_REPLACE -> Res.string.copy_reason_pre_replace
    "pre-sync" -> Res.string.copy_reason_pre_sync
    REASON_PINNED_V06 -> Res.string.pinned_v06_copy
    else -> Res.string.copy_reason_other
}

private fun blockedText(mode: ReplaceMode): StringResource = when (mode) {
    ReplaceMode.BLOCKED_RINGING -> Res.string.replace_blocked_ringing
    else -> Res.string.replace_blocked_sync
}

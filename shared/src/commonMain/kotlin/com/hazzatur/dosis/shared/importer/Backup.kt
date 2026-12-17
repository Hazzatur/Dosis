package com.hazzatur.dosis.shared.importer

import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.db.PrescriptionEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Full local backup, tombstones included (deleted medications too, so a restore elsewhere can't
 * resurrect them). Restored with `DosisRepository.restoreBackup` (merge only).
 *
 * Versions: 1 = v0.6 and earlier; 2 = v0.7 (people + person fields on rows). [from] always writes [CURRENT]: the field
 * default stays 1 so a file without `version` still reads as v1. v0.6 refuses a v2 file with its "newer" message.
 */
@Serializable
data class Backup(
    val format: String = "dosis.backup",
    val version: Int = 1,
    val exportedAt: Long,
    val prescriptions: List<PrescriptionEntity>,
    val medications: List<MedicationEntity>,
    val doses: List<DoseEntity>,
    val vitals: List<VitalEntity>,
    val instructions: List<InstructionEntity>,
    val appointments: List<AppointmentEntity>,
    /** v2: every person, tombstones included. Empty in a v1 file (everything there belongs to whoever restores it). */
    val people: List<PersonEntity> = emptyList(),
) {
    /**
     * Only [personId]'s data (plan v0.7 §3/§6: CSV, vitals and the report are per person, DECIDED 4): its medications and
     * their doses, its prescriptions, vitals, instructions, appointments and its person row. Never another person's.
     */
    fun forPerson(personId: String): Backup {
        val meds = medications.filter { it.personId == personId }
        val medIds = meds.mapTo(HashSet()) { it.id }
        return copy(
            prescriptions = prescriptions.filter { it.personId == personId },
            medications = meds,
            doses = doses.filter { it.medicationId in medIds },
            vitals = vitals.filter { it.personId == personId },
            instructions = instructions.filter { it.personId == personId },
            appointments = appointments.filter { it.personId == personId },
            people = people.filter { it.id == personId },
        )
    }

    companion object {
        val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

        suspend fun from(db: AppDatabase, nowMs: Long) = Backup(
            version = CURRENT,
            exportedAt = nowMs,
            prescriptions = db.prescriptions().everything(),
            medications = db.medications().everything(),
            doses = db.doses().everything(),
            vitals = db.vitals().everything(),
            instructions = db.instructions().everything(),
            appointments = db.appointments().everything(),
            people = db.people().everything(),
        )

        const val FORMAT = "dosis.backup"
        /** The version [from] writes. */
        const val CURRENT = 2
        const val MAX_VERSION = 2

        fun encode(b: Backup): String = json.encodeToString(serializer(), b)

        /** @throws IllegalArgumentException (or a serialization exception) if [s] isn't a supported backup. */
        fun decode(s: String): Backup = json.decodeFromString(serializer(), s).also(::requireSupported)

        fun requireSupported(b: Backup) {
            require(b.format == FORMAT) { "not a Dosis backup" }
            require(b.version in 1..MAX_VERSION) { "backup version ${b.version} is newer than this app" }
        }
    }
}

/**
 * CSV of dose history / vitals, for the doctor or a spreadsheet (rule 13). Separate files for doses and
 * vitals; [fmt] should give ISO local date-times. Only rows up to [nowMs] are written (no future plans).
 * Every cell is quoted, and a cell starting with `= + - @`, a tab or a carriage return is prefixed with `'`
 * so spreadsheets never evaluate it as a formula.
 *
 * Columns are only ever appended at the end (v0.3 added `amount,unit`), so existing spreadsheets keep working.
 * With `bom = true` the text starts with a UTF-8 byte order mark ([BOM]) so Excel shows accents correctly; use it
 * for every file that is saved or shared.
 */
object CsvExport {
    /** U+FEFF: written as EF BB BF in UTF-8. */
    const val BOM = "\uFEFF"

    const val DOSES_HEADER = "medication,strength,planned,status,actual,as_needed,note,amount,unit"

    /**
     * One row per dose. `amount`/`unit` are what was logged ([DoseLogic.amountOf]/[DoseLogic.unitOf]): the
     * dose's snapshot, else the medication's current values; empty when the medication is unknown.
     */
    fun doses(
        doses: List<DoseEntity>, meds: Map<String, MedicationEntity>, fmt: (Long) -> String, nowMs: Long = Long.MAX_VALUE,
        bom: Boolean = false,
        /** v0.7: the person's NAME (never the label), written as a last `person` column (RT H4). Null = v0.6 columns. */
        person: String? = null,
    ): String = buildString {
        if (bom) append(BOM)
        appendLine(if (person != null) "$DOSES_HEADER,$PERSON_COLUMN" else DOSES_HEADER)
        doses.filter { !it.deleted && it.plannedAt <= nowMs }.sortedBy { it.plannedAt }.forEach { d ->
            val m = meds[d.medicationId]
            val amount = m?.let { amountText(DoseLogic.amountOf(d, it)) } ?: d.amount?.let(::amountText) ?: ""
            val unit = m?.let { DoseLogic.unitOf(d, it) } ?: d.amountUnit ?: ""
            val cells = listOf(m?.name ?: "?", m?.strength ?: "", fmt(d.plannedAt), d.status.name, d.actualAt?.let(fmt) ?: "",
                DoseLogic.isAsNeeded(d).toString(), d.note, amount, unit)
            appendLine(row(*(if (person != null) cells + person else cells).toTypedArray()))
        }
    }

    /** Plain decimal with a dot (spreadsheet-neutral): 1.0 -> "1", 0.5 -> "0.5". */
    fun amountText(v: Double): String = if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()

    const val VITALS_HEADER = "time,temperature_c,systolic,diastolic,pulse,spo2,weight_kg,after_antipyretic,note"

    /** Appended last (v0.7) when a person is given: that person's name. */
    const val PERSON_COLUMN = "person"

    fun vitals(
        vitals: List<VitalEntity>, fmt: (Long) -> String, nowMs: Long = Long.MAX_VALUE, bom: Boolean = false,
        /** v0.7: see [doses]. */
        person: String? = null,
    ): String = buildString {
        if (bom) append(BOM)
        appendLine(if (person != null) "$VITALS_HEADER,$PERSON_COLUMN" else VITALS_HEADER)
        vitals.filter { !it.deleted && it.takenAt <= nowMs }.sortedBy { it.takenAt }.forEach { v ->
            val cells = listOf(fmt(v.takenAt), v.temperatureC?.toString() ?: "", v.systolic?.toString() ?: "", v.diastolic?.toString() ?: "",
                v.pulse?.toString() ?: "", v.spo2?.toString() ?: "", v.weightKg?.toString() ?: "", v.afterAntipyretic.toString(), v.note)
            appendLine(row(*(if (person != null) cells + person else cells).toTypedArray()))
        }
    }

    /** Formula-injection guard for one cell (before quoting). */
    fun safeCell(value: String): String =
        if (value.isNotEmpty() && value[0] in INJECTION_STARTS) "'$value" else value

    private val INJECTION_STARTS = setOf('=', '+', '-', '@', '\t', '\r')

    private fun row(vararg cells: String) =
        cells.joinToString(",") { "\"" + safeCell(it).replace("\"", "\"\"") + "\"" }
}

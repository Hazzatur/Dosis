package com.hazzatur.dosis.shared.importer

import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/**
 * Human-writable JSON format to import a whole prescription at once.
 * See docs/prescription-format.md and samples/example-prescription.json.
 */
@Serializable
data class PrescriptionFile(
    val format: String = "dosis.prescription",
    val version: Int = 1,
    val prescription: Header,
    val medications: List<Med>,
    val instructions: List<Instr> = emptyList(),
    val appointments: List<Appt> = emptyList(),
) {
    @Serializable
    data class Header(
        val title: String,
        val prescriber: String = "",
        val issuedOn: String? = null,
        val diagnosis: String = "",
        val notes: String = "",
    )

    @Serializable
    data class Med(
        val name: String,
        val strength: String = "",
        val form: MedForm = MedForm.TABLET,
        val doseAmount: Double = 1.0,
        val doseUnit: String = "tablet",
        val instructions: String = "",
        val colorArgb: Long? = null,
        val schedule: ScheduleSpec,
        /** Planned dose instants already taken (on time) before importing. */
        val alreadyTaken: List<Instant> = emptyList(),
    )

    @Serializable
    data class Instr(
        val kind: InstructionKind,
        val text: String,
        val startDate: String? = null,
        val endDate: String? = null,
    )

    @Serializable
    data class Appt(
        val title: String,
        val date: String,
        val time: String? = null,
        val location: String = "",
        val notes: String = "",
    )

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = false
            classDiscriminator = "type"
        }

        fun parse(text: String): PrescriptionFile = json.decodeFromString(serializer(), text)
    }
}

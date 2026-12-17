package com.hazzatur.dosis.shared.editor

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.Reconciler
import com.hazzatur.dosis.shared.repo.info
import com.hazzatur.dosis.shared.schedule.DoseExpander
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Editable, UI-friendly form of a medication + schedule. Pure model; W1 implements the functions. */
data class MedicationDraft(
    val id: String? = null,
    val name: String = "",
    val strength: String = "",
    val form: MedForm = MedForm.TABLET,
    /** As typed; accepts "2,5" and "2.5". */
    val amountText: String = "1",
    val unit: String = "",
    val instructions: String = "",
    val colorArgb: Long? = null,
    val rule: RuleDraft,
    val end: EndDraft = EndDraft.Days(5),
    val zoneId: String,
    /** For a new course whose first dose is in the past: generate the past doses for back-filling. */
    val backfill: Boolean = false,
    /** v0.7: whose medicine. Null = keep the existing one's (a new medicine: the default person). */
    val personId: String? = null,
    /** v0.7: group inside the person ("" = none). Null = keep the existing one's (new: none). */
    val groupName: String? = null,
) {
    companion object
}

sealed interface RuleDraft {
    /** "Every N minutes, first dose at anchorDate anchorTime" */
    data class Interval(val anchorDate: LocalDate, val anchorTime: LocalTime, val everyMinutes: Int) : RuleDraft
    data class Times(val startDate: LocalDate, val times: List<LocalTime>) : RuleDraft
    data class AsNeeded(val minIntervalMinutes: Int?, val maxPerDay: Int?) : RuleDraft
}

sealed interface EndDraft {
    data class Days(val days: Int) : EndDraft
    data class Count(val count: Int) : EndDraft
    data class Until(val date: LocalDate) : EndDraft
    data object Ongoing : EndDraft
}

enum class DraftError { NAME_BLANK, AMOUNT_INVALID, INTERVAL_RANGE, TIMES_EMPTY, COUNT_RANGE, DAYS_RANGE, UNTIL_BEFORE_START, PRN_RANGE }

/** Soft warnings: allowed but worth a second look. */
enum class DraftWarning { VERY_SHORT_INTERVAL, VERY_LONG_COURSE, MANY_TIMES_PER_DAY, START_IN_PAST }

data class DosePreview(val first: List<Instant>, val total: Int?, val last: Instant?)

/**
 * What saving an edit of a medication WITH history will do, shown in a confirm dialog before saving.
 * @property nextDoseAt first dose of the new schedule
 * @property removedFuture planned (untaken) future doses that will be replaced
 * @property addedFuture new future doses
 * @property amountChanged true if dose amount/unit changed: UI should suggest "New course" instead.
 */
data class EditImpact(val nextDoseAt: Instant?, val removedFuture: Int, val addedFuture: Int, val amountChanged: Boolean)

// ----- implementation -----

/** Limits used by [validate] / [warnings]. */
object DraftLimits {
    const val MIN_INTERVAL_MINUTES = 5
    const val MAX_INTERVAL_MINUTES = 30 * 1440
    const val MAX_DAYS = 365
    const val MAX_PER_DAY = 48
    const val MAX_PRN_INTERVAL_MINUTES = 7 * 1440
    const val SHORT_INTERVAL_MINUTES = 120
    const val LONG_COURSE_DAYS = 90
    const val MANY_TIMES = 6
}

/** "2,5" and "2.5" → 2.5; null if not a positive finite number. */
fun parseAmount(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

/** The unit stored when the field is left blank. */
fun defaultUnit(form: MedForm): String = when (form) {
    MedForm.TABLET -> "tablet"
    MedForm.CAPSULE -> "capsule"
    MedForm.SUSPENSION, MedForm.SYRUP, MedForm.INJECTION -> "mL"
    MedForm.INHALER -> "puff"
    MedForm.DROPS -> "drop"
    MedForm.CREAM -> "application"
    MedForm.OTHER -> "dose"
}

private fun RuleDraft.startDate(): LocalDate? = when (this) {
    is RuleDraft.Interval -> anchorDate
    is RuleDraft.Times -> startDate
    is RuleDraft.AsNeeded -> null
}

fun MedicationDraft.validate(): List<DraftError> {
    val out = ArrayList<DraftError>()
    if (name.isBlank()) out += DraftError.NAME_BLANK
    if (parseAmount(amountText) == null) out += DraftError.AMOUNT_INVALID
    when (val r = rule) {
        is RuleDraft.Interval -> if (r.everyMinutes !in DraftLimits.MIN_INTERVAL_MINUTES..DraftLimits.MAX_INTERVAL_MINUTES) out += DraftError.INTERVAL_RANGE
        is RuleDraft.Times -> if (r.times.isEmpty()) out += DraftError.TIMES_EMPTY
        is RuleDraft.AsNeeded -> {
            val badMin = r.minIntervalMinutes != null && r.minIntervalMinutes !in 1..DraftLimits.MAX_PRN_INTERVAL_MINUTES
            val badMax = r.maxPerDay != null && r.maxPerDay !in 1..DraftLimits.MAX_PER_DAY
            if (badMin || badMax) out += DraftError.PRN_RANGE
        }
    }
    if (rule !is RuleDraft.AsNeeded) {
        when (val e = end) {
            is EndDraft.Count -> if (e.count !in 1..DoseExpander.MAX_DOSES) out += DraftError.COUNT_RANGE
            is EndDraft.Days -> if (e.days !in 1..DraftLimits.MAX_DAYS) out += DraftError.DAYS_RANGE
            is EndDraft.Until -> rule.startDate()?.let { if (e.date < it) out += DraftError.UNTIL_BEFORE_START }
            EndDraft.Ongoing -> {}
        }
    }
    return out
}

fun MedicationDraft.warnings(now: Instant): List<DraftWarning> {
    if (validate().isNotEmpty()) return emptyList()
    val out = ArrayList<DraftWarning>()
    val r = rule
    if (r is RuleDraft.Interval && r.everyMinutes < DraftLimits.SHORT_INTERVAL_MINUTES) out += DraftWarning.VERY_SHORT_INTERVAL
    if (r is RuleDraft.Times && r.times.distinct().size > DraftLimits.MANY_TIMES) out += DraftWarning.MANY_TIMES_PER_DAY
    val spec = specOrNull() ?: return out
    if (r !is RuleDraft.AsNeeded) {
        val all = DoseExpander.expand(spec, Instant.DISTANT_FUTURE.takeIf { end != EndDraft.Ongoing } ?: now)
        val first = all.firstOrNull()
        val last = all.lastOrNull()
        val tooLong = when (val e = end) {
            is EndDraft.Days -> e.days > DraftLimits.LONG_COURSE_DAYS
            EndDraft.Ongoing -> false
            else -> first != null && last != null && last - first > DraftLimits.LONG_COURSE_DAYS.days
        }
        if (tooLong) out += DraftWarning.VERY_LONG_COURSE
        if (id == null && first != null && first < now) out += DraftWarning.START_IN_PAST
    }
    return out
}

/**
 * What saving this draft as a NEW course would generate: [DosePreview.first] = the first [limit] doses
 * that will be created (with `backfill == false`, only those from [now] on), [DosePreview.total] = how
 * many (null if ongoing), [DosePreview.last] = the last one (null if ongoing).
 */
fun MedicationDraft.preview(now: Instant, limit: Int = 12): DosePreview {
    if (validate().isNotEmpty()) return DosePreview(emptyList(), null, null)
    val spec = specOrNull() ?: return DosePreview(emptyList(), null, null)
    if (spec.rule is ScheduleRule.AsNeeded) return DosePreview(emptyList(), null, null)
    val open = spec.end == EndCondition.Never
    val nowMs = now.toEpochMilliseconds()
    val horizon = if (open) now + DoseExpander.OPEN_ENDED_HORIZON else Instant.DISTANT_FUTURE
    val doses = DoseExpander.plannedFor(spec, nowMs, null, false, horizon)
        .map { Instant.fromEpochMilliseconds(it) }
    return DosePreview(doses.take(limit.coerceAtLeast(0)), if (open) null else doses.size, if (open) null else doses.lastOrNull())
}

/** The schedule as drafted (no re-anchoring); null if the draft is invalid. */
fun MedicationDraft.specOrNull(): ScheduleSpec? = try {
    val zone = TimeZone.of(zoneId)
    val r: ScheduleRule = when (val d = rule) {
        is RuleDraft.Interval -> ScheduleRule.Interval(LocalDateTime(d.anchorDate, d.anchorTime).toInstant(zone), d.everyMinutes)
        is RuleDraft.Times -> ScheduleRule.TimesOfDay(d.startDate, d.times.distinct().sorted())
        is RuleDraft.AsNeeded -> ScheduleRule.AsNeeded(d.minIntervalMinutes, d.maxPerDay)
    }
    val e: EndCondition = if (r is ScheduleRule.AsNeeded) EndCondition.Never else when (val d = end) {
        is EndDraft.Days -> EndCondition.Days(d.days)
        is EndDraft.Count -> EndCondition.DoseCount(d.count)
        is EndDraft.Until -> EndCondition.Until(d.date)
        EndDraft.Ongoing -> EndCondition.Never
    }
    ScheduleSpec(r, e, zone.id, backfill = backfill)
} catch (e: IllegalArgumentException) {
    null
}

/** True when the draft's schedule differs from [spec] (ignoring re-anchoring bookkeeping). */
private fun MedicationDraft.scheduleDiffers(existing: MedicationEntity, spec: ScheduleSpec): Boolean {
    val before = MedicationDraft.from(existing, spec)
    return before.rule != rule || before.end != end || before.zoneId != zoneId
}

/**
 * Build the entity to save. For an existing medication with history, the schedule is re-anchored so
 * that only doses at/after [nextDoseAt] change (effectiveFrom), and a DoseCount/Days end is converted
 * to the REMAINING doses so the course length is preserved.
 *
 * - A new medication (or an edit without [nextDoseAt]) stores the schedule exactly as drafted.
 * - An edit whose schedule is unchanged keeps the stored schedule JSON byte for byte.
 * - Call [validate] first: an invalid draft throws [IllegalArgumentException].
 * - `updatedAt` is [nowMs] (the repository re-stamps it on save).
 */
fun MedicationDraft.toEntity(
    existing: MedicationEntity?,
    history: List<DoseEntity>,
    nextDoseAt: Instant?,
    newId: () -> String,
    nowMs: Long,
): MedicationEntity {
    require(validate().isEmpty()) { "invalid draft: ${validate()}" }
    val existingSpec = existing?.let { runCatching { DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), it.scheduleJson) }.getOrNull() }
    // The back-fill choice belongs to the course's creation; an edit keeps it.
    val drafted = requireNotNull(specOrNull()) { "invalid schedule" }
        .let { if (existingSpec != null) it.copy(backfill = existingSpec.backfill) else it }
    val scheduleJson: String = when {
        existing != null && existingSpec != null && !scheduleDiffers(existing, existingSpec) -> existing.scheduleJson
        existing != null && nextDoseAt != null && drafted.rule !is ScheduleRule.AsNeeded -> encode(
            DoseExpander.reanchor(drafted, existingSpec, history.map { it.info() }, nextDoseAt, nowMs)
        )
        else -> encode(drafted)
    }
    val amount = requireNotNull(parseAmount(amountText))
    return MedicationEntity(
        id = existing?.id ?: id ?: newId(),
        prescriptionId = existing?.prescriptionId,
        name = name.trim(),
        strength = strength.trim(),
        form = form,
        doseAmount = amount,
        doseUnit = unit.trim().ifEmpty { existing?.doseUnit ?: defaultUnit(form) },
        instructions = instructions.trim(),
        colorArgb = colorArgb,
        scheduleJson = scheduleJson,
        stoppedAt = existing?.stoppedAt,
        createdAt = existing?.createdAt ?: nowMs,
        updatedAt = nowMs,
        updatedBy = existing?.updatedBy ?: "",
        deleted = existing?.deleted ?: false,
        dirty = true,
        // Person fields: the repository gives a fresh person stamp when they change (saveMedication).
        personId = personId ?: existing?.personId ?: com.hazzatur.dosis.shared.db.PersonEntity.DEFAULT_ID,
        groupName = (groupName ?: existing?.groupName ?: "").trim(),
        personAt = existing?.personAt ?: 0,
        personBy = existing?.personBy ?: "",
    )
}

private fun encode(spec: ScheduleSpec) = DosisRepository.scheduleJson.encodeToString(ScheduleSpec.serializer(), spec)

/**
 * What saving this edit will do, computed with the same reconciliation the repository runs:
 * planned future doses removed, new future doses added, the first dose of the new schedule, and
 * whether the amount or unit changed ("start a new course" is the better choice then).
 */
fun MedicationDraft.editImpact(existing: MedicationEntity, history: List<DoseEntity>, nextDoseAt: Instant?, nowMs: Long): EditImpact {
    val amountChanged = parseAmount(amountText).let { it != null && it != existing.doseAmount } ||
        (unit.trim().isNotEmpty() && unit.trim() != existing.doseUnit)
    if (validate().isNotEmpty()) return EditImpact(nextDoseAt, 0, 0, amountChanged)
    val entity = toEntity(existing, history, nextDoseAt, { existing.id }, nowMs)
    val spec = DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), entity.scheduleJson)
    val rows = history.filter { it.medicationId == existing.id }
    val plan = Reconciler.plan(entity, spec, rows, nowMs)
    val removed = plan.tombstone.count { it.plannedAt > nowMs }
    val added = plan.insert.count { it.plannedAt > nowMs } + plan.revive.count { it.plannedAt > nowMs }
    val first = plan.expected.firstOrNull { it >= nowMs }?.let { Instant.fromEpochMilliseconds(it) }
    return EditImpact(first ?: nextDoseAt, removed, added, amountChanged)
}

/**
 * Like [preview], but for an edit of [existing]: the doses from [now] on that saving this draft would
 * leave planned, computed from the re-anchored schedule [toEntity] stores. [preview] treats the draft as
 * a new course, so for a course with history it would count "N days" from the next dose instead of from
 * the course's start.
 */
fun MedicationDraft.previewEdit(
    existing: MedicationEntity,
    history: List<DoseEntity>,
    nextDoseAt: Instant?,
    now: Instant,
    limit: Int = 12,
): DosePreview {
    val empty = DosePreview(emptyList(), null, null)
    if (validate().isNotEmpty()) return empty
    val nowMs = now.toEpochMilliseconds()
    val entity = toEntity(existing, history, nextDoseAt, { existing.id }, nowMs)
    val spec = DosisRepository.scheduleJson.decodeFromString(ScheduleSpec.serializer(), entity.scheduleJson)
    if (spec.rule is ScheduleRule.AsNeeded) return empty
    val open = spec.end == EndCondition.Never
    val plan = Reconciler.plan(entity, spec, history.filter { it.medicationId == existing.id }, nowMs)
    val future = plan.expected.filter { it >= nowMs }.map { Instant.fromEpochMilliseconds(it) }
    return DosePreview(future.take(limit.coerceAtLeast(0)), if (open) null else future.size, if (open) null else future.lastOrNull())
}

fun MedicationDraft.Companion.from(med: MedicationEntity, spec: ScheduleSpec): MedicationDraft {
    val zone = TimeZone.of(spec.zoneId)
    val rule = when (val r = spec.rule) {
        is ScheduleRule.Interval -> r.anchor.toLocalDateTime(zone).let { RuleDraft.Interval(it.date, it.time, r.everyMinutes) }
        is ScheduleRule.TimesOfDay -> RuleDraft.Times(r.startDate, r.times)
        is ScheduleRule.AsNeeded -> RuleDraft.AsNeeded(r.minIntervalMinutes, r.maxPerDay)
    }
    val end = when (val e = spec.end) {
        is EndCondition.DoseCount -> EndDraft.Count(e.count)
        is EndCondition.Days -> EndDraft.Days(e.days)
        is EndCondition.Until -> EndDraft.Until(e.date)
        EndCondition.Never -> EndDraft.Ongoing
    }
    return MedicationDraft(
        id = med.id, name = med.name, strength = med.strength, form = med.form,
        amountText = formatAmount(med.doseAmount), unit = med.doseUnit, instructions = med.instructions,
        colorArgb = med.colorArgb, rule = rule, end = end, zoneId = spec.zoneId, backfill = spec.backfill,
    )
}

/**
 * A new, empty draft: every 8 hours starting at the next full hour, for 5 days. Nothing is preselected
 * as "already taken".
 */
fun MedicationDraft.Companion.blank(now: Instant, zoneId: String): MedicationDraft {
    val zone = TimeZone.of(zoneId)
    val nextHour = (now + 1.hours).toLocalDateTime(zone).let { LocalDateTime(it.date, LocalTime(it.hour, 0)) }
    return MedicationDraft(
        rule = RuleDraft.Interval(nextHour.date, nextHour.time, 480),
        end = EndDraft.Days(5), zoneId = zone.id, unit = "",
    )
}

/** 1.0 → "1", 2.5 → "2.5". */
fun formatAmount(v: Double): String =
    if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()

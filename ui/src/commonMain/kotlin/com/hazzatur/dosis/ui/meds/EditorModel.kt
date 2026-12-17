package com.hazzatur.dosis.ui.meds

import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.editor.DraftError
import com.hazzatur.dosis.shared.editor.EndDraft
import com.hazzatur.dosis.shared.editor.MedicationDraft
import com.hazzatur.dosis.shared.editor.RuleDraft
import com.hazzatur.dosis.shared.editor.from
import com.hazzatur.dosis.shared.editor.toEntity
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.ed_err_amount
import com.hazzatur.dosis.ui.res.ed_err_count
import com.hazzatur.dosis.ui.res.ed_err_days
import com.hazzatur.dosis.ui.res.ed_err_end
import com.hazzatur.dosis.ui.res.ed_err_first
import com.hazzatur.dosis.ui.res.ed_err_interval
import com.hazzatur.dosis.ui.res.ed_err_name
import com.hazzatur.dosis.ui.res.ed_err_next
import com.hazzatur.dosis.ui.res.ed_err_prn
import com.hazzatur.dosis.ui.res.ed_err_rule
import com.hazzatur.dosis.ui.res.ed_err_times
import com.hazzatur.dosis.ui.res.ed_err_until
import com.hazzatur.dosis.ui.res.ed_err_until_before
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt
import kotlin.time.Instant

enum class RuleKind { INTERVAL, TIMES, PRN }
enum class EndKind { DAYS, COUNT, UNTIL, ONGOING }
enum class FirstDoseMode { JUST_TOOK, PICK }

/** Form sections, in screen order (used to scroll to the first error). */
internal enum class Field { NAME, AMOUNT, RULE, INTERVAL, FIRST, TIMES, PRN, NEXT, END }

internal val IntervalChoices = listOf(240, 360, 480, 720, 1440)
internal const val MAX_COUNT = 500
internal const val MAX_DAYS = 3650

/**
 * Everything the editor form holds, as typed. Nothing is preselected that could produce a wrong
 * record: no "how often", no first dose, no end condition until the user picks one.
 * [startDate] has no default: callers pass today (AppServices.clock + zone).
 */
data class EditorValues(
    val name: String = "",
    val strength: String = "",
    val form: MedForm = MedForm.TABLET,
    val amount: String = "1",
    val unit: String = "",
    val instructions: String = "",
    val color: Long? = null,
    val rule: RuleKind? = null,
    val everyMinutes: Int? = null,
    val customInterval: Boolean = false,
    val customHours: String = "",
    val customMinutes: String = "",
    val firstMode: FirstDoseMode? = null,
    val firstDate: LocalDate? = null,
    val firstTime: LocalTime? = null,
    val times: List<LocalTime> = emptyList(),
    val startDate: LocalDate,
    val prnMinHours: String = "",
    val prnMax: String = "",
    val end: EndKind? = null,
    val days: String = "",
    val count: String = "",
    val until: LocalDate? = null,
    val backfill: Boolean = false,
    /** Editing a course with history: first dose of the changed schedule. */
    val nextDate: LocalDate? = null,
    val nextTime: LocalTime? = null,
    /**
     * v0.7: whose medicine. A new one is saved for this person (null = the default person); an existing one changes
     * person only through "Move to another person…" (a confirmed, immediate write), never through Save.
     */
    val personId: String? = null,
    /** v0.7: the medicine's group inside its person ("" = none). */
    val group: String = "",
) {
    fun intervalMinutes(): Int? = if (customInterval) {
        val h = customHours.trim().ifEmpty { "0" }.toIntOrNull()
        val m = customMinutes.trim().ifEmpty { "0" }.toIntOrNull()
        if (h == null || m == null || h < 0 || m < 0) null else (h * 60 + m).takeIf { it > 0 }
    } else everyMinutes

    fun prnMinMinutes(): Int? = parseDecimal(prnMinHours)?.let { (it * 60).roundToInt() }

    /** End condition actually used: PRN only supports "until" / "ongoing". */
    fun effectiveEnd(): EndKind? = if (rule == RuleKind.PRN) {
        if (end == EndKind.UNTIL) EndKind.UNTIL else EndKind.ONGOING
    } else end

    /** The part of the form that defines the planned doses. */
    fun scheduleKey(): List<Any?> = listOf(
        rule, intervalMinutes(), firstDate, firstTime, times.sorted(), startDate, prnMinMinutes(), prnMax.trim(),
        effectiveEnd(), days.trim(), count.trim(), until, nextDate, nextTime,
    )

    /** First planned instant of a NEW course, if known (for the "start in the past" switch). */
    fun firstDoseMs(zone: TimeZone): Long? = when (rule) {
        RuleKind.INTERVAL -> if (firstDate != null && firstTime != null) msOf(firstDate, firstTime, zone) else null
        RuleKind.TIMES -> times.minOrNull()?.let { msOf(startDate, it, zone) }
        else -> null
    }

    fun startDateForEnd(withHistory: Boolean, today: LocalDate): LocalDate? = when {
        withHistory -> nextDate
        rule == RuleKind.INTERVAL -> firstDate
        rule == RuleKind.TIMES -> startDate
        else -> today
    }

    fun toDraft(id: String?, zoneId: String, withHistory: Boolean): MedicationDraft? {
        val r: RuleDraft = when (rule ?: return null) {
            RuleKind.INTERVAL -> {
                val every = intervalMinutes() ?: return null
                val d = (if (withHistory) nextDate else firstDate) ?: return null
                val t = (if (withHistory) nextTime else firstTime) ?: return null
                RuleDraft.Interval(d, t, every)
            }
            RuleKind.TIMES -> {
                if (times.isEmpty()) return null
                RuleDraft.Times(startDate, times.distinct().sorted())
            }
            RuleKind.PRN -> RuleDraft.AsNeeded(prnMinMinutes(), parsePositiveInt(prnMax))
        }
        val e: EndDraft = when (effectiveEnd() ?: return null) {
            EndKind.DAYS -> EndDraft.Days(days.trim().toIntOrNull() ?: return null)
            EndKind.COUNT -> EndDraft.Count(count.trim().toIntOrNull() ?: return null)
            EndKind.UNTIL -> EndDraft.Until(until ?: return null)
            EndKind.ONGOING -> EndDraft.Ongoing
        }
        return MedicationDraft(
            id = id, name = name.trim(), strength = strength.trim(), form = form, amountText = amount.trim(),
            unit = unit.trim(), instructions = instructions.trim(), colorArgb = color, rule = r, end = e, zoneId = zoneId,
            backfill = backfill || (!withHistory && rule == RuleKind.INTERVAL && firstMode == FirstDoseMode.JUST_TOOK),
            personId = personId, groupName = group.trim(),
        )
    }

    /** Errors the draft model can't express (unchosen options, unparsable numbers). Ordered by [Field]. */
    internal fun uiErrors(withHistory: Boolean, today: LocalDate): Map<Field, StringResource> {
        val out = mutableMapOf<Field, StringResource>()
        if (name.isBlank()) out[Field.NAME] = Res.string.ed_err_name
        if ((parseDecimal(amount) ?: 0.0) <= 0.0) out[Field.AMOUNT] = Res.string.ed_err_amount
        when (rule) {
            null -> out[Field.RULE] = Res.string.ed_err_rule
            RuleKind.INTERVAL -> {
                if (intervalMinutes() == null) out[Field.INTERVAL] = Res.string.ed_err_interval
                if (!withHistory && (firstMode == null || firstDate == null || firstTime == null)) out[Field.FIRST] = Res.string.ed_err_first
            }
            RuleKind.TIMES -> if (times.isEmpty()) out[Field.TIMES] = Res.string.ed_err_times
            RuleKind.PRN -> {
                val badMin = prnMinHours.isNotBlank() && (prnMinMinutes() ?: 0) <= 0
                val badMax = prnMax.isNotBlank() && parsePositiveInt(prnMax) == null
                if (badMin || badMax) out[Field.PRN] = Res.string.ed_err_prn
            }
        }
        if (withHistory && rule != null && rule != RuleKind.PRN && (nextDate == null || nextTime == null)) out[Field.NEXT] = Res.string.ed_err_next
        if (rule != null) {
            val start = startDateForEnd(withHistory, today)
            when (effectiveEnd()) {
                null -> out[Field.END] = Res.string.ed_err_end
                EndKind.DAYS -> if ((days.trim().toIntOrNull() ?: 0) !in 1..MAX_DAYS) out[Field.END] = Res.string.ed_err_days
                EndKind.COUNT -> if ((count.trim().toIntOrNull() ?: 0) !in 1..MAX_COUNT) out[Field.END] = Res.string.ed_err_count
                EndKind.UNTIL -> when {
                    until == null -> out[Field.END] = Res.string.ed_err_until
                    start != null && until < start -> out[Field.END] = Res.string.ed_err_until_before
                }
                EndKind.ONGOING -> {}
            }
        }
        return out.sortedByField()
    }
}

/** The map in [Field] order (the first entry is the first error on screen). */
internal fun <V> Map<Field, V>.sortedByField(): Map<Field, V> = entries.sortedBy { it.key.ordinal }.associate { it.key to it.value }

/** [EditorValues.uiErrors] plus the shared draft checks, in [Field] order; the UI's own message wins per field. */
internal fun editorErrors(v: EditorValues, draftErrors: List<DraftError>?, withHistory: Boolean, today: LocalDate): Map<Field, StringResource> {
    val out = v.uiErrors(withHistory, today).toMutableMap()
    draftErrors?.forEach { e ->
        val (f, res) = e.field()
        if (f !in out) out[f] = res
    }
    return out.sortedByField()
}

internal fun DraftError.field(): Pair<Field, StringResource> = when (this) {
    DraftError.NAME_BLANK -> Field.NAME to Res.string.ed_err_name
    DraftError.AMOUNT_INVALID -> Field.AMOUNT to Res.string.ed_err_amount
    DraftError.INTERVAL_RANGE -> Field.INTERVAL to Res.string.ed_err_interval
    DraftError.TIMES_EMPTY -> Field.TIMES to Res.string.ed_err_times
    DraftError.COUNT_RANGE -> Field.END to Res.string.ed_err_count
    DraftError.DAYS_RANGE -> Field.END to Res.string.ed_err_days
    DraftError.UNTIL_BEFORE_START -> Field.END to Res.string.ed_err_until_before
    DraftError.PRN_RANGE -> Field.PRN to Res.string.ed_err_prn
}

/**
 * Form values from a saved draft (editing). [today] is the start date of rules that have none;
 * [decimal1] formats a non-whole number of hours in the UI locale (DateTimeText.decimal1).
 */
internal fun MedicationDraft.toValues(today: LocalDate, decimal1: (Double) -> String): EditorValues {
    var v = EditorValues(
        name = name, strength = strength, form = form, amount = amountText, unit = unit,
        instructions = instructions, color = colorArgb, backfill = backfill, startDate = today,
    )
    v = when (val r = rule) {
        is RuleDraft.Interval -> {
            val chip = r.everyMinutes in IntervalChoices
            v.copy(
                rule = RuleKind.INTERVAL,
                everyMinutes = if (chip) r.everyMinutes else null,
                customInterval = !chip,
                customHours = if (chip) "" else (r.everyMinutes / 60).toString(),
                customMinutes = if (chip) "" else (r.everyMinutes % 60).toString(),
                firstMode = FirstDoseMode.PICK,
                firstDate = r.anchorDate,
                firstTime = r.anchorTime,
            )
        }
        is RuleDraft.Times -> v.copy(rule = RuleKind.TIMES, times = r.times.sorted(), startDate = r.startDate)
        is RuleDraft.AsNeeded -> v.copy(
            rule = RuleKind.PRN,
            prnMinHours = r.minIntervalMinutes?.let { hoursText(it, decimal1) } ?: "",
            prnMax = r.maxPerDay?.toString() ?: "",
        )
    }
    return when (val e = end) {
        is EndDraft.Days -> v.copy(end = EndKind.DAYS, days = e.days.toString())
        is EndDraft.Count -> v.copy(end = EndKind.COUNT, count = e.count.toString())
        is EndDraft.Until -> v.copy(end = EndKind.UNTIL, until = e.date)
        EndDraft.Ongoing -> v.copy(end = EndKind.ONGOING)
    }
}

private fun hoursText(minutes: Int, decimal1: (Double) -> String): String =
    if (minutes % 60 == 0) (minutes / 60).toString() else decimal1(minutes / 60.0)

/** Used only if the shared mapping is unavailable: a direct, lossless-enough mapping of the stored spec. */
internal fun fallbackDraft(med: MedicationEntity, spec: ScheduleSpec, fallbackZone: TimeZone): MedicationDraft {
    val tz = runCatching { TimeZone.of(spec.zoneId) }.getOrElse { fallbackZone }
    val rule = when (val r = spec.rule) {
        is ScheduleRule.Interval -> r.anchor.toLocalDateTime(tz).let { RuleDraft.Interval(it.date, it.time, r.everyMinutes) }
        is ScheduleRule.TimesOfDay -> RuleDraft.Times(r.startDate, r.times)
        is ScheduleRule.AsNeeded -> RuleDraft.AsNeeded(r.minIntervalMinutes, r.maxPerDay)
    }
    val end = when (val e = spec.end) {
        is EndCondition.DoseCount -> EndDraft.Count(e.count)
        is EndCondition.Days -> EndDraft.Days(e.days)
        is EndCondition.Until -> EndDraft.Until(e.date)
        EndCondition.Never -> EndDraft.Ongoing
    }
    val amount = med.doseAmount.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
    return MedicationDraft(
        id = med.id, name = med.name, strength = med.strength, form = med.form, amountText = amount, unit = med.doseUnit,
        instructions = med.instructions, colorArgb = med.colorArgb, rule = rule, end = end, zoneId = spec.zoneId, backfill = spec.backfill,
    )
}

/** Index into Res.array.ed_units for the unit a form usually uses, or null. */
internal fun defaultUnitIndex(form: MedForm): Int? = when (form) {
    MedForm.TABLET -> 0
    MedForm.CAPSULE -> 1
    MedForm.SUSPENSION, MedForm.SYRUP, MedForm.INJECTION -> 2
    MedForm.DROPS -> 3
    MedForm.INHALER -> 4
    MedForm.CREAM -> 6
    MedForm.OTHER -> null
}

// ---------------- loading and saving (no UI; unit-tested with FakeServices) ----------------

internal class Loaded(
    val med: MedicationEntity?,
    /** Scheduled doses of this medication (PRN rows excluded). */
    val history: List<DoseEntity>,
    val hasHistory: Boolean,
    val initial: EditorValues,
)

/** What the editor opens with: a new medication (first unused colour, or [prefill]) or [medId]'s saved values. */
internal suspend fun loadEditor(
    s: AppServices,
    medId: String?,
    prefill: EditorValues?,
    newFor: ViewFilter = ViewFilter.Everyone,
    decimal1: (Double) -> String,
): Loaded {
    val now = s.clock.now().toEpochMilliseconds()
    val zone = s.zone
    val today = dateOf(now, zone)
    if (medId == null) {
        val used = s.db.medications().all().mapNotNull { it.colorArgb }.toSet()
        val color = MedSwatches.firstOrNull { it !in used } ?: MedSwatches.first()
        val init = prefill?.let { it.copy(color = it.color ?: color) } ?: EditorValues(color = color, startDate = today)
        // Whose: a new course keeps the old one's person; else the filter's person, else the first person (the editor's
        // title names it, RT H5). Never a person that no longer exists.
        val live = s.repo.visiblePeople()
        val person = listOfNotNull(prefill?.personId, newFor.personIdOrNull).firstOrNull { id -> live.any { it.id == id } }
            ?: live.firstOrNull()?.id ?: PersonEntity.DEFAULT_ID
        val group = if (prefill != null) prefill.group else (newFor as? ViewFilter.Group)?.takeIf { it.personId == person }?.group ?: ""
        return Loaded(null, emptyList(), false, init.copy(personId = person, group = group))
    }
    val med = s.db.medications().byId(medId) ?: return Loaded(null, emptyList(), false, EditorValues(startDate = today))
    val spec = runCatching { s.repo.specOf(med) }.getOrNull()
    val draft = spec?.let { sp -> runCatching { MedicationDraft.from(med, sp) }.getOrElse { fallbackDraft(med, sp, zone) } }
    val history = s.db.doses().forMedication(med.id).filterNot(::isPrnDose)
    val hasHistory = history.any { it.status != DoseStatus.PLANNED || it.plannedAt <= now }
    val nextPlanned = history.filter { it.status == DoseStatus.PLANNED && it.plannedAt > now }.minOfOrNull { it.plannedAt }
    // An undecodable schedule: keep the "what", let the user re-enter the "when".
    val base = draft?.toValues(today, decimal1) ?: EditorValues(
        name = med.name, strength = med.strength, form = med.form,
        amount = amountText(med.doseAmount, "").trim(), unit = med.doseUnit,
        instructions = med.instructions, color = med.colorArgb, startDate = today,
    )
    val next = nextPlanned?.let { dateOf(it, zone) to timeOf(it, zone) } ?: nextRoundHour(now, zone).let { it.date to it.time }
    return Loaded(med, history, hasHistory, base.copy(nextDate = next.first, nextTime = next.second, personId = med.personId, group = med.groupName))
}

/**
 * Writes the editor's result. [med] null = a new medication. Only the "what" changed ([scheduleChanged] false on an
 * existing one): the stored schedule is kept byte-for-byte. Throws on failure (the caller shows "Could not save").
 */
internal suspend fun saveEditor(
    s: AppServices,
    med: MedicationEntity?,
    draft: MedicationDraft,
    v: EditorValues,
    nextMs: Long?,
    scheduleChanged: Boolean,
) {
    val repo = s.repo
    // v0.7: an existing medicine keeps its CURRENT person (a move, or a sync, may have changed it while the editor was
    // open: saving the loaded copy would move it back with a fresh person stamp). The group changes only if edited.
    val cur = med?.let { s.db.medications().byId(it.id) } ?: med
    val group = if (med != null && v.group.trim() == med.groupName.trim()) cur?.groupName ?: med.groupName else v.group.trim()
    if (med != null && !scheduleChanged) {
        repo.saveMedication(
            med.copy(
                name = draft.name, strength = draft.strength, form = draft.form,
                doseAmount = parseDecimal(v.amount) ?: med.doseAmount, doseUnit = draft.unit,
                instructions = draft.instructions, colorArgb = draft.colorArgb,
                personId = cur?.personId ?: med.personId, groupName = group,
            )
        )
        return
    }
    val history = med?.let { m -> s.db.doses().forMedication(m.id).filterNot(::isPrnDose) } ?: emptyList()
    val owned = if (med != null) draft.copy(personId = cur?.personId ?: med.personId, groupName = group) else draft
    val entity = owned.toEntity(
        existing = med, history = history,
        nextDoseAt = nextMs?.let { Instant.fromEpochMilliseconds(it) },
        newId = { repo.newId() }, nowMs = repo.nowMs(),
    )
    repo.saveMedication(entity)
    if (med == null && v.rule == RuleKind.INTERVAL && v.firstMode == FirstDoseMode.JUST_TOOK) {
        val at = v.firstDoseMs(s.zone)
        if (at != null) repo.take(DoseEntity.idFor(entity.id, at), at)
    }
}

/** The values a NEW course opens with after the old one was stopped ("Start a new course"). */
internal fun EditorValues.asNewCourse(nowMs: Long, zone: TimeZone): EditorValues {
    val nd = nextDate
    val nt = nextTime
    val start = if (nd != null && nt != null) nd to nt else nextRoundHour(nowMs, zone).let { it.date to it.time }
    return copy(
        firstMode = FirstDoseMode.PICK, firstDate = start.first, firstTime = start.second,
        startDate = start.first, backfill = false, nextDate = null, nextTime = null,
    )
}

package com.hazzatur.dosis.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.ui.meds.isPrnDose
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

data class DoseItem(
    val dose: DoseEntity,
    val med: MedicationEntity,
    val state: DoseState,
)

/**
 * One Today card: the doses of ONE person planned at [plannedAt] (v0.7, RT C1: never a card spanning two people, so its
 * "Take all" can only log that person's doses). [personId] = the medicines' person (possibly unknown here: "?").
 */
data class Slot(
    val plannedAt: Long,
    val items: List<DoseItem>,
    val personId: String = items.firstOrNull()?.med?.personId ?: PersonEntity.DEFAULT_ID,
) {
    val pending get() = items.filter { it.state == DoseState.DUE || it.state == DoseState.OVERDUE || it.state == DoseState.UPCOMING }

    /** What "Take all" logs: exactly the doses this card shows as due now (never a superseded one). */
    val takeAllIds: List<String> get() = items.filter { it.state == DoseState.DUE || it.state == DoseState.OVERDUE }.map { it.dose.id }

    /** Stable key for lists: time + person. */
    val key: String get() = "$plannedAt-$personId"
}

/** An as-needed medicine on Today. Times are epoch ms. */
data class PrnItem(
    val med: MedicationEntity,
    val minIntervalMinutes: Int?,
    val maxPerDay: Int?,
    val lastTakenAt: Long?,
    val takenLast24h: Int,
    /** When the guard would stop warning, if it would warn now. */
    val nextAllowedAt: Long?,
)

/** Something taken in the last 24 h (any medicine). */
data class RecentTaken(val med: MedicationEntity, val at: Long)

data class TodayUi(
    val loaded: Boolean = false,
    /** Set by the ViewModel from AppServices.clock; the defaults are never shown (the screen waits for [loaded]). */
    val now: Long = 0L,
    val today: LocalDate = LocalDate(1970, 1, 1),
    /** Earlier doses never logged and already superseded: back-fill only. */
    val notLogged: List<Slot> = emptyList(),
    /** Slots with a dose due now. */
    val dueNow: List<Slot> = emptyList(),
    /** All of today's slots. */
    val todaySlots: List<Slot> = emptyList(),
    /** The first time after today (preview): one card per person at that time. */
    val nextSlots: List<Slot> = emptyList(),
    val isolation: InstructionEntity? = null,
    val followUp: AppointmentEntity? = null,
    /** Every current isolation / upcoming appointment (the filter picks the person's first). */
    val isolations: List<InstructionEntity> = emptyList(),
    val followUps: List<AppointmentEntity> = emptyList(),
    val questions: List<InstructionEntity> = emptyList(),
    val hasMedications: Boolean = false,
    /** Active as-needed medicines (empty = no "As needed" card). */
    val prn: List<PrnItem> = emptyList(),
    /** Everything taken in the last 24 h, newest first (to spot the same ingredient twice). Per person when 2+ people. */
    val recent24h: List<RecentTaken> = emptyList(),
    // ----- v0.7 people (plan-final §6); defaults = one person, everything shown -----
    val people: PeopleInfo = PeopleInfo(),
    /** The filter in effect (see [PeopleInfo.effective]). */
    val filter: ViewFilter = ViewFilter.Everyone,
    /** Due / overdue / not-logged doses the filter hides (muted people included): `filter_hidden_due`. */
    val hiddenDue: Int = 0,
    /** What rings here (the same RingScope the reminders read). Cards of people outside it show "Doesn't ring here". */
    val ringScope: RingScope = RingScope.ALL,
    /** `today_banner_muted`: visible people muted on this device (empty when nobody, or everybody, is). */
    val mutedPeople: List<PersonEntity> = emptyList(),
) {
    /** First slot after today (kept for v0.6 callers). */
    val nextSlot: Slot? get() = nextSlots.firstOrNull()

    /** 2+ people: per-person headers, badges and texts. One person: Today looks exactly like v0.6. */
    val multiple: Boolean get() = people.multiple

    fun rings(slot: Slot): Boolean = ringScope.ringsFor(slot.personId)
}

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(private val services: AppServices) : ViewModel() {
    private val zone: TimeZone get() = services.zone
    private fun nowMs(): Long = services.clock.now().toEpochMilliseconds()

    private val ticker = flow {
        while (true) {
            emit(nowMs())
            delay(30_000)
        }
    }

    private val dayFlow = ticker.map { dateOf(it, zone) }.distinctUntilChanged()

    private val dosesFlow = dayFlow.flatMapLatest { day ->
        val from = day.plus(-4, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        val to = day.plus(4, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        services.db.doses().observeRange(from, to)
    }

    private val everyoneFlow = services.repo.observeEveryone().catch { emit(listOf(PersonEntity.DEFAULT)) }

    private val settingsFlow = services.settings.flow.catch { emit(AppSettings()) }

    /**
     * The device's ring scope, re-read whenever something it depends on may have changed (settings, sync status,
     * people) and every 30 s (sync freshness). `currentRingScope` never throws (fail-open = everyone).
     */
    private val scopeFlow = combine(
        ticker,
        settingsFlow,
        services.sync?.status ?: flowOf(null),
        everyoneFlow,
    ) { _, _, _, _ -> Unit }.map { services.repo.currentRingScope() }.distinctUntilChanged()

    private val baseFlow = combine(
        ticker,
        dosesFlow,
        services.db.medications().observeAll(),
        services.db.instructions().observeAll(),
        services.db.appointments().observeAll(),
    ) { tick, doses, meds, instructions, appts ->
        // The ticker only drives the periodic refresh. Use the real clock: a dose logged a moment ago
        // must count immediately, or the as-needed card would show stale "0 of N in 24 h" for up to 30 s.
        buildTodayUi(maxOf(tick, nowMs()), zone, doses, meds, instructions, appts) { services.repo.specOf(it) } to meds
    }

    val ui: StateFlow<TodayUi> = combine(baseFlow, everyoneFlow, settingsFlow, scopeFlow) { (base, meds), everyone, settings, scope ->
        withPeople(base, PeopleInfo(everyone, meds), settings.viewFilter, scope)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayUi())

    /** Remember the view filter on this device (never read by reminders). */
    fun setFilter(f: ViewFilter) = viewModelScope.launch { runCatching { services.settings.setViewFilter(f.encode()) } }

    // ----- actions (each returns what is needed for Undo) -----

    /** Minutes until next dose of same med if taking [item] now would be too close; else null. */
    suspend fun tooCloseWarning(item: DoseItem): Long? {
        val same = services.db.doses().forMedication(item.med.id)
        return DoseLogic.tooCloseToNextWarning(item.dose, same, nowMs())
    }

    fun take(item: DoseItem, atMs: Long = nowMs(), onDone: (List<DoseEntity>) -> Unit = {}) =
        viewModelScope.launch { onDone(takeNow(item, atMs)) }

    fun skip(item: DoseItem, onDone: (List<DoseEntity>) -> Unit = {}) = viewModelScope.launch { onDone(skipNow(item)) }

    fun unknown(item: DoseItem, onDone: (List<DoseEntity>) -> Unit = {}) = viewModelScope.launch { onDone(unknownNow(item)) }

    fun takeAll(slot: Slot, onDone: (List<DoseEntity>) -> Unit = {}) = viewModelScope.launch { onDone(takeAllNow(slot) ?: emptyList()) }

    /** Back-fill: every unlogged dose in the slot taken on time. */
    fun allOnTime(slot: Slot, onDone: (List<DoseEntity>) -> Unit = {}) = viewModelScope.launch { onDone(allOnTimeNow(slot)) }

    fun undo(previous: List<DoseEntity>) = viewModelScope.launch { undoNow(previous) }

    fun answerQuestion(q: InstructionEntity) = viewModelScope.launch {
        services.repo.saveInstruction(q.copy(done = true))
    }

    /** Quick-add from Today: saved exactly like Care plan's quick-add (a QUESTION instruction, stamped by the repository). */
    fun addQuestion(text: String, personId: String = PersonEntity.DEFAULT_ID, onDone: (Boolean) -> Unit = {}) =
        viewModelScope.launch { onDone(addQuestionNow(text, personId)) }

    // ----- the same actions as suspend functions (what the launchers above run; tests call them directly) -----

    internal suspend fun takeNow(item: DoseItem, atMs: Long = nowMs()): List<DoseEntity> {
        services.repo.take(item.dose.id, atMs)
        return listOf(item.dose)
    }

    internal suspend fun skipNow(item: DoseItem): List<DoseEntity> {
        services.repo.skip(item.dose.id)
        return listOf(item.dose)
    }

    internal suspend fun unknownNow(item: DoseItem): List<DoseEntity> {
        services.repo.markUnknown(item.dose.id)
        return listOf(item.dose)
    }

    /**
     * "Take all" on one card (RT C1): logs exactly the ids this card shows as due, through `takeShown` (one transaction,
     * no device scope, never two people). Never `takeAllInSlot`: that is the slot's, not the card's.
     * @return previous rows for Undo; `[]` = already logged; null = refused (ids of 2+ people; nothing written).
     */
    internal suspend fun takeAllNow(slot: Slot): List<DoseEntity>? = services.repo.takeShown(slot.takeAllIds)

    internal suspend fun allOnTimeNow(slot: Slot): List<DoseEntity> {
        val prev = slot.items.filter { it.state == DoseState.NOT_LOGGED }
        prev.forEach { services.repo.take(it.dose.id, it.dose.plannedAt) }
        return prev.map { it.dose }
    }

    internal suspend fun undoNow(previous: List<DoseEntity>) = services.repo.restore(previous)

    internal suspend fun addQuestionNow(text: String, personId: String = PersonEntity.DEFAULT_ID): Boolean = runCatching {
        services.repo.saveInstruction(
            InstructionEntity(
                id = services.repo.newId(), kind = InstructionKind.QUESTION, text = text, updatedAt = 0, updatedBy = "",
                personId = personId,
            ),
        )
    }.isSuccess
}

// ----- pure logic (no clock, no database: everything comes in as values) -----

internal fun dateOf(ms: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(zone).date

/**
 * Everything Today shows, from the rows in the ±4-day window. As-needed rows are ad-hoc logs, not slots: they stay
 * out of the schedule logic and only feed the "As needed" card and the 24 h list.
 */
internal fun buildTodayUi(
    now: Long,
    zone: TimeZone,
    doses: List<DoseEntity>,
    meds: List<MedicationEntity>,
    instructions: List<InstructionEntity>,
    appts: List<AppointmentEntity>,
    specOf: (MedicationEntity) -> ScheduleSpec,
): TodayUi {
    val medById = meds.associateBy { it.id }
    val allDoses = doses
    // As-needed rows are ad-hoc logs, not slots: keep them out of the schedule logic.
    val scheduled = allDoses.filterNot(::isPrnDose)
    val states = scheduled.groupBy { it.medicationId }.flatMap { (_, l) -> DoseLogic.classify(l, now).entries }
        .associate { it.key to it.value }
    val items = scheduled.mapNotNull { d ->
        val m = medById[d.medicationId] ?: return@mapNotNull null
        DoseItem(d, m, states[d.id] ?: DoseState.UPCOMING)
    }
    // One card per (time, person): RT C1 / DECIDED 5.
    fun slots(list: List<DoseItem>) = list.groupBy { it.dose.plannedAt to it.med.personId }.entries
        .sortedWith(compareBy({ it.key.first }, { it.key.second })) // person display order: withPeople
        .map { (k, l) -> Slot(k.first, l.sortedBy { it.med.name.lowercase() }, k.second) }

    val today = dateOf(now, zone)
    val dayStart = today.atStartOfDayIn(zone).toEpochMilliseconds()
    val dayEnd = today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()

    val notLogged = slots(items.filter { it.state == DoseState.NOT_LOGGED })
    val dueNow = slots(items.filter { it.state == DoseState.DUE || it.state == DoseState.OVERDUE })
    val todaySlots = slots(items.filter { it.dose.plannedAt in dayStart until dayEnd })
    val later = slots(items.filter { it.dose.plannedAt >= dayEnd })
    val nextSlots = later.takeWhile { it.plannedAt == later.first().plannedAt }

    val todayIso = today.toString()
    val isolation = instructions.firstOrNull {
        it.kind == InstructionKind.ISOLATION && it.endDate != null && it.endDate!! >= todayIso
    }
    val followUp = appts.firstOrNull { it.date >= todayIso }
    val isolations = instructions.filter { it.kind == InstructionKind.ISOLATION && it.endDate != null && it.endDate!! >= todayIso }
    val followUps = appts.filter { it.date >= todayIso }
    val questions = instructions.filter { it.kind == InstructionKind.QUESTION && !it.done }

    val dayMs = 24.hours.inWholeMilliseconds
    val taken = allDoses.filter { it.status == DoseStatus.TAKEN }
    val recent = taken.mapNotNull { d ->
        val at = d.actualAt ?: d.plannedAt
        val m = medById[d.medicationId] ?: return@mapNotNull null
        if (at in (now - dayMs)..now) RecentTaken(m, at) else null
    }.sortedByDescending { it.at }
    val prn = meds.filter { it.stoppedAt == null }.mapNotNull { m ->
        val spec = runCatching { specOf(m) }.getOrNull() ?: return@mapNotNull null
        val rule = spec.rule as? ScheduleRule.AsNeeded ?: return@mapNotNull null
        val end = spec.end
        if (end is EndCondition.Until && end.date < today) return@mapNotNull null
        val mine = taken.filter { it.medicationId == m.id }.map { it.actualAt ?: it.plannedAt }.filter { it <= now }.sorted()
        prnItem(m, rule, mine, now)
    }.sortedBy { it.med.name.lowercase() }

    return TodayUi(
        loaded = true, now = now, today = today,
        notLogged = notLogged, dueNow = dueNow, todaySlots = todaySlots, nextSlots = nextSlots,
        isolation = isolation, followUp = followUp, questions = questions,
        isolations = isolations, followUps = followUps,
        hasMedications = meds.isNotEmpty(),
        prn = prn, recent24h = recent,
    )
}

/**
 * Applies the people view to [base] (pure; plan-final §6): cards re-ordered by person, the filter (cards, as-needed,
 * questions, isolation / follow-up), the hidden-due count, the ring scope for "Doesn't ring here" and the muted banner.
 * Filters only hide; they never change what rings or what a Take writes.
 */
internal fun withPeople(base: TodayUi, people: PeopleInfo, storedFilter: String, scope: RingScope): TodayUi {
    val filter = people.effective(storedFilter)
    fun ordered(slots: List<Slot>) = slots.sortedWith(compareBy({ it.plannedAt }, { people.order(it.personId) }, { it.personId }))
    fun filtered(slots: List<Slot>) = ordered(slots).mapNotNull { s ->
        val keep = s.items.filter { filter.shows(it.med) }
        if (keep.isEmpty()) null else s.copy(items = keep)
    }
    val needsLogging = setOf(DoseState.DUE, DoseState.OVERDUE, DoseState.NOT_LOGGED)
    val hidden = (base.notLogged + base.dueNow).flatMap { it.items }
        .filter { it.state in needsLogging && !filter.shows(it.med) }
        .distinctBy { it.dose.id }.size
    val pid = filter.personIdOrNull
    return base.copy(
        notLogged = filtered(base.notLogged),
        dueNow = filtered(base.dueNow),
        todaySlots = filtered(base.todaySlots),
        nextSlots = filtered(base.nextSlots),
        prn = base.prn.filter { filter.shows(it.med) },
        // The same-ingredient list is the PERSON's (any group): a group filter must not hide a stacked dose.
        recent24h = base.recent24h.filter { filter.showsPerson(it.med.personId) },
        questions = base.questions.filter { filter.showsPerson(it.personId) },
        isolation = if (pid == null) base.isolation else base.isolations.firstOrNull { it.personId == pid },
        followUp = if (pid == null) base.followUp else base.followUps.firstOrNull { it.personId == pid },
        people = people,
        filter = filter,
        hiddenDue = hidden,
        ringScope = scope,
        mutedPeople = mutedBannerPeople(scope, people.visible),
    )
}

/**
 * The "As needed" card's line for [m]: [takenAt] = its TAKEN times up to [now], ascending. [PrnItem.nextAllowedAt]
 * is when neither the minimum spacing nor the 24 h maximum would warn any more (null when it would not warn now).
 */
internal fun prnItem(m: MedicationEntity, rule: ScheduleRule.AsNeeded, takenAt: List<Long>, now: Long): PrnItem {
    val dayMs = 24.hours.inWholeMilliseconds
    val last = takenAt.lastOrNull()
    val window = takenAt.filter { it > now - dayMs }
    val byMin = if (last != null && rule.minIntervalMinutes != null) last + rule.minIntervalMinutes!! * 60_000L else null
    val byMax = if (rule.maxPerDay != null && window.size >= rule.maxPerDay!!) window[window.size - rule.maxPerDay!!] + dayMs else null
    val next = listOfNotNull(byMin, byMax).maxOrNull()?.takeIf { it > now }
    return PrnItem(m, rule.minIntervalMinutes, rule.maxPerDay, last, window.size, next)
}

/**
 * "Took it at…" for a back-filled dose planned at [plannedAt]: [hour]:[minute] on the planned day; a time more than
 * 2 h before the planned one most likely means the next day. Never later than [now].
 */
internal fun backfillTakenAt(plannedAt: Long, hour: Int, minute: Int, now: Long, zone: TimeZone): Long {
    val planned = Instant.fromEpochMilliseconds(plannedAt)
    val p = planned.toLocalDateTime(zone)
    // Seconds stay those of the planned time (v0.4: ZonedDateTime.withHour().withMinute()).
    var t = LocalDateTime(p.date, LocalTime(hour, minute, p.second, p.nanosecond)).toInstant(zone)
    if (t < planned - 2.hours) t = t.plus(1, DateTimeUnit.DAY, zone)
    return t.toEpochMilliseconds().coerceAtMost(now)
}

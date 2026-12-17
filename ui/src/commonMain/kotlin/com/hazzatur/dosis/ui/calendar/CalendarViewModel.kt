package com.hazzatur.dosis.ui.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.ui.today.PeopleInfo
import com.hazzatur.dosis.ui.today.shows
import com.hazzatur.dosis.shared.db.AppointmentEntity
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.ui.meds.isPrnDose
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import kotlin.time.Instant

enum class CalMode { DAY, WEEK, MONTH, YEAR }

/** Summary of one day, used by week/month/year cells. Not a score: just what happened. */
enum class DayKind {
    /** No doses that day. */
    NONE,
    /** Only future doses. */
    PLANNED,
    /** Every dose that is due so far was taken. */
    ALL_TAKEN,
    /** Some taken, some skipped / not logged / unsure. */
    PARTIAL,
    /** Doses were due but none were taken. */
    NONE_TAKEN,
}

/** [total]/[taken]/[dueSoFar] count scheduled doses only; [prn] = as-needed doses logged that day. */
data class DaySummary(val date: LocalDate, val total: Int, val taken: Int, val dueSoFar: Int, val kind: DayKind, val prn: Int = 0)

/** How bad a day looks, for the "worst of any person" rule (v0.7): NONE < PLANNED < ALL_TAKEN < PARTIAL < NONE_TAKEN. */
internal val DayKind.severity: Int get() = when (this) {
    DayKind.NONE -> 0
    DayKind.PLANNED -> 1
    DayKind.ALL_TAKEN -> 2
    DayKind.PARTIAL -> 3
    DayKind.NONE_TAKEN -> 4
}

/**
 * A day's colour with several people (plan-final §6, UX 2.4): each person's own kind, then the worst, so one child's
 * missed doses are never averaged away by another's taken ones ("3 of 5" would read "Some taken"). With one person
 * this equals [kindOf] of the whole day.
 */
internal fun worstKind(byPerson: Collection<DoseLogic.DayTally>): DayKind =
    byPerson.map(::kindOf).maxByOrNull { it.severity } ?: DayKind.NONE

internal fun kindOf(t: DoseLogic.DayTally): DayKind = when {
    t.total == 0 -> DayKind.NONE
    t.due == 0 -> DayKind.PLANNED
    t.taken == t.due -> DayKind.ALL_TAKEN
    t.taken == 0 -> DayKind.NONE_TAKEN
    else -> DayKind.PARTIAL
}

data class CalendarData(
    val mode: CalMode,
    val anchor: LocalDate,
    val from: LocalDate,
    val toExclusive: LocalDate,
    val doses: List<Pair<DoseEntity, DoseState>> = emptyList(),
    val meds: Map<String, MedicationEntity> = emptyMap(),
    val vitals: List<VitalEntity> = emptyList(),
    val appointments: List<AppointmentEntity> = emptyList(),
    val days: Map<LocalDate, DaySummary> = emptyMap(),
    val weekStart: DayOfWeek = DayOfWeek.MONDAY,
    /** v0.7: who exists (labels, the filter row) and the filter in effect (a VIEW choice, shared with Today). */
    val people: PeopleInfo = PeopleInfo(),
    val filter: ViewFilter = ViewFilter.Everyone,
)

/** [date] itself if it is a [weekStart], else the closest earlier one (TemporalAdjusters.previousOrSame). */
internal fun startOfWeek(date: LocalDate, weekStart: DayOfWeek): LocalDate =
    date.minus(leadingBlanks(date, weekStart), DateTimeUnit.DAY)

/** Empty cells before [first] in a week row that starts on [weekStart] (Year view's mini months). */
internal fun leadingBlanks(first: LocalDate, weekStart: DayOfWeek): Int = (first.dayOfWeek.isoDayNumber - weekStart.isoDayNumber + 7) % 7

/** The days [mode] shows around [anchor]: [from, toExclusive). Month includes the 6-week grid's leading/trailing days. */
internal fun calendarRange(mode: CalMode, anchor: LocalDate, weekStart: DayOfWeek): Pair<LocalDate, LocalDate> = when (mode) {
    CalMode.DAY -> anchor to anchor.plus(1, DateTimeUnit.DAY)
    CalMode.WEEK -> startOfWeek(anchor, weekStart).let { it to it.plus(7, DateTimeUnit.DAY) }
    CalMode.MONTH -> startOfWeek(LocalDate(anchor.year, anchor.month, 1), weekStart).let { it to it.plus(42, DateTimeUnit.DAY) }
    CalMode.YEAR -> LocalDate(anchor.year, 1, 1) to LocalDate(anchor.year + 1, 1, 1)
}

/** One step back/forward in [mode] (month/year steps clamp the day, like java.time plusMonths/plusYears). */
internal fun stepAnchor(mode: CalMode, anchor: LocalDate, dir: Int): LocalDate = when (mode) {
    CalMode.DAY -> anchor.plus(dir, DateTimeUnit.DAY)
    CalMode.WEEK -> anchor.plus(dir * 7, DateTimeUnit.DAY)
    CalMode.MONTH -> anchor.plus(dir, DateTimeUnit.MONTH)
    CalMode.YEAR -> anchor.plus(dir, DateTimeUnit.YEAR)
}

internal fun startMs(d: LocalDate, zone: TimeZone): Long = d.atStartOfDayIn(zone).toEpochMilliseconds()

internal fun dayOf(epochMs: Long, zone: TimeZone): LocalDate = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone).date

/**
 * Builds what the calendar shows for [from, to). [doses] may include neighbours (classification needs them: a dose is
 * "not logged" only once the next one is due); only those planned inside the range are kept.
 */
internal fun buildCalendarData(
    mode: CalMode, anchor: LocalDate, from: LocalDate, to: LocalDate, weekStart: DayOfWeek,
    doses: List<DoseEntity>, meds: List<MedicationEntity>, vitals: List<VitalEntity>, appts: List<AppointmentEntity>,
    nowMs: Long, zone: TimeZone,
    people: PeopleInfo = PeopleInfo(everyone = listOf(PersonEntity.DEFAULT), meds = meds),
    storedFilter: String = "",
): CalendarData {
    val filter = people.effective(storedFilter)
    val medById = meds.associateBy { it.id }
    // The filter hides other people's doses, vitals and appointments (a dose of an unknown medicine shows only in Everyone).
    val shown = if (filter == ViewFilter.Everyone) doses else doses.filter { d -> medById[d.medicationId]?.let { filter.shows(it) } == true }
    // As-needed logs are not part of any schedule: excluded from classification and day ratios.
    val scheduled = shown.filterNot(::isPrnDose)
    val states = scheduled.groupBy { it.medicationId }.flatMap { DoseLogic.classify(it.value, nowMs).entries }.associate { it.key to it.value }
    val fromMs = startMs(from, zone)
    val toMs = startMs(to, zone)
    val inRange = shown.filter { it.plannedAt >= fromMs && it.plannedAt < toMs }
        .map { it to if (isPrnDose(it)) DoseState.TAKEN else (states[it.id] ?: DoseState.UPCOMING) }
    // DoseLogic.tally keeps as-needed logs out of the day's ratio (tested in shared: DoseSnapshotTest).
    val days = inRange.groupBy { dayOf(it.first.plannedAt, zone) }
        .mapValues { (date, list) ->
            val byPerson = list.groupBy { medById[it.first.medicationId]?.personId }.values.map { DoseLogic.tally(it) }
            DoseLogic.tally(list).let { t -> DaySummary(date, t.total, t.taken, t.due, worstKind(byPerson), t.asNeededTaken) }
        }
        .filterValues { it.total > 0 || it.prn > 0 }
    val pid = filter.personIdOrNull
    return CalendarData(
        mode, anchor, from, to, inRange, medById,
        vitals.filter { pid == null || it.personId == pid },
        appts.filter { it.date >= from.toString() && it.date < to.toString() && (pid == null || it.personId == pid) },
        days, weekStart, people, filter,
    )
}

/**
 * @param weekStart first day of the week for the UI locale (DateTimeText.firstDayOfWeek). The screen keeps it current
 *   with [setWeekStart], since this ViewModel outlives a locale change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val services: AppServices, weekStart: DayOfWeek = DayOfWeek.MONDAY) : ViewModel() {
    private val zone get() = services.zone
    private val weekStart = MutableStateFlow(weekStart)

    fun setWeekStart(day: DayOfWeek) { weekStart.value = day }

    val mode = MutableStateFlow(CalMode.WEEK)
    val anchor = MutableStateFlow(services.clock.todayIn(zone))

    private fun ms(d: LocalDate) = startMs(d, zone)

    private val everyoneFlow = services.repo.observeEveryone().catch { emit(listOf(PersonEntity.DEFAULT)) }
    private val filterFlow = services.settings.flow.map { it.viewFilter }.catch { emit("") }.distinctUntilChanged()

    /** The view filter is remembered per device and shared with Today (never read by reminders). */
    fun setFilter(f: ViewFilter) = viewModelScope.launch { runCatching { services.settings.setViewFilter(f.encode()) } }

    val data: StateFlow<CalendarData?> = combine(mode, anchor, this.weekStart) { m, a, w -> Triple(m, a, w) }
        .flatMapLatest { (m, a, w) ->
            val (from, to) = calendarRange(m, a, w)
            // Classification needs neighbours: a dose is "not logged" only once the next one is due.
            val padFrom = ms(from.minus(2, DateTimeUnit.DAY)); val padTo = ms(to.plus(2, DateTimeUnit.DAY))
            val db = services.db
            combine(
                db.doses().observeRange(padFrom, padTo),
                db.medications().observeAll(),
                db.vitals().observeRange(ms(from), ms(to)),
                db.appointments().observeAll(),
                combine(everyoneFlow, filterFlow) { e, f -> e to f },
            ) { doses, meds, vitals, appts, (everyone, filter) ->
                buildCalendarData(
                    m, a, from, to, w, doses, meds, vitals, appts, services.clock.now().toEpochMilliseconds(), zone,
                    PeopleInfo(everyone, meds), filter,
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMode(m: CalMode) { mode.value = m }
    fun goTo(date: LocalDate, m: CalMode? = null) { anchor.value = date; if (m != null) mode.value = m }
    fun today() { anchor.value = services.clock.todayIn(zone) }
    fun step(dir: Int) { anchor.value = stepAnchor(mode.value, anchor.value, dir) }
}

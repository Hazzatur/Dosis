package com.hazzatur.dosis.shared.schedule

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Pure function: turns a [ScheduleSpec] into planned dose instants.
 *
 * Finite courses produce their whole list. Open-ended schedules ([EndCondition.Never])
 * produce instants up to [horizonEnd].
 *
 * [ScheduleSpec.effectiveFrom]: instants before it are not produced, and they do NOT use up a
 * [EndCondition.DoseCount] / interval [EndCondition.Days] budget: after an edit or a resume the count
 * holds the REMAINING doses from effectiveFrom on (see [reanchor]). Calendar ends (Until, Days of a
 * times-of-day rule) stay calendar-based.
 */
object DoseExpander {

    /** Hard cap so a bad spec can never generate an unbounded list. */
    const val MAX_DOSES = 5_000

    fun expand(spec: ScheduleSpec, horizonEnd: Instant): List<Instant> {
        val zone = TimeZone.of(spec.zoneId)
        return when (val rule = spec.rule) {
            is ScheduleRule.AsNeeded -> emptyList()
            is ScheduleRule.Interval -> expandInterval(rule, spec.end, zone, horizonEnd, spec.effectiveFrom)
            is ScheduleRule.TimesOfDay -> expandTimes(rule, spec.end, zone, horizonEnd, spec.effectiveFrom)
        }
    }

    /** Total number of doses in the course, or null if open-ended. */
    fun courseSize(spec: ScheduleSpec): Int? = when (spec.end) {
        EndCondition.Never -> null
        else -> if (spec.rule is ScheduleRule.AsNeeded) null
        else expand(spec, Instant.DISTANT_FUTURE).size
    }

    private fun expandInterval(
        rule: ScheduleRule.Interval, end: EndCondition, zone: TimeZone, horizonEnd: Instant, from: Instant?,
    ): List<Instant> {
        val step = rule.everyMinutes.minutes
        val maxCount: Int? = when (end) {
            is EndCondition.DoseCount -> end.count
            // "every 8 h for 5 days" = 5*24/8 = 15 doses, the way pharmacists count it.
            is EndCondition.Days -> ((end.days * 1440L) / rule.everyMinutes).toInt().coerceAtLeast(1)
            else -> null
        }
        val untilExclusive: Instant? = (end as? EndCondition.Until)
            ?.let { it.date.plus(DatePeriod(days = 1)).atStartOfDayIn(zone) }
        val out = ArrayList<Instant>()
        var t = rule.anchor
        if (from != null && from > t) {
            // Skip whole steps before effectiveFrom without counting them.
            val stepMs = rule.everyMinutes * 60_000L
            val k = (from.toEpochMilliseconds() - t.toEpochMilliseconds() + stepMs - 1) / stepMs
            t += (k * rule.everyMinutes).minutes
        }
        while (out.size < MAX_DOSES) {
            if (maxCount != null && out.size >= maxCount) break
            if (untilExclusive != null && t >= untilExclusive) break
            if (maxCount == null && untilExclusive == null && t > horizonEnd) break
            out += t
            t += step
        }
        return out
    }

    private fun expandTimes(
        rule: ScheduleRule.TimesOfDay, end: EndCondition, zone: TimeZone, horizonEnd: Instant, from: Instant?,
    ): List<Instant> {
        val times = rule.times.distinct().sorted()
        val lastDate = when (end) {
            is EndCondition.Days -> rule.startDate.plus(DatePeriod(days = end.days - 1))
            is EndCondition.Until -> end.date
            else -> null
        }
        val maxCount = (end as? EndCondition.DoseCount)?.count
        val out = ArrayList<Instant>()
        var date = rule.startDate
        if (from != null) {
            // Jump close to effectiveFrom (one day early covers any zone offset); earlier days produce nothing.
            val fromDate = from.toLocalDateTime(zone).date.minus(DatePeriod(days = 1))
            if (fromDate > date) date = fromDate
        }
        var guardDays = 0
        while (out.size < MAX_DOSES && guardDays < 366 * 20) {
            if (lastDate != null && date > lastDate) break
            for (time in times) {
                if (maxCount != null && out.size >= maxCount) return out
                // toInstant resolves DST gaps by shifting forward, overlaps to the earlier offset.
                val instant = LocalDateTime(date, time).toInstant(zone)
                if (from != null && instant < from) continue
                if (lastDate == null && maxCount == null && instant > horizonEnd) return out
                out += instant
            }
            date = date.plus(DatePeriod(days = 1))
            guardDays++
        }
        return out
    }

    /** Default rolling horizon for open-ended schedules. */
    val OPEN_ENDED_HORIZON = 30.days

    /**
     * The planned dose instants (epoch ms) a medication row implies (merge rule 6). A pure function
     * of the medication row, so every device derives the same set:
     *  - [spec] expanded up to [horizonEnd] (only matters for open-ended schedules), from effectiveFrom on;
     *  - nothing after [stoppedAt];
     *  - with `backfill == false`, nothing before [createdAt];
     *  - empty if [deleted].
     */
    fun plannedFor(
        spec: ScheduleSpec, createdAt: Long, stoppedAt: Long?, deleted: Boolean, horizonEnd: Instant,
    ): List<Long> {
        if (deleted) return emptyList()
        val stop = stoppedAt ?: Long.MAX_VALUE
        val notBefore = if (spec.backfill) Long.MIN_VALUE else createdAt
        return expand(spec, horizonEnd).map { it.toEpochMilliseconds() }.filter { it in notBefore..stop }
    }

    /**
     * Re-anchor a schedule so it takes effect at [at] (rules 7 and 8: edit with history, resume):
     *  - `effectiveFrom = at`; an Interval rule is re-anchored at [at];
     *  - a DoseCount / Days end becomes `DoseCount(remaining)`: the course total minus the doses before
     *    [at] in the current segment that are logged (TAKEN/SKIPPED/UNKNOWN) or were due and left
     *    planned (PLANNED before min([at], [nowMs])). So "15 doses every 8 h, 6 logged, now every 6 h"
     *    leaves 9 doses, not a recomputed 5-day course.
     *  - The course total for `Days(d)` is counted with the ORIGINAL rule when the end is unchanged
     *    ("every 8 h for 5 days" = 15 tablets, whatever the new spacing); with a changed end, with the new rule.
     *  - Until / Never ends are calendar-based and kept as they are.
     *
     * @param newSpec the schedule as edited (equal to [oldSpec] for a plain resume)
     * @param oldSpec the medication's current schedule, if any
     * @param history the medication's dose rows (tombstones and as-needed rows are ignored)
     */
    fun reanchor(newSpec: ScheduleSpec, oldSpec: ScheduleSpec?, history: List<DoseInfo>, at: Instant, nowMs: Long): ScheduleSpec {
        val atMs = at.toEpochMilliseconds()
        val segmentStart = oldSpec?.effectiveFrom?.toEpochMilliseconds() ?: Long.MIN_VALUE
        val consumed = history.count {
            !it.deleted && !it.asNeeded && it.plannedAt >= segmentStart &&
                (if (it.logged) it.plannedAt < atMs else it.plannedAt < minOf(atMs, nowMs))
        }
        val total: Int? = when (val end = newSpec.end) {
            is EndCondition.DoseCount -> end.count
            is EndCondition.Days -> {
                val rule = if (oldSpec != null && oldSpec.end == end && oldSpec.effectiveFrom == null) oldSpec.rule else newSpec.rule
                if (rule is ScheduleRule.AsNeeded) null
                else expand(ScheduleSpec(rule, end, newSpec.zoneId), Instant.DISTANT_FUTURE).size
            }
            else -> null
        }
        val rule = when (val r = newSpec.rule) {
            is ScheduleRule.Interval -> r.copy(anchor = at)
            else -> r
        }
        val end = if (total != null) EndCondition.DoseCount((total - consumed).coerceAtLeast(0)) else newSpec.end
        return newSpec.copy(rule = rule, end = end, effectiveFrom = at)
    }
}

/** The few dose fields [DoseExpander.reanchor] needs (keeps `schedule` free of the db layer). */
data class DoseInfo(val plannedAt: Long, val logged: Boolean, val deleted: Boolean, val asNeeded: Boolean)

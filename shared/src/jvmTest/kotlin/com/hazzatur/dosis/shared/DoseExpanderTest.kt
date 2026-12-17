package com.hazzatur.dosis.shared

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class DoseExpanderTest {
    private val mx = TimeZone.of("America/Mexico_City")
    private val anchor = LocalDateTime(2026, 12, 11, 22, 0).toInstant(mx)

    private fun interval(minutes: Int, days: Int) =
        ScheduleSpec(ScheduleRule.Interval(anchor, minutes), EndCondition.Days(days), mx.id)

    private fun local(i: Instant) = i.toLocalDateTime(mx)

    @Test fun every12hFor10Days() {
        val d = DoseExpander.expand(interval(720, 10), Instant.DISTANT_FUTURE)
        assertEquals(20, d.size)
        assertEquals(LocalDateTime(2026, 12, 21, 10, 0), local(d.last()))
    }

    @Test fun every8hFor5Days() {
        val d = DoseExpander.expand(interval(480, 5), Instant.DISTANT_FUTURE)
        assertEquals(15, d.size)
        assertEquals(LocalDateTime(2026, 12, 16, 14, 0), local(d.last()))
        assertEquals(listOf(22, 6, 14), d.take(3).map { local(it).hour })
    }

    @Test fun every24hFor10Days() {
        val d = DoseExpander.expand(interval(1440, 10), Instant.DISTANT_FUTURE)
        assertEquals(10, d.size)
        assertEquals(LocalDateTime(2026, 12, 20, 22, 0), local(d.last()))
    }

    @Test fun every8hFor7Days() {
        val d = DoseExpander.expand(interval(480, 7), Instant.DISTANT_FUTURE)
        assertEquals(21, d.size)
        assertEquals(LocalDateTime(2026, 12, 18, 14, 0), local(d.last()))
    }

    @Test fun timesOfDayAcrossDstKeepsWallClock() {
        val ny = TimeZone.of("America/New_York")
        val spec = ScheduleSpec(
            ScheduleRule.TimesOfDay(LocalDate(2026, 3, 7), listOf(LocalTime(8, 0), LocalTime(20, 0))),
            EndCondition.Days(3), ny.id,
        )
        val d = DoseExpander.expand(spec, Instant.DISTANT_FUTURE)
        assertEquals(6, d.size)
        d.forEach { assertEquals(true, it.toLocalDateTime(ny).hour in setOf(8, 20)) }
    }

    @Test fun openEndedStopsAtHorizon() {
        val spec = ScheduleSpec(ScheduleRule.Interval(anchor, 1440), EndCondition.Never, mx.id)
        val horizon = LocalDateTime(2026, 12, 20, 23, 0).toInstant(mx)
        assertEquals(10, DoseExpander.expand(spec, horizon).size)
    }

    @Test fun untilIsInclusive() {
        val spec = ScheduleSpec(ScheduleRule.Interval(anchor, 720), EndCondition.Until(LocalDate(2026, 12, 12)), mx.id)
        // 11th 22:00, 12th 10:00, 12th 22:00
        assertEquals(3, DoseExpander.expand(spec, Instant.DISTANT_FUTURE).size)
    }

    @Test fun prnHasNoPlannedDoses() {
        val spec = ScheduleSpec(ScheduleRule.AsNeeded(240, 4), EndCondition.Never, mx.id)
        assertEquals(0, DoseExpander.expand(spec, Instant.DISTANT_FUTURE).size)
    }
}

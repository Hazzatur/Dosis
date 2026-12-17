package com.hazzatur.dosis.ui.calendar

import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.shared.db.VitalEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.calendar.CalendarFixture.date
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CalendarLogicTest {
    private fun weekStartOf(tag: String) = JvmDateTimeText(locale = { Locale.forLanguageTag(tag) }).firstDayOfWeek

    @Test fun weekStartFollowsLocale() {
        assertEquals(DayOfWeek.SUNDAY, weekStartOf("en-US"))
        assertEquals(DayOfWeek.SUNDAY, weekStartOf("es-MX"))
        assertEquals(DayOfWeek.MONDAY, weekStartOf("es-ES"))
    }

    @Test fun weekRangeEnUsVsEsEs() {
        val wed = LocalDate(2026, 12, 16)
        assertEquals(date(13) to date(20), calendarRange(CalMode.WEEK, wed, weekStartOf("en-US")))
        assertEquals(date(14) to date(21), calendarRange(CalMode.WEEK, wed, weekStartOf("es-ES")))
        // The week-start day itself starts its own week; Sunday in a Monday-first locale belongs to the previous week.
        assertEquals(date(13) to date(20), calendarRange(CalMode.WEEK, date(13), DayOfWeek.SUNDAY))
        assertEquals(date(7) to date(14), calendarRange(CalMode.WEEK, date(13), DayOfWeek.MONDAY))
    }

    @Test fun monthGridStart() {
        // December 1, 2026 is a Tuesday.
        assertEquals(LocalDate(2026, 11, 29) to LocalDate(2027, 1, 10), calendarRange(CalMode.MONTH, date(16), DayOfWeek.SUNDAY))
        assertEquals(LocalDate(2026, 11, 30) to LocalDate(2027, 1, 11), calendarRange(CalMode.MONTH, date(16), DayOfWeek.MONDAY))
        // A month that starts on the week start has no leading days (February 2026 starts on Sunday).
        assertEquals(LocalDate(2026, 2, 1), calendarRange(CalMode.MONTH, LocalDate(2026, 2, 20), DayOfWeek.SUNDAY).first)
    }

    @Test fun dayAndYearRangesAndSteps() {
        assertEquals(date(16) to date(17), calendarRange(CalMode.DAY, date(16), DayOfWeek.MONDAY))
        assertEquals(LocalDate(2026, 1, 1) to LocalDate(2027, 1, 1), calendarRange(CalMode.YEAR, date(16), DayOfWeek.MONDAY))
        assertEquals(LocalDate(2027, 2, 28), stepAnchor(CalMode.MONTH, LocalDate(2027, 1, 31), 1))
        assertEquals(LocalDate(2027, 2, 28), stepAnchor(CalMode.YEAR, LocalDate(2028, 2, 29), -1))
        assertEquals(date(9), stepAnchor(CalMode.WEEK, date(16), -1))
        assertEquals(LocalDate(2027, 1, 1), stepAnchor(CalMode.DAY, LocalDate(2026, 12, 31), 1))
    }

    @Test fun yearViewUsesTheSameWeekStart() {
        // December 1, 2026 (Tuesday): 2 blanks on a Sunday-first row, 1 on a Monday-first row.
        assertEquals(2, leadingBlanks(date(1), DayOfWeek.SUNDAY))
        assertEquals(1, leadingBlanks(date(1), DayOfWeek.MONDAY))
        assertEquals(0, leadingBlanks(LocalDate(2026, 2, 1), DayOfWeek.SUNDAY))
        assertEquals(6, leadingBlanks(LocalDate(2026, 2, 1), DayOfWeek.MONDAY))
    }

    @Test fun temperatureTextMatchesVitals() {
        val typedF = VitalEntity(id = "v1", takenAt = 0, temperatureC = 38.0, temperatureEntered = 100.4, temperatureUnit = "F", updatedAt = 0, updatedBy = "t")
        assertEquals("100.4 °F", calendarTempText(typedF, TempUnit.F))
        assertEquals("38.0 °C", calendarTempText(typedF, TempUnit.C))
        assertEquals("99.5 °F", calendarTempText(typedF.copy(temperatureEntered = null, temperatureUnit = null, temperatureC = 37.5), TempUnit.F))
        assertNull(calendarTempText(typedF.copy(temperatureC = null), TempUnit.C))
    }

    @Test fun kindOfTallies() {
        assertEquals(DayKind.NONE, kindOf(DoseLogic.DayTally(0, 0, 0, 2)))
        assertEquals(DayKind.PLANNED, kindOf(DoseLogic.DayTally(2, 0, 0, 0)))
        assertEquals(DayKind.ALL_TAKEN, kindOf(DoseLogic.DayTally(2, 1, 1, 0)))
        assertEquals(DayKind.PARTIAL, kindOf(DoseLogic.DayTally(2, 1, 2, 0)))
        assertEquals(DayKind.NONE_TAKEN, kindOf(DoseLogic.DayTally(2, 0, 2, 0)))
    }

    private fun build(mode: CalMode, anchor: LocalDate, weekStart: DayOfWeek): CalendarData {
        val (from, to) = calendarRange(mode, anchor, weekStart)
        val now = FakeServices().clock.now().toEpochMilliseconds()
        return buildCalendarData(
            mode, anchor, from, to, weekStart, CalendarFixture.doses, CalendarFixture.meds, emptyList(), emptyList(), now, CalendarFixture.zone,
        )
    }

    @Test fun dayKindsFromDoses() {
        val d = build(CalMode.MONTH, date(14), DayOfWeek.SUNDAY)
        assertEquals(DayKind.NONE_TAKEN, d.days[date(11)]?.kind)
        assertEquals(DayKind.ALL_TAKEN, d.days[date(12)]?.kind)
        assertEquals(DayKind.PARTIAL, d.days[date(13)]?.kind)
        assertEquals(DayKind.ALL_TAKEN, d.days[date(14)]?.kind)
        assertEquals(DayKind.PLANNED, d.days[date(15)]?.kind)
        assertNull(d.days[date(16)], "a day without doses has no summary")
        assertEquals(DayKind.NONE, d.days[date(10)]?.kind)
        assertEquals(DayOfWeek.SUNDAY, d.weekStart)
    }

    @Test fun asNeededDosesStayOutOfDayRatios() {
        val d = build(CalMode.MONTH, date(14), DayOfWeek.SUNDAY)
        val dec13 = d.days.getValue(date(13))
        assertEquals(2, dec13.total)
        assertEquals(1, dec13.taken)
        assertEquals(2, dec13.dueSoFar)
        assertEquals(1, dec13.prn)
        val dec10 = d.days.getValue(date(10))
        assertEquals(0, dec10.total)
        assertEquals(1, dec10.prn)
        assertEquals(DayKind.NONE, dec10.kind)
    }

    @Test fun rangeKeepsOnlyItsOwnDays() {
        // es-ES week of Wed Dec 16 starts Monday Dec 14: Sunday Dec 13 (and its as-needed log) is not in it.
        val d = build(CalMode.WEEK, date(16), DayOfWeek.MONDAY)
        assertEquals(setOf(date(14), date(15)), d.days.keys)
        assertEquals(4, d.doses.size)
        // en-US: Sunday Dec 13 is the first day.
        val us = build(CalMode.WEEK, date(16), DayOfWeek.SUNDAY)
        assertEquals(setOf(date(13), date(14), date(15)), us.days.keys)
    }

    @Test fun localeChangeRecomputesWeekStart() = runBlocking {
        val services = FakeServices()
        CalendarFixture.fill(services)
        val vm = CalendarViewModel(services, weekStartOf("en-US"))
        withTimeout(10_000) {
            val first = vm.data.filterNotNull().first()
            assertEquals(date(13), first.from)
            assertEquals(DayOfWeek.SUNDAY, first.weekStart)
            vm.setWeekStart(weekStartOf("es-ES"))
            val after = vm.data.filterNotNull().first { it.weekStart == DayOfWeek.MONDAY }
            assertEquals(date(14) to date(21), after.from to after.toExclusive)
            assertEquals(setOf(date(14), date(15)), after.days.keys)
            vm.setMode(CalMode.MONTH)
            assertEquals(LocalDate(2026, 11, 30), vm.data.filterNotNull().first { it.mode == CalMode.MONTH }.from)
        }
    }
}

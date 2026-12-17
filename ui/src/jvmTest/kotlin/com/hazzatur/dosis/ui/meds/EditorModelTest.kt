package com.hazzatur.dosis.ui.meds

import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.editor.DraftError
import com.hazzatur.dosis.shared.editor.EndDraft
import com.hazzatur.dosis.shared.editor.RuleDraft
import com.hazzatur.dosis.shared.editor.preview
import com.hazzatur.dosis.shared.editor.validate
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.ed_err_count
import com.hazzatur.dosis.ui.res.ed_err_end
import com.hazzatur.dosis.ui.res.ed_err_first
import com.hazzatur.dosis.ui.res.ed_err_name
import com.hazzatur.dosis.ui.res.ed_err_next
import com.hazzatur.dosis.ui.res.ed_err_prn
import com.hazzatur.dosis.ui.res.ed_err_rule
import com.hazzatur.dosis.ui.res.ed_err_times
import com.hazzatur.dosis.ui.res.ed_err_until_before
import com.hazzatur.dosis.ui.text.fmt1
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** EditorValues → draft, validation, preview, load/save (synthetic "Testamol" only). */
class EditorModelTest {
    private val zone = TimeZone.of("America/Mexico_City")
    // FakeServices' clock: 2026-12-14T15:00Z = 09:00 in Mexico City.
    private val today = LocalDate(2026, 12, 14)
    private val now = Instant.parse("2026-12-14T15:00:00Z")

    private fun every8h(count: Int = 3) = EditorValues(
        name = "Testamol", strength = "500 mg", amount = "1", unit = "tablet", startDate = today,
        rule = RuleKind.INTERVAL, everyMinutes = 480,
        firstMode = FirstDoseMode.PICK, firstDate = today, firstTime = LocalTime(10, 0),
        end = EndKind.COUNT, count = count.toString(),
    )

    @Test fun blankFormListsErrorsInScreenOrder() {
        val e = editorErrors(EditorValues(startDate = today, amount = ""), null, withHistory = false, today = today)
        assertEquals(listOf(Field.NAME, Field.AMOUNT, Field.RULE), e.keys.toList())
        assertEquals(Res.string.ed_err_name, e[Field.NAME])
        assertEquals(Res.string.ed_err_rule, e[Field.RULE])
    }

    @Test fun nothingIsPreselected() {
        val v = EditorValues(name = "Testamol", startDate = today, rule = RuleKind.INTERVAL, everyMinutes = 480)
        val e = v.uiErrors(withHistory = false, today = today)
        assertEquals(Res.string.ed_err_first, e[Field.FIRST])
        assertEquals(Res.string.ed_err_end, e[Field.END])
        assertNull(v.toDraft(null, zone.id, withHistory = false))
    }

    @Test fun validationOfEachSection() {
        assertEquals(Res.string.ed_err_count, every8h().copy(count = "0").uiErrors(false, today)[Field.END])
        assertEquals(Res.string.ed_err_count, every8h().copy(count = "501").uiErrors(false, today)[Field.END])
        assertEquals(
            Res.string.ed_err_until_before,
            every8h().copy(end = EndKind.UNTIL, until = LocalDate(2026, 12, 13)).uiErrors(false, today)[Field.END],
        )
        assertEquals(Res.string.ed_err_times, every8h().copy(rule = RuleKind.TIMES).uiErrors(false, today)[Field.TIMES])
        val prn = EditorValues(name = "Testamol", startDate = today, rule = RuleKind.PRN, prnMax = "0")
        assertEquals(Res.string.ed_err_prn, prn.uiErrors(false, today)[Field.PRN])
        // PRN only knows "until" / "ongoing": no end chosen means ongoing, not an error.
        assertEquals(EndKind.ONGOING, prn.effectiveEnd())
        // Editing a course with history needs the "changes start from" instant.
        assertEquals(Res.string.ed_err_next, every8h().uiErrors(withHistory = true, today = today)[Field.NEXT])
        assertTrue(every8h().uiErrors(false, today).isEmpty())
        // "2,5" and "2.5" are both fine.
        assertTrue(every8h().copy(amount = "2,5").uiErrors(false, today).isEmpty())
    }

    @Test fun sharedDraftErrorsFillOnlyFieldsTheUiDidNotFlag() {
        val v = every8h()
        val e = editorErrors(v, listOf(DraftError.NAME_BLANK, DraftError.COUNT_RANGE), false, today)
        assertEquals(listOf(Field.NAME, Field.END), e.keys.toList())
        assertEquals(Res.string.ed_err_name, e[Field.NAME])
    }

    @Test fun draftAndPreview() {
        val d = assertNotNull(every8h().toDraft(null, zone.id, withHistory = false))
        assertTrue(d.validate().isEmpty())
        assertEquals(RuleDraft.Interval(today, LocalTime(10, 0), 480), d.rule)
        assertEquals(EndDraft.Count(3), d.end)
        assertFalse(d.backfill)
        val p = d.preview(now, 6)
        assertEquals(3, p.total)
        val first = LocalDateTime(today, LocalTime(10, 0)).toInstant(zone)
        assertEquals(listOf(first, first.plus(kotlin.time.Duration.parse("8h")), first.plus(kotlin.time.Duration.parse("16h"))), p.first)

        val times = every8h().copy(rule = RuleKind.TIMES, times = listOf(LocalTime(21, 0), LocalTime(8, 0), LocalTime(21, 0)))
        val td = assertNotNull(times.toDraft(null, zone.id, false))
        assertEquals(RuleDraft.Times(today, listOf(LocalTime(8, 0), LocalTime(21, 0))), td.rule)
        // "I just took it" logs the first dose, so its slot must exist even though it is (just) in the past.
        assertTrue(every8h().copy(firstMode = FirstDoseMode.JUST_TOOK).toDraft(null, zone.id, false)!!.backfill)
        assertEquals(msOf(today, LocalTime(8, 0), zone), times.firstDoseMs(zone))
    }

    @Test fun saveNewCourseThenLoadItForEditing() = runBlocking {
        val s = FakeServices()
        val v = every8h().copy(firstMode = FirstDoseMode.JUST_TOOK, firstDate = today, firstTime = LocalTime(9, 0), color = MedSwatches[0])
        saveEditor(s, null, v.toDraft(null, s.zone.id, false)!!, v, nextMs = null, scheduleChanged = true)

        val med = s.db.medications().all().single()
        assertEquals("Testamol", med.name)
        assertEquals(MedForm.TABLET, med.form)
        assertEquals(1.0, med.doseAmount)
        val doses = s.db.doses().forMedication(med.id).sortedBy { it.plannedAt }
        assertEquals(3, doses.size)
        assertEquals(DoseStatus.TAKEN, doses.first().status)
        assertEquals(msOf(today, LocalTime(9, 0), zone), doses.first().plannedAt)

        val l = loadEditor(s, med.id, null) { fmt1(it) }
        assertEquals(med.id, l.med?.id)
        assertTrue(l.hasHistory)
        assertEquals("Testamol", l.initial.name)
        assertEquals(RuleKind.INTERVAL, l.initial.rule)
        assertEquals(480, l.initial.everyMinutes)
        assertEquals(EndKind.COUNT, l.initial.end)
        assertEquals("3", l.initial.count)
        // "Changes start from" defaults to the next planned dose (17:00).
        assertEquals(today, l.initial.nextDate)
        assertEquals(LocalTime(17, 0), l.initial.nextTime)

        // A new medication gets the first colour nobody uses.
        val fresh = loadEditor(s, null, null) { fmt1(it) }
        assertNull(fresh.med)
        assertEquals(MedSwatches[1], fresh.initial.color)
        assertEquals(today, fresh.initial.startDate)
    }

    @Test fun whatOnlyEditKeepsTheSchedule() = runBlocking {
        val s = FakeServices()
        val v = every8h()
        saveEditor(s, null, v.toDraft(null, s.zone.id, false)!!, v, null, true)
        val med = s.db.medications().all().single()
        val edited = v.copy(name = "Testamol forte", instructions = "with food")
        saveEditor(s, med, edited.toDraft(med.id, s.zone.id, false)!!, edited, null, scheduleChanged = false)
        val after = s.db.medications().all().single()
        assertEquals("Testamol forte", after.name)
        assertEquals("with food", after.instructions)
        assertEquals(med.scheduleJson, after.scheduleJson)
    }

    @Test fun newCourseStartsAtTheChosenNextDose() {
        val v = every8h().copy(nextDate = LocalDate(2026, 12, 15), nextTime = LocalTime(7, 30), backfill = true)
        val n = v.asNewCourse(now.toEpochMilliseconds(), zone)
        assertEquals(FirstDoseMode.PICK, n.firstMode)
        assertEquals(LocalDate(2026, 12, 15), n.firstDate)
        assertEquals(LocalTime(7, 30), n.firstTime)
        assertEquals(LocalDate(2026, 12, 15), n.startDate)
        assertFalse(n.backfill)
        assertNull(n.nextDate)
        // No next dose chosen: the next round hour (10:00).
        val m = every8h().asNewCourse(now.toEpochMilliseconds(), zone)
        assertEquals(today, m.firstDate)
        assertEquals(LocalTime(10, 0), m.firstTime)
    }

    @Test fun prnValuesRoundTripWithLocaleDecimal() {
        val d = EditorValues(name = "Placebina", startDate = today, rule = RuleKind.PRN, prnMinHours = "1,5", prnMax = "4")
            .toDraft(null, zone.id, false)!!
        assertEquals(RuleDraft.AsNeeded(90, 4), d.rule)
        val back = d.toValues(today) { x -> fmt1(x).replace('.', ',') }
        assertEquals("1,5", back.prnMinHours)
        assertEquals("4", back.prnMax)
        assertEquals(EndKind.ONGOING, back.end)
    }

    @Test fun dateHelpers() {
        assertEquals(LocalDateTime(2026, 12, 15, 0, 0), nextRoundHour(Instant.parse("2026-12-15T05:30:00Z").toEpochMilliseconds(), zone))
        assertEquals(LocalDateTime(2026, 12, 14, 10, 0), nextRoundHour(now.toEpochMilliseconds(), zone))
        assertEquals(today, utcMillisToLocalDate(today.toUtcMillis()))
        assertEquals(LocalDate(1969, 12, 31), utcMillisToLocalDate(-1))
        val ms = msOf(today, LocalTime(9, 0), zone)
        assertEquals(now.toEpochMilliseconds(), ms)
        assertEquals(today, dateOf(ms, zone))
        assertEquals(LocalTime(9, 0), timeOf(ms + 59_000, zone))
        assertEquals(2.5, parseDecimal(" 2,5 "))
        assertNull(parsePositiveInt("0"))
    }
}

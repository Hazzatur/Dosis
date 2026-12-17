package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedForm
import com.hazzatur.dosis.shared.editor.DraftError
import com.hazzatur.dosis.shared.editor.DraftWarning
import com.hazzatur.dosis.shared.editor.EndDraft
import com.hazzatur.dosis.shared.editor.MedicationDraft
import com.hazzatur.dosis.shared.editor.RuleDraft
import com.hazzatur.dosis.shared.editor.blank
import com.hazzatur.dosis.shared.editor.editImpact
import com.hazzatur.dosis.shared.editor.from
import com.hazzatur.dosis.shared.editor.preview
import com.hazzatur.dosis.shared.editor.previewEdit
import com.hazzatur.dosis.shared.editor.toEntity
import com.hazzatur.dosis.shared.editor.validate
import com.hazzatur.dosis.shared.editor.warnings
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MedicationDraftTest {
    private val db = memoryDb()
    private val clock = MutableClock(at(11, 21))
    private val repo = DosisRepository(db, "phone", clock)
    private val zone = MX.id

    @AfterTest fun close() = db.close()

    private fun every8h(days: Int = 5) = MedicationDraft(
        name = "Med A", strength = "500 mg", amountText = "1", unit = "", zoneId = zone,
        rule = RuleDraft.Interval(LocalDate(2026, 12, 11), LocalTime(22, 0), 480), end = EndDraft.Days(days),
    )

    @Test fun validation() {
        assertEquals(emptyList(), every8h().validate())
        val bad = every8h().copy(name = " ", amountText = "0", rule = RuleDraft.Interval(LocalDate(2026, 12, 11), LocalTime(22, 0), 1))
        assertEquals(listOf(DraftError.NAME_BLANK, DraftError.AMOUNT_INVALID, DraftError.INTERVAL_RANGE), bad.validate())
        assertEquals(emptyList(), every8h().copy(amountText = "2,5").validate())
        assertEquals(listOf(DraftError.TIMES_EMPTY), every8h().copy(rule = RuleDraft.Times(LocalDate(2026, 12, 11), emptyList())).validate())
        assertEquals(listOf(DraftError.COUNT_RANGE), every8h().copy(end = EndDraft.Count(0)).validate())
        assertEquals(listOf(DraftError.DAYS_RANGE), every8h().copy(end = EndDraft.Days(0)).validate())
        assertEquals(listOf(DraftError.UNTIL_BEFORE_START), every8h().copy(end = EndDraft.Until(LocalDate(2026, 12, 10))).validate())
        assertEquals(listOf(DraftError.PRN_RANGE), every8h().copy(rule = RuleDraft.AsNeeded(0, 3)).validate())
        assertFailsWith<IllegalArgumentException> { every8h().copy(name = "").toEntity(null, emptyList(), null, { "x" }, 0) }
    }

    @Test fun warningsAndPreview() {
        val now = at(12, 9)
        val d = every8h()
        assertEquals(listOf(DraftWarning.START_IN_PAST), d.warnings(now))
        assertTrue(DraftWarning.VERY_SHORT_INTERVAL in d.copy(rule = RuleDraft.Interval(LocalDate(2026, 12, 11), LocalTime(22, 0), 60)).warnings(now))
        assertTrue(DraftWarning.VERY_LONG_COURSE in d.copy(end = EndDraft.Days(120)).warnings(now))
        assertTrue(DraftWarning.MANY_TIMES_PER_DAY in d.copy(rule = RuleDraft.Times(LocalDate(2026, 12, 12), (6..13).map { LocalTime(it, 0) })).warnings(now))

        // Without back-fill only doses from now on are generated: 15 − 2 past = 13.
        val p = d.preview(now, 3)
        assertEquals(13, p.total)
        assertEquals(listOf(at(12, 14), at(12, 22), at(13, 6)), p.first)
        assertEquals(at(16, 14), p.last)
        assertEquals(15, d.copy(backfill = true).preview(now).total)
        val open = d.copy(end = EndDraft.Ongoing).preview(now, 2)
        assertNull(open.total); assertNull(open.last); assertEquals(2, open.first.size)
        assertEquals(0, d.copy(rule = RuleDraft.AsNeeded(240, 4)).preview(now).first.size)
    }

    @Test fun blankAndFromRoundTrip() = runTest {
        val b = MedicationDraft.blank(at(12, 9, 40), zone)
        assertEquals(RuleDraft.Interval(LocalDate(2026, 12, 12), LocalTime(10, 0), 480), b.rule)
        assertEquals(false, b.backfill)
        val entity = every8h().copy(amountText = "2,5", form = MedForm.SYRUP).toEntity(null, emptyList(), null, { "new-id" }, ms(11, 21))
        assertEquals("new-id", entity.id)
        assertEquals(2.5, entity.doseAmount)
        assertEquals("mL", entity.doseUnit)
        val back = MedicationDraft.from(entity, repo.specOf(entity))
        assertEquals(every8h().copy(id = "new-id", amountText = "2.5", form = MedForm.SYRUP, unit = "mL"), back)
    }

    @Test fun fifteenDosesEvery8hWithSixLoggedSwitchedToEvery6hLeavesNine() = runTest {
        val med = every8h().toEntity(null, emptyList(), null, { "m1" }, ms(11, 21))
        repo.saveMedication(med)
        val ids = repo.liveDoses("Med A")
        assertEquals(15, ids.size)
        clock.instant = at(13, 17)
        ids.take(6).forEach { repo.take(it.id, it.plannedAt) } // 11 22:00 … 13 14:00
        val saved = repo.med("Med A")
        val history = db.doses().forMedication(saved.id)
        val edit = MedicationDraft.from(saved, repo.specOf(saved)).let { it.copy(rule = (it.rule as RuleDraft.Interval).copy(everyMinutes = 360)) }

        val impact = edit.editImpact(saved, history, at(13, 22), ms(13, 17))
        assertEquals(at(13, 22), impact.nextDoseAt)
        // Old future doses: 13 22, 14 06/14/22, 15 06/14/22, 16 06/14. The 22:00 ones are on both grids.
        assertEquals(6, impact.removedFuture)
        assertEquals(6, impact.addedFuture)
        assertEquals(false, impact.amountChanged)

        val entity = edit.toEntity(saved, history, at(13, 22), { "unused" }, ms(13, 17))
        val spec = repo.specOf(entity)
        assertEquals(EndCondition.DoseCount(9), spec.end)
        assertEquals(at(13, 22), spec.effectiveFrom)
        assertEquals(ScheduleRule.Interval(at(13, 22), 360), spec.rule)
        repo.saveMedication(entity)
        val live = repo.liveDoses("Med A")
        assertEquals(6, live.count { it.status == DoseStatus.TAKEN })
        val planned = live.filter { it.status == DoseStatus.PLANNED }
        assertEquals(9, planned.size)
        assertEquals(ms(13, 22), planned.first().plannedAt)
        assertEquals(ms(15, 22), planned.last().plannedAt)
        // Editing only the name keeps the stored schedule byte for byte.
        val renamed = MedicationDraft.from(repo.med("Med A"), repo.specOf(repo.med("Med A"))).copy(name = "Med A2")
            .toEntity(repo.med("Med A"), db.doses().forMedication(saved.id), at(13, 22), { "unused" }, ms(13, 18))
        assertEquals(repo.med("Med A").scheduleJson, renamed.scheduleJson)
        assertTrue(edit.copy(unit = "capsule").editImpact(saved, history, at(13, 22), ms(13, 17)).amountChanged)
    }

    /** The editor anchors an edited interval draft at the chosen next dose; the preview must still end where the course ends. */
    @Test fun editPreviewKeepsTheCourseEnd() = runTest {
        val med = every8h().toEntity(null, emptyList(), null, { "m1" }, ms(11, 21))
        repo.saveMedication(med)
        clock.instant = at(13, 17)
        repo.liveDoses("Med A").take(6).forEach { repo.take(it.id, it.plannedAt) }
        val saved = repo.med("Med A")
        val history = db.doses().forMedication(saved.id)
        val asEditorBuildsIt = MedicationDraft.from(saved, repo.specOf(saved))
            .let { it.copy(rule = (it.rule as RuleDraft.Interval).copy(anchorDate = LocalDate(2026, 12, 13), anchorTime = LocalTime(22, 0))) }

        val p = asEditorBuildsIt.previewEdit(saved, history, at(13, 22), at(13, 17), 3)
        assertEquals(9, p.total)
        assertEquals(at(13, 22), p.first.first())
        assertEquals(at(16, 14), p.last)
        // The new-course preview would have counted 5 days from the next dose.
        assertEquals(15, asEditorBuildsIt.preview(at(13, 17)).total)

        val every6h = asEditorBuildsIt.copy(rule = (asEditorBuildsIt.rule as RuleDraft.Interval).copy(everyMinutes = 360))
        val p6 = every6h.previewEdit(saved, history, at(13, 22), at(13, 17))
        assertEquals(9, p6.total)
        assertEquals(at(15, 22), p6.last)
    }

    @Test fun timesOfDayEditCountsRemainingDosesFromTheNextDose() = runTest {
        val med = every8h().copy(rule = RuleDraft.Times(LocalDate(2026, 12, 12), listOf(LocalTime(8, 0), LocalTime(20, 0))), end = EndDraft.Count(10))
            .toEntity(null, emptyList(), null, { "m2" }, ms(11, 21))
        repo.saveMedication(med)
        clock.instant = at(13, 9)
        repo.liveDoses("Med A").take(3).forEach { repo.take(it.id, it.plannedAt) } // 12 08, 12 20, 13 08
        val saved = repo.med("Med A")
        val edit = MedicationDraft.from(saved, repo.specOf(saved)).copy(rule = RuleDraft.Times(LocalDate(2026, 12, 12), listOf(LocalTime(8, 0), LocalTime(14, 0), LocalTime(20, 0))))
        repo.saveMedication(edit.toEntity(saved, db.doses().forMedication(saved.id), at(13, 14), { "x" }, ms(13, 9)))
        val planned = repo.liveDoses("Med A").filter { it.status == DoseStatus.PLANNED }
        assertEquals(7, planned.size)
        assertEquals(listOf(ms(13, 14), ms(13, 20), ms(14, 8)), planned.take(3).map { it.plannedAt })
    }

    @Test fun resumeReanchorsWithTheRemainingCount() = runTest {
        repo.saveMedication(every8h().toEntity(null, emptyList(), null, { "m3" }, ms(11, 21)))
        clock.instant = at(12, 15)
        repo.liveDoses("Med A").take(3).forEach { repo.take(it.id, it.plannedAt) } // 11 22, 12 06, 12 14
        repo.stopMedication("m3")
        assertTrue(repo.liveDoses("Med A").none { it.status == DoseStatus.PLANNED })
        clock.instant = at(14, 9)
        repo.resumeMedication("m3", ms(14, 10))
        val m = repo.med("Med A")
        assertNull(m.stoppedAt)
        assertEquals(EndCondition.DoseCount(12), repo.specOf(m).end)
        val planned = repo.liveDoses("Med A").filter { it.status == DoseStatus.PLANNED }
        assertEquals(12, planned.size)
        assertEquals(ms(14, 10), planned.first().plannedAt)
        assertEquals(ms(14, 10), repo.nextAlertAt())
    }

    /** The editor's "I just took it": the first dose of the new course must have exactly idFor(medId, anchor). */
    @Test fun justTookItHitsTheFirstGeneratedDose() = runTest {
        clock.instant = at(12, 9, 47)
        val anchorMs = ms(12, 9, 45)
        val draft = every8h().copy(rule = RuleDraft.Interval(LocalDate(2026, 12, 12), LocalTime(9, 45), 480), backfill = true)
        val entity = draft.toEntity(null, emptyList(), null, { "m4" }, clock.instant.toEpochMilliseconds())
        repo.saveMedication(entity)
        val prev = repo.take(DoseEntity.idFor(entity.id, anchorMs), anchorMs)
        assertTrue(prev != null, "take must find the first generated dose")
        val first = repo.liveDoses("Med A").first()
        assertEquals(DoseStatus.TAKEN, first.status)
        assertEquals(anchorMs, first.plannedAt)
        assertEquals(ms(12, 17, 45), repo.nextAlertAt())
        // Same for an edit re-anchored at the next dose: the first new dose has idFor(medId, nextDoseAt).
        val saved = repo.med("Med A")
        val edit = MedicationDraft.from(saved, repo.specOf(saved)).let { it.copy(rule = (it.rule as RuleDraft.Interval).copy(everyMinutes = 720)) }
        val next = at(12, 18, 30)
        repo.saveMedication(edit.toEntity(saved, db.doses().forMedication(saved.id), next, { "x" }, ms(12, 9, 50)))
        assertTrue(repo.take(DoseEntity.idFor(saved.id, next.toEpochMilliseconds())) != null)
    }

    @Test fun reconcileIsAPureFunctionOfTheMedicationRow() = runTest {
        // Two devices reconciling the same medication row at different times agree on the future.
        repo.saveMedication(every8h().copy(end = EndDraft.Ongoing).toEntity(null, emptyList(), null, { "m5" }, ms(11, 21)))
        val row = repo.med("Med A")
        val db2 = memoryDb()
        try {
            val later = DosisRepository(db2, "other", MutableClock(at(12, 23)))
            db2.medications().upsert(row)
            later.extendHorizons()
            val mine = db.doses().forMedication("m5").map { it.id }.toSet()
            val theirs = db2.doses().forMedication("m5").map { it.id }.toSet()
            assertTrue(mine.all { it in theirs })
        } finally { db2.close() }
        assertEquals(DosisRepository.scheduleJson.encodeToString(com.hazzatur.dosis.shared.schedule.ScheduleSpec.serializer(), repo.specOf(row)), row.scheduleJson)
    }
}

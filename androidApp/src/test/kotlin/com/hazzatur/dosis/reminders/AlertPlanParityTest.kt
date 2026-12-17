package com.hazzatur.dosis.reminders

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.reminders.AlertPlan
import org.junit.Test
import kotlin.test.assertEquals

/**
 * Desktop/web engines use :shared's AlertPlan; Android keeps its own ReminderLogic. Both must take the same
 * decisions on the same doses (superseded slots never ring; merely overdue slots are kept).
 */
class AlertPlanParityTest {
    private val h = 3_600_000L

    private fun dose(med: String, at: Long, status: DoseStatus = DoseStatus.PLANNED, id: String = "$med@${at / 1000}") =
        DoseEntity(id = id, medicationId = med, plannedAt = at, status = status, nextAlertAt = at, updatedAt = 0, updatedBy = "")

    private data class Case(val name: String, val pending: List<DoseEntity>, val byMed: Map<String, List<DoseEntity>>, val now: Long)

    private fun cases(): List<Case> {
        val t = 100 * h
        val a0 = dose("a", t)
        val a1 = dose("a", t + 8 * h)
        val a2 = dose("a", t + 16 * h)
        val b0 = dose("b", t)
        val b1 = dose("b", t + 24 * h)
        val prn = dose("a", t + 9 * h, DoseStatus.TAKEN, id = "a@prn-1")
        val all = mapOf("a" to listOf(a0, a1, a2), "b" to listOf(b0, b1))
        return listOf(
            Case("superseded", listOf(a0), all, t + 8 * h + 60_000),
            Case("superseded twice", listOf(a0, a1), all, t + 16 * h + 1),
            Case("due slot after supersede", listOf(a1), all, t + 8 * h + 60_000),
            Case("overdue kept", listOf(a0), all, t + 2 * h),
            Case("just due", listOf(a0), all, t),
            Case("mixed slot kept", listOf(a0, b0), all, t + 8 * h + 60_000),
            Case("other med overdue", listOf(b0), all, t + 20 * h),
            Case("as-needed never supersedes", listOf(a1), mapOf("a" to listOf(a0, a1, prn)), t + 9 * h + 1),
            Case("previous taken", listOf(a1), mapOf("a" to listOf(a0.copy(status = DoseStatus.TAKEN), a1, a2)), t + 8 * h + 1),
            Case("empty", emptyList(), all, t + 30 * h),
            Case("missing med list", listOf(a0), emptyMap(), t + 30 * h),
        )
    }

    @Test fun isSupersededAgrees() {
        for (c in cases()) {
            assertEquals(
                ReminderLogic.isSuperseded(c.pending, c.byMed, c.now),
                AlertPlan.isSuperseded(c.pending, c.byMed, c.now),
                c.name,
            )
        }
    }

    @Test fun fixturesMeanWhatTheySay() {
        val byName = cases().associateBy { it.name }
        fun sup(n: String) = byName.getValue(n).let { ReminderLogic.isSuperseded(it.pending, it.byMed, it.now) }
        assertEquals(true, sup("superseded"))
        assertEquals(false, sup("overdue kept"))
        assertEquals(false, sup("mixed slot kept"))
        assertEquals(false, sup("empty"))
    }

    @Test fun planNeverRingsWhatAndroidWouldClose() {
        for (c in cases()) {
            val due = c.pending
            val plan = AlertPlan.plan(due, c.byMed, c.now, com.hazzatur.dosis.shared.repo.DosisRepository.AlertPolicy())
            val rung = plan.slots.flatMap { s -> s.doses.map { it.id } }.toSet()
            for (d in due) {
                val androidClosesIt = ReminderLogic.isSuperseded(listOf(d), c.byMed.ifEmpty { mapOf(d.medicationId to due) }, c.now + AlertPlan.GRACE_MS)
                if (androidClosesIt) assert(d.id !in rung) { "${c.name}: ${d.id} rung although superseded" }
            }
        }
    }
}

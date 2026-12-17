package com.hazzatur.dosis.shared.reminders

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.shared.repo.DosisRepository

/**
 * The reminder decisions of the desktop and web engines, free of platform calls. Same semantics as Android's
 * `ReminderLogic` / `ReminderScheduler` and [DosisRepository.collectDueAlerts] (Android keeps its own copies;
 * androidApp's AlertPlanParityTest and :shared's AlertPlanTest keep them in step):
 *  - due doses are grouped into slots by planned time;
 *  - a dose whose next dose of the same medicine is already due is NOT_LOGGED ("superseded"): it never rings and its
 *    alert is dropped; a slot whose pending doses are ALL superseded is never rung, and its notification can go;
 *  - each alert schedules a re-alert [DosisRepository.AlertPolicy.realertEveryMinutes] later, up to
 *    [DosisRepository.AlertPolicy.maxAlerts] alerts per dose;
 *  - a slot whose alert time is more than [CATCH_UP_AFTER_MS] past when the engine looks is a catch-up (the computer
 *    was asleep or the tab paused): engines pull from the server first and use the catch-up wording;
 *  - v0.7: a due dose of a person this device doesn't ring for ([RingScope]) gets the same bookkeeping but is
 *    [Plan.outOfScope], never a slot and never "superseded".
 */
object AlertPlan {
    /** An alert this late (the engine woke up after it) is a catch-up. */
    const val CATCH_UP_AFTER_MS: Long = 2 * 60_000L

    /** Alerts due within this window are taken now (same default as [DosisRepository.collectDueAlerts]). */
    const val GRACE_MS: Long = 30_000L

    /**
     * One slot to alert now.
     * @param doses the slot's doses that alert now, AFTER bookkeeping (alertCount / nextAlertAt updated).
     * @param isRealert any of them alerted before (Android: `alertCount > 1`).
     * @param alertAt when the earliest of these alerts was due (before bookkeeping).
     * @param catchUp [alertAt] is more than [CATCH_UP_AFTER_MS] before now.
     */
    data class Slot(val plannedAt: Long, val doses: List<DoseEntity>, val isRealert: Boolean, val alertAt: Long, val catchUp: Boolean)

    /**
     * @param slots slots to ring/notify now, by planned time.
     * @param updates every row the bookkeeping writes (alerted rows + [superseded] rows), device-local fields only.
     * @param superseded due rows that are NOT_LOGGED: their alert is dropped (nextAlertAt = null) and they never ring.
     * @param outOfScope due rows of people this device doesn't ring for: bookkept (in [updates]) but not rung.
     */
    data class Plan(
        val slots: List<Slot>,
        val updates: List<DoseEntity>,
        val superseded: List<DoseEntity>,
        val outOfScope: List<DoseEntity> = emptyList(),
    ) {
        val isEmpty: Boolean get() = slots.isEmpty()
        val catchUp: List<Slot> get() = slots.filter { it.catchUp }
    }

    fun isCatchUp(alertAt: Long, nowMs: Long): Boolean = nowMs - alertAt > CATCH_UP_AFTER_MS

    /**
     * Pure equivalent of [DosisRepository.collectDueAlerts] at [nowMs].
     * @param due rows with an alert at or before `nowMs + graceMs` (`db.doses().dueAlerts(nowMs + graceMs)`);
     *   other rows are ignored.
     * @param dosesByMed every live dose of each medicine in [due] (`db.doses().forMedication(id)`).
     * @param rings whether a dose rings on this device ([RingScope.ringsFor] with its medicine); default everything.
     */
    fun plan(
        due: List<DoseEntity>,
        dosesByMed: Map<String, List<DoseEntity>>,
        nowMs: Long,
        policy: DosisRepository.AlertPolicy,
        graceMs: Long = GRACE_MS,
        rings: (DoseEntity) -> Boolean = { true },
    ): Plan {
        val upTo = nowMs + graceMs
        val dueNow = due.filter { d -> !d.deleted && d.status == DoseStatus.PLANNED && d.nextAlertAt.let { it != null && it <= upTo } }
            .sortedBy { it.plannedAt }
        val updates = ArrayList<DoseEntity>()
        val superseded = ArrayList<DoseEntity>()
        val alerted = ArrayList<Pair<DoseEntity, Long>>()
        val outOfScope = ArrayList<DoseEntity>()
        for ((medId, list) in dueNow.groupBy { it.medicationId }) {
            val states = DoseLogic.classify(dosesByMed[medId] ?: list, upTo)
            for (d in list) {
                if (states[d.id] == DoseState.NOT_LOGGED) {
                    val u = d.copy(nextAlertAt = null)
                    updates += u
                    superseded += u
                    continue
                }
                val count = d.alertCount + 1
                val next = if (count < policy.maxAlerts) nowMs + policy.realertEveryMinutes * 60_000L else null
                val u = d.copy(alertCount = count, nextAlertAt = next)
                updates += u
                if (rings(d)) alerted += u to d.nextAlertAt!! else outOfScope += u
            }
        }
        return Plan(slotsOf(alerted, nowMs), updates, superseded, outOfScope)
    }

    /**
     * What engines call when they wake up: decides with [plan]'s rules and persists through
     * [DosisRepository.collectDueAlerts] (the one writer of alert bookkeeping), using the repository's clock.
     * Sets `repo.alertPolicy = policy` first. Throws what the database throws: engines wrap it (fire-then-arm).
     */
    suspend fun collect(repo: DosisRepository, policy: DosisRepository.AlertPolicy, graceMs: Long = GRACE_MS): Plan {
        repo.alertPolicy = policy
        val now = repo.nowMs()
        val before = repo.db.doses().dueAlerts(now + graceMs)
        val alertAtById = before.associate { it.id to it.nextAlertAt }
        val collected = repo.collectDueAlertsScoped(graceMs)
        val alertedIds = HashSet<String>()
        val alerted = ArrayList<Pair<DoseEntity, Long>>()
        for (d in collected.inScope.values.flatten()) {
            alertedIds += d.id
            alerted += d to (alertAtById[d.id] ?: d.plannedAt)
        }
        val outOfScope = collected.outOfScope.values.flatten()
        alertedIds += outOfScope.map { it.id }
        // Out-of-scope rows were bookkept, not superseded: a muted person's dose is not "not logged".
        val superseded = before.filter { it.id !in alertedIds }.map { it.copy(nextAlertAt = null) }
        return Plan(slotsOf(alerted, now), alerted.map { it.first } + outOfScope + superseded, superseded, outOfScope)
    }

    private fun slotsOf(alerted: List<Pair<DoseEntity, Long>>, nowMs: Long): List<Slot> =
        alerted.groupBy { it.first.plannedAt }.entries.sortedBy { it.key }.map { (plannedAt, rows) ->
            val alertAt = rows.minOf { it.second }
            val doses = rows.map { it.first }
            Slot(plannedAt, doses, isRealert = doses.any { it.alertCount > 1 }, alertAt = alertAt, catchUp = isCatchUp(alertAt, nowMs))
        }

    /**
     * A visible slot whose pending doses are ALL "not logged" (a later dose of the same medicine is already due):
     * its notification can go and it never rings. A slot that is merely overdue, or still has one dose that is due,
     * is kept. [dosesByMed] holds every dose of each medicine in [pending]. Same rule as Android's ReminderLogic.
     */
    fun isSuperseded(pending: List<DoseEntity>, dosesByMed: Map<String, List<DoseEntity>>, nowMs: Long): Boolean {
        if (pending.isEmpty()) return false
        val states = HashMap<String, DoseState>()
        for (doses in dosesByMed.values) states.putAll(DoseLogic.classify(doses, nowMs))
        return pending.all { states[it.id] == DoseState.NOT_LOGGED }
    }

    /**
     * Whether a slot's notification / in-app alarm should be closed: every dose was handled (here or on another
     * device), or all that is left is superseded. [pending] = `db.doses().pendingInSlot(plannedAt)`.
     */
    fun shouldClose(pending: List<DoseEntity>, dosesByMed: Map<String, List<DoseEntity>>, nowMs: Long): Boolean =
        pending.isEmpty() || isSuperseded(pending, dosesByMed, nowMs)

    /**
     * When the engine must next look, or null when nothing is armed. Same answer as [DosisRepository.nextAlertAt]
     * (which also repairs the rows): a dose not due yet alerts at its planned time; others at their nextAlertAt.
     */
    fun nextWakeAt(doses: List<DoseEntity>, nowMs: Long): Long? =
        doses.asSequence()
            .filter { !it.deleted && it.status == DoseStatus.PLANNED }
            .mapNotNull { if (it.plannedAt > nowMs) it.plannedAt else it.nextAlertAt }
            .minOrNull()
}

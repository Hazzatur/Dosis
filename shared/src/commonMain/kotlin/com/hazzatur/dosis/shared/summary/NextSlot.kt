package com.hazzatur.dosis.shared.summary

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * A "what's next" summary (home-screen widget). Pure: no clock, no time zone except in [daysFromToday].
 *
 * It offers no action by itself: whether the widget may show its optional Take button is decided separately by
 * [WidgetTake.offer], which re-checks every safety rule (one slot, nothing to back-fill, not too close).
 */
data class NextSlot(
    val state: State,
    /** DUE_NOW: the earliest due planned time; UPCOMING: the slot's planned time; NONE: null. Epoch ms. */
    val atMs: Long?,
    /** The medicines in that slot (DUE_NOW: every dose due right now), sorted by name. */
    val items: List<Item>,
    /** Scheduled doses planned in the last 24 h that were never logged and are already superseded (back-fill only). */
    val needsAttentionCount: Int,
) {
    enum class State { DUE_NOW, UPCOMING, NONE }

    /** One dose of the slot. [doseId] is the dose row's id (the widget Take acts on explicit ids, never on names). */
    data class Item(
        val medicationId: String,
        val name: String,
        val strength: String,
        val amount: Double,
        val unit: String,
        val doseId: String,
    )

    companion object {
        const val ATTENTION_WINDOW_MS: Long = 24 * 60 * 60_000L

        /**
         * @param doses dose rows around now (any order; tombstones and as-needed logs are ignored). Pass at least the
         *   last day and the next scheduled dose of each medication, so [DoseLogic.classify] sees the latest due dose.
         * @param meds medications (deleted / stopped ones are ignored).
         */
        fun of(doses: List<DoseEntity>, meds: List<MedicationEntity>, nowMs: Long): NextSlot {
            val medById = meds.filterNot { it.deleted }.associateBy { it.id }
            val scheduled = doses.filter { d ->
                val m = medById[d.medicationId]
                !d.deleted && !DoseLogic.isAsNeeded(d) && m != null &&
                    // A stopped course plans nothing at or after its stop time.
                    (m.stoppedAt == null || d.plannedAt < m.stoppedAt)
            }.distinctBy { it.id }

            val states = HashMap<String, DoseState>()
            scheduled.groupBy { it.medicationId }.values.forEach { states.putAll(DoseLogic.classify(it, nowMs)) }
            fun stateOf(d: DoseEntity) = states[d.id] ?: DoseState.UPCOMING

            val attention = scheduled.count {
                stateOf(it) == DoseState.NOT_LOGGED && it.plannedAt > nowMs - ATTENTION_WINDOW_MS
            }
            fun item(d: DoseEntity): Item {
                val m = medById.getValue(d.medicationId)
                return Item(m.id, m.name, m.strength, DoseLogic.amountOf(d, m), DoseLogic.unitOf(d, m), d.id)
            }
            fun items(list: List<DoseEntity>) = list.map(::item).sortedBy { it.name.lowercase() }

            val due = scheduled.filter { stateOf(it) == DoseState.DUE || stateOf(it) == DoseState.OVERDUE }
            if (due.isNotEmpty()) {
                return NextSlot(State.DUE_NOW, due.minOf { it.plannedAt }, items(due), attention)
            }
            val next = scheduled.filter { it.status == DoseStatus.PLANNED && it.plannedAt > nowMs }.minOfOrNull { it.plannedAt }
                ?: return NextSlot(State.NONE, null, emptyList(), attention)
            return NextSlot(State.UPCOMING, next, items(scheduled.filter { it.plannedAt == next && it.status == DoseStatus.PLANNED }), attention)
        }

        /** Calendar days from [nowMs]'s date to [atMs]'s date in [zone]: 0 = today, 1 = tomorrow, -1 = yesterday. */
        fun daysFromToday(atMs: Long, nowMs: Long, zone: TimeZone): Int {
            val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
            val day = Instant.fromEpochMilliseconds(atMs).toLocalDateTime(zone).date
            return today.daysUntil(day)
        }
    }
}

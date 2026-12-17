package com.hazzatur.dosis.widget

import android.content.Context
import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.R
import com.hazzatur.dosis.graph
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.repo.PersonLabel
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.shared.summary.WidgetSnapshot
import com.hazzatur.dosis.shared.summary.WidgetTake
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest

/**
 * What the widget shows. [slot] null = the data could not be read (the widget then only offers "Open Dosis").
 * [offer] non-null = the optional Take button may show (see [WidgetTake.offer]; the tap re-checks everything).
 * [loggedAtMs] / [refusedAtMs]: display-only status lines after a widget tap (see [WidgetTakeMarks]).
 *
 * v0.7 (DECIDED 8): [slot] holds only the people this device rings for; [groups] splits its items per person, each
 * with the label that goes first on every line about them; [nobody] = sync is fresh and this device rings for none
 * of the household's people (the widget says "This device won't ring for anyone." and only opens the app).
 */
internal data class WidgetData(
    val slot: NextSlot?,
    val hideNames: Boolean,
    val nowMs: Long,
    val takeButtonOn: Boolean = false,
    val offer: WidgetTake.Offer? = null,
    val loggedAtMs: Long? = null,
    val refusedAtMs: Long? = null,
    val groups: List<Group> = emptyList(),
    val nobody: Boolean = false,
) {
    /**
     * One person's part of [slot]: [label] is the person's short label (or "?" for a person unknown here).
     * [atMs] (v0.8): this person's earliest due time in a DUE_NOW slot of several people; null = same as the slot's.
     */
    data class Group(val label: String, val items: List<NextSlot.Item>, val atMs: Long? = null)

    /** The settings that change what the widget shows (the widget reloads when one of them changes). */
    private data class Look(
        val hideNames: Boolean,
        val appLock: Boolean,
        val takeButton: Boolean,
        val ringsHere: Boolean = true,
        val muted: Set<String> = emptySet(),
    )

    /** What labels depend on (a rename or a new label redraws the widget). */
    private data class PersonLook(val id: String, val name: String, val label: String, val sortOrder: Int, val deleted: Boolean)

    companion object {
        /**
         * Reads the scoped summary and the Take offer at [now]. Used for rendering AND by [TakeCallback] with fresh data.
         * Throws on database errors (callers catch).
         */
        suspend fun snapshot(g: AppGraph, takeButtonOn: Boolean, appLockOn: Boolean, now: Long): WidgetSnapshot =
            WidgetSnapshot.read(g.repo, takeButtonOn, appLockOn, now)

        /**
         * The labelled groups of [snap] ("Person 1" / "Persona 1" while the default person has no name).
         * [plannedAt] = dose id → planned time, to give each person of a due-now slot their own time.
         */
        fun groups(context: Context, snap: WidgetSnapshot, plannedAt: Map<String, Long> = emptyMap()): List<Group> {
            val byId = snap.people.associateBy { it.id }
            val numbered = { n: Int -> context.getString(R.string.widget_person_numbered, n) }
            return snap.groups.map { g ->
                Group(
                    PersonLabel.display(byId[g.personId], snap.people, numbered),
                    g.items,
                    g.items.mapNotNull { plannedAt[it.doseId] }.minOrNull(),
                )
            }
        }

        /**
         * v0.8: planned times of a due-now slot shared by several people, so "Alex · 9:00" is not shown for a dose of
         * Alex's due at 9:23 (the slot's time is only the earliest). Empty otherwise.
         */
        private suspend fun plannedAt(g: AppGraph, snap: WidgetSnapshot): Map<String, Long> {
            val slot = snap.slot ?: return emptyMap()
            if (slot.state != NextSlot.State.DUE_NOW || snap.groups.size < 2) return emptyMap()
            val ids = snap.groups.flatMap { it.items.map { i -> i.doseId } }
            return g.db.doses().byIds(ids).filter { !it.deleted }.associate { it.id to it.plannedAt }
        }

        /** Reads what to show. Never throws; never logs anything (health data, names). */
        suspend fun load(context: Context): WidgetData {
            val now = System.currentTimeMillis()
            val data = runCatching {
                val g = context.graph
                val s = g.settings.current()
                val snap = snapshot(g, s.widgetTakeButton, s.appLockEnabled, now)
                val marks = WidgetTakeMarks.read(context)
                // "Logged at" only while those doses are still TAKEN: an undo in Today removes the line.
                val logged = marks.logged?.takeIf { l ->
                    WidgetLayout.loggedVisible(l.atMs, now) &&
                        g.db.doses().byIds(l.ids).let { rows -> rows.size == l.ids.size && rows.all { !it.deleted && it.status == DoseStatus.TAKEN } }
                }
                WidgetData(
                    slot = snap.slot,
                    // App lock on means the user wants privacy: names stay hidden whatever the widget switch says.
                    hideNames = s.widgetHideNames || s.appLockEnabled,
                    nowMs = now,
                    takeButtonOn = s.widgetTakeButton,
                    offer = snap.offer,
                    loggedAtMs = logged?.atMs,
                    refusedAtMs = marks.refusedAtMs?.takeIf { WidgetLayout.refusedVisible(it, now) },
                    groups = groups(context, snap, plannedAt(g, snap)),
                    nobody = snap.nobody,
                )
            }.getOrElse { WidgetData(null, hideNames = true, nowMs = now) }
            // An offer must not outlive its validity, and the status lines must disappear on time.
            // v0.8: the worker can run late on newer Android versions; a plain (non-waking) alarm redraws on time.
            val refreshAt = WidgetLayout.nextRefreshAt(data)
            WidgetRefreshWorker.scheduleAt(context, refreshAt)
            WidgetRefreshAlarm.scheduleAt(context, refreshAt)
            return data
        }

        /**
         * Reloads on every [WidgetUpdater.refresh], when the settings the widget depends on change (names, lock, Take,
         * which people ring here) and when people are renamed/relabelled.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun updates(context: Context): Flow<WidgetData> {
            val look = runCatching {
                context.graph.settings.flow
                    .map { Look(it.widgetHideNames, it.appLockEnabled, it.widgetTakeButton, it.remindersOnThisDevice, it.ringMutedPeople) }
                    .distinctUntilChanged()
            }.getOrElse { flowOf(Look(hideNames = true, appLock = true, takeButton = false)) }
            val people = runCatching {
                context.graph.repo.observeEveryone()
                    .map { list -> list.map { PersonLook(it.id, it.name, it.label, it.sortOrder, it.deleted) } }
                    .catch { emit(emptyList()) }
                    .distinctUntilChanged()
            }.getOrElse { flowOf(emptyList()) }
            return combine(WidgetUpdater.ticks, look, people) { t, l, p -> Triple(t, l, p) }.mapLatest { load(context) }
        }
    }
}

package com.hazzatur.dosis.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.BuildConfig
import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.PersonLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps exactly ONE alarm armed: at the earliest pending reminder (dose due, snooze end, or re-alert).
 * [reconcile] is idempotent and serialized, so it is safe to call from anywhere, any number of times.
 *
 * v0.7 (plan §5.2): every ring path reads the slot's doses through `repo.alertPendingInSlot` (this device's ring scope),
 * and a slot is shown as one notification per person ([PersonSlotPoster]).
 */
class ReminderScheduler(private val context: Context, private val graph: AppGraph) {

    private val am = context.getSystemService(AlarmManager::class.java)
    private val mutex = Mutex()

    enum class Mode { ALARM_CLOCK, EXACT, INEXACT }

    @Volatile var lastMode: Mode? = null
        private set
    @Volatile var nextAt: Long? = null
        private set

    /** Minute of the plain notification posted because a fire failed (RT H6): the reconcile of that fire keeps it. */
    @Volatile private var keepFallbackMinute: Long? = null

    companion object {
        private const val TAG = "Dosis"
        /** RT H6: when [reconcile] fails, fire again (inexact) after this long. */
        const val RETRY_AFTER_MS = 15 * 60_000L

        fun canExact(context: Context): Boolean =
            Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    }

    fun canExact(): Boolean = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Its own request code, so the retry never replaces (and so never delays) the regular alarm. */
    private fun retryIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 3,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Rings a test reminder after [delayMs] through the same path as a real dose (an alarm-clock
     * alarm), so it also works with the phone locked. Its own request code: the dose alarm stays armed.
     */
    fun scheduleTest(delayMs: Long) {
        val pi = PendingIntent.getBroadcast(
            context, 2,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_TEST),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val at = System.currentTimeMillis() + delayMs
        try {
            if (!canExact()) throw SecurityException("no exact alarms")
            val show = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    private suspend fun applyPolicy() {
        val s = graph.settings.current()
        graph.repo.alertPolicy = DosisRepository.AlertPolicy(realertEveryMinutes = s.realertMinutes, maxAlerts = s.maxAlerts)
    }

    /** Never throws out of here without first arming an inexact retry alarm (RT H6: a broken DB must not stay silent). */
    suspend fun reconcile() {
        ReminderSafety.reconcileOrRetry(reconcile = { reconcileLocked() }, armRetry = ::armRetry)
        // Outside the mutex and never awaited: the widget re-reads the database on its own.
        runCatching { graph.widgets.refresh() }
    }

    private fun armRetry() {
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + RETRY_AFTER_MS, retryIntent())
            Log.w(TAG, "reconcile failed, retry alarm armed")
        } catch (e: Exception) {
            Log.w(TAG, "retry alarm not armed (${e.javaClass.simpleName})")
        }
    }

    private suspend fun reconcileLocked() = mutex.withLock {
        applyPolicy()
        val next = graph.repo.nextAlertAt()
        clearStaleNotifications()
        val pi = alarmIntent()
        if (next == null) {
            am.cancel(pi)
            nextAt = null
            return@withLock
        }
        val style = graph.settings.current().reminderStyle
        val mode = when {
            !canExact() -> Mode.INEXACT
            style == ReminderStyle.ALARM -> Mode.ALARM_CLOCK
            else -> Mode.EXACT
        }
        try {
            when (mode) {
                Mode.ALARM_CLOCK -> {
                    val show = PendingIntent.getActivity(
                        context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(next, show), pi)
                }
                Mode.EXACT -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
                Mode.INEXACT -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
            lastMode = mode
        } catch (e: SecurityException) {
            Log.w("Dosis", "exact alarm refused, falling back", e)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            lastMode = Mode.INEXACT
        }
        nextAt = next
    }

    // ------------------------------------------------------------------ per-person slot notifications (v0.7)

    private val slotData = object : SlotData {
        override suspend fun scopedPending(plannedAt: Long): List<DoseEntity> = graph.repo.alertPendingInSlot(plannedAt)
        override suspend fun meds(): Map<String, MedicationEntity> = graph.db.medications().all().associateBy { it.id }
        override suspend fun people(): List<PersonEntity> = graph.repo.everyoneShown()
        override suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long): Boolean = this@ReminderScheduler.isSuperseded(pending, nowMs)
    }

    private val notifier = object : SlotNotifier {
        override fun visible(): List<VisibleSlot> = graph.notifications.visibleSlotPersons()
        override suspend fun show(
            plannedAt: Long, group: PersonGroup, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
            isRealert: Boolean, silent: Boolean, refused: Boolean,
        ) = graph.notifications.showSlot(plannedAt, group, people, meds, isRealert = isRealert, silent = silent, refused = refused)

        override fun cancel(plannedAt: Long, key: String?) = graph.notifications.cancelSlot(plannedAt, key)
    }

    private val poster = PersonSlotPoster(slotData, notifier)

    /**
     * Remove slot notifications whose doses were all handled (e.g. in the app or on another device), are all
     * superseded by a later dose of the same medicine ("not logged": they no longer ring either), or no longer ring on
     * this device (a person muted here). Per (minute, person). Never throws: on any error the notification stays.
     */
    private suspend fun clearStaleNotifications() {
        poster.clearStale(keepLegacyMinute = keepFallbackMinute)
        // Stop ringing once every ringing slot was handled (in the app, from the notification, or on another device),
        // or nothing in it rings here any more. Any error = keep ringing.
        if (ReminderSafety.ringingHandled(AlarmService.ringing.value) { graph.repo.alertPendingInSlot(it) }) {
            AlarmService.silence(context)
        }
    }

    /**
     * After a Take / Snooze from a notification or the alarm page: re-post (silently) the persons of [plannedAt] who
     * still have doses ringing here, and cancel the rest. [drop] = person keys just snoozed (their notification goes,
     * as in v0.6); [dropAll] = every person (a person-free snooze). Never throws.
     */
    suspend fun refreshSlot(plannedAt: Long, drop: Collection<String> = emptyList(), dropAll: Boolean = false) =
        mutex.withLock { poster.refresh(plannedAt, drop.toSet(), dropAll) }

    /**
     * A Take was refused (its doses now span 2+ people): nothing was logged, so nothing is cancelled or silenced.
     * Re-posts the slot per person; [personKey]'s notification (every one for null) says it was not logged, with
     * sound unless the alarm service is ringing. Never throws.
     */
    suspend fun repostRefused(plannedAt: Long, personKey: String?) = mutex.withLock {
        val ringing = runCatching { AlarmService.ringing.value?.isNotEmpty() == true }.getOrDefault(false)
        poster.repostRefused(plannedAt, personKey, alarmRinging = ringing)
    }

    /** Any error = false: the notification stays. */
    private suspend fun isSuperseded(pending: List<DoseEntity>, now: Long): Boolean = try {
        val byMed = pending.map { it.medicationId }.distinct().associateWith { graph.db.doses().forMedication(it) }
        ReminderLogic.isSuperseded(pending, byMed, now)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /**
     * Alarm fired: notify every due slot, then arm the next alarm. Each slot is posted on its own (a slot that fails
     * gets a plain fallback notification), and the next alarm is armed whatever happens. If the due doses can't even be
     * read (RT H6: the database won't open), the plain notification is posted for "now" before the error goes on.
     */
    suspend fun fire() = try {
        ReminderLogic.fireThenArm(
            work = {
                ReminderSafety.notifyOrFallback(
                    notify = { notifyDue() },
                    fallback = {
                        val now = System.currentTimeMillis()
                        keepFallbackMinute = now / 60_000L
                        graph.notifications.showSlotFallback(now)
                    },
                )
            },
            armNext = { reconcile() },
        )
    } finally {
        keepFallbackMinute = null
    }

    private suspend fun notifyDue() {
        applyPolicy()
        val started = SystemClock.elapsedRealtime()
        val slots = graph.repo.collectDueAlerts()
        val collected = SystemClock.elapsedRealtime()
        // Bookkeeping above always runs (so turning reminders back on never replays old alerts); only the
        // ringing/notifying is skipped for doses this device doesn't ring for (scope: muted people, or a synced
        // phone set to "don't ring here"). collectDueAlerts returns only the ones that ring here.
        if (slots.isNotEmpty() && ringsOnThisDevice()) {
            val meds = loadMeds()
            // Alarm style: ring from our own service on the alarm stream; the slot notifications are then
            // posted silently. If the service can't start, the notifications keep their channel sound.
            // See ReminderLogic.ringsWithService for the exact-alarm gate. Any error deciding = channel sound.
            val ringing = try {
                ReminderLogic.ringsWithService(
                    alarmStyle = graph.settings.current().reminderStyle == ReminderStyle.ALARM,
                    canPost = graph.notifications.canPost(),
                    canExact = canExact(),
                ) && AlarmService.start(context, slots.keys.toLongArray())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            postSlots(slots.keys, meds, silent = ringing) { plannedAt -> slots[plannedAt].orEmpty().any { it.alertCount > 1 } }
            // Never awaited here: sync → applyRemote → reconcile() would deadlock on our mutex.
            if (ringing) graph.scope.launch { runCatching { graph.sync.onRinging() } }
        }
        // Debug builds only, numbers only (plan §5.2 perf check).
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "notifyDue: collect ${collected - started} ms, total ${SystemClock.elapsedRealtime() - started} ms, ${slots.size} slots")
        }
    }

    /** Null when they can't be read: every slot then gets the plain fallback notification. */
    private suspend fun loadMeds(): Map<String, MedicationEntity>? = try {
        graph.db.medications().all().associateBy { it.id }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Null when they can't be read: the slot's labels then fall back to "?" / the numbered name, never to silence. */
    private suspend fun loadPeople(): List<PersonEntity> = try {
        graph.repo.everyone()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * Posts each slot with every still-pending dose in it that rings here, one notification per person, so each
     * list is complete even if only one dose re-alerts.
     */
    private suspend fun postSlots(
        slots: Collection<Long>,
        meds: Map<String, MedicationEntity>?,
        silent: Boolean,
        isRealert: (Long) -> Boolean,
    ) {
        val people = loadPeople()
        ReminderLogic.postEach(
            slots,
            object : ReminderLogic.SlotPoster {
                override suspend fun post(plannedAt: Long) {
                    checkNotNull(meds) { "medications unavailable" }
                    poster.post(plannedAt, meds, people, isRealert = isRealert(plannedAt), silent = silent)
                }

                override suspend fun postFallback(plannedAt: Long) = graph.notifications.showSlotFallback(plannedAt)
            },
            // The exception type only: a message could hold a medicine name.
            onError = { e -> Log.w(TAG, "slot notification failed (${e.javaClass.simpleName}), posting the plain one") },
        )
    }

    /** False only when sync is connected AND the user chose not to ring on this phone. Any error = ring. */
    private suspend fun ringsOnThisDevice(): Boolean = runCatching {
        graph.settings.current().remindersOnThisDevice || !graph.sync.isConnected()
    }.getOrDefault(true)

    /**
     * The alarm service could not go to the foreground after the slot notifications were posted silently:
     * post them again with sound so the dose is not missed.
     */
    suspend fun repostWithSound(slots: LongArray) {
        if (slots.isEmpty()) return
        postSlots(slots.toList(), loadMeds(), silent = false) { true }
    }
}

// ====================================================================== pure parts (unit-tested, no Android calls)

/** RT H6 guards around the fire / reconcile path. */
internal object ReminderSafety {
    /**
     * Runs [notify]; if it throws (the due doses can't be read, e.g. the database won't open), posts [fallback] (the
     * alarm fired, so something is due) and rethrows. [fallback] never stops the error from propagating.
     */
    suspend fun notifyOrFallback(notify: suspend () -> Unit, fallback: suspend () -> Unit) {
        try {
            notify()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            try {
                fallback()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            throw e
        }
    }

    /**
     * True when the alarm may stop: every [ringing] slot has nothing left that rings here ([scopedPending] =
     * `alertPendingInSlot`, so a person muted meanwhile no longer keeps it ringing). The test alarm (empty), nothing
     * ringing, or any error = false (keep ringing).
     */
    suspend fun ringingHandled(ringing: LongArray?, scopedPending: suspend (Long) -> List<DoseEntity>): Boolean = try {
        ringing != null && ringing.isNotEmpty() && ringing.all { scopedPending(it).isEmpty() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    /** Runs [reconcile]; if it throws, arms an inexact retry alarm ([armRetry]) and rethrows. */
    suspend fun reconcileOrRetry(reconcile: suspend () -> Unit, armRetry: () -> Unit) {
        try {
            reconcile()
        } catch (e: CancellationException) {
            runCatching { armRetry() }
            throw e
        } catch (e: Throwable) {
            runCatching { armRetry() }
            throw e
        }
    }
}

/** One person's part of a slot (plan §5.2). [key] = the person id, or [PersonSlots.UNKNOWN_KEY] for doses whose medicine isn't known here. */
internal data class PersonGroup(val key: String, val person: PersonEntity?, val doses: List<DoseEntity>)

/**
 * A visible slot notification: its minute and person key; null = the person-free one (v0.6 or the plain fallback).
 * [ids]: the doses it shows (null when it doesn't say, e.g. posted by an older build).
 */
internal data class VisibleSlot(val plannedAt: Long, val key: String?, val ids: List<String>? = null)

internal object PersonSlots {
    /** Key of the doses whose medicine (so whose person) is unknown on this device: they form their own "?" group. */
    const val UNKNOWN_KEY = "?"

    fun keyOf(dose: DoseEntity, meds: Map<String, MedicationEntity>): String = meds[dose.medicationId]?.personId ?: UNKNOWN_KEY

    /** The person id for repository calls (`snoozeSlot`); null for [UNKNOWN_KEY]. */
    fun personIdOf(key: String?): String? = key?.takeIf { it != UNKNOWN_KEY }

    /**
     * [pending] grouped by person: known people in display order ([PersonLabel.ordered], deleted ones included), then
     * ids unknown here (by id; they show "?"), then [UNKNOWN_KEY]. Doses keep their order inside a group.
     */
    fun group(pending: List<DoseEntity>, meds: Map<String, MedicationEntity>, people: List<PersonEntity>): List<PersonGroup> {
        if (pending.isEmpty()) return emptyList()
        val byId = people.associateBy { it.id }
        return pending.groupBy { keyOf(it, meds) }
            .map { (key, doses) -> PersonGroup(key, byId[key], doses) }
            .sortedWith(comparator(people) { it.key })
    }

    /** Orders anything keyed by person like [group] does. */
    fun <T> comparator(people: List<PersonEntity>, keyOf: (T) -> String): Comparator<T> {
        val rank = PersonLabel.ordered(people).withIndex().associate { (i, p) -> p.id to i }
        return compareBy<T>(
            { if (keyOf(it) == UNKNOWN_KEY) 2 else if (keyOf(it) in rank) 0 else 1 },
            { rank[keyOf(it)] ?: Int.MAX_VALUE },
            { keyOf(it) },
        )
    }
}

/** What the per-person poster reads (the repository, scoped). */
internal interface SlotData {
    /** The slot's pending doses that ring on this device (`repo.alertPendingInSlot`). */
    suspend fun scopedPending(plannedAt: Long): List<DoseEntity>
    suspend fun meds(): Map<String, MedicationEntity>
    /** Every person, tombstones included (labels). */
    suspend fun people(): List<PersonEntity>
    /** Any error = false. */
    suspend fun isSuperseded(pending: List<DoseEntity>, nowMs: Long): Boolean
}

/** The notification shade, per (minute, person). */
internal interface SlotNotifier {
    fun visible(): List<VisibleSlot>
    suspend fun show(
        plannedAt: Long, group: PersonGroup, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
        isRealert: Boolean, silent: Boolean, refused: Boolean,
    )
    /** [key] null = the person-free notification of that minute. */
    fun cancel(plannedAt: Long, key: String?)
}

/**
 * One notification per (minute, person) (DECIDED 5, plan §5.2). Only [post] throws (so [ReminderLogic.postEach] posts
 * the plain fallback); [refresh], [repostRefused] and [clearStale] never throw: on any error nothing is cancelled.
 */
internal class PersonSlotPoster(
    private val data: SlotData,
    private val notifier: SlotNotifier,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** The alarm fired: one notification per person with doses ringing here in [plannedAt]. Throws if any failed. */
    suspend fun post(plannedAt: Long, meds: Map<String, MedicationEntity>, people: List<PersonEntity>, isRealert: Boolean, silent: Boolean) {
        val groups = PersonSlots.group(data.scopedPending(plannedAt), meds, people)
        var failure: Throwable? = null
        for (g in groups) {
            try {
                notifier.show(plannedAt, g, people, meds, isRealert = isRealert, silent = silent, refused = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (failure == null) failure = e
            }
        }
        failure?.let { throw it }
        // The person-free one (v0.6, or an earlier plain fallback) is replaced by the per-person ones.
        if (groups.isNotEmpty()) notifier.cancel(plannedAt, null)
    }

    /** See [ReminderScheduler.refreshSlot]. */
    suspend fun refresh(plannedAt: Long, drop: Set<String> = emptySet(), dropAll: Boolean = false) = quietly {
        val visible = notifier.visible().filter { it.plannedAt == plannedAt }.map { it.key }.distinct()
        val pending = data.scopedPending(plannedAt)
        val meds = data.meds()
        val people = data.people()
        val nowMs = now()
        val keep = PersonSlots.group(pending, meds, people)
            .filter { !dropAll && it.key !in drop && !data.isSuperseded(it.doses, nowMs) }
        val failed = showAll(plannedAt, keep, people, meds) { false }
        val keepKeys = keep.map { it.key }.toSet()
        for (k in visible) {
            when {
                // The person-free one goes when nothing is left to show, or once the per-person ones replace it.
                k == null -> if (keep.isEmpty() || failed.isEmpty()) notifier.cancel(plannedAt, null)
                k !in keepKeys -> notifier.cancel(plannedAt, k)
            }
        }
    }

    /** See [ReminderScheduler.repostRefused]. Nothing is cancelled except a person-free one replaced by per-person ones. */
    suspend fun repostRefused(plannedAt: Long, key: String?, alarmRinging: Boolean) = quietly {
        val meds = data.meds()
        val people = data.people()
        val groups = PersonSlots.group(data.scopedPending(plannedAt), meds, people)
        if (groups.isEmpty()) return@quietly
        val refusedKeys = if (key != null && groups.any { it.key == key }) setOf(key) else groups.map { it.key }.toSet()
        val failed = showAll(plannedAt, groups, people, meds, alarmRinging) { it in refusedKeys }
        if (failed.isEmpty() && key == null) notifier.cancel(plannedAt, null)
    }

    /** Cancels each visible (minute, person) whose doses ringing here are gone or superseded. Never throws. */
    suspend fun clearStale(keepLegacyMinute: Long? = null) = quietly {
        val visible = notifier.visible()
        if (visible.isEmpty()) return@quietly
        val meds = data.meds()
        val nowMs = now()
        for ((slot, items) in visible.groupBy { it.plannedAt }) {
            quietly {
                val pending = data.scopedPending(slot)
                val byKey = pending.groupBy { PersonSlots.keyOf(it, meds) }
                val visibleKeys = items.map { it.key }.distinct()
                // A person's notification whose doses now belong to someone else (a sync, e.g. the v0.7 full re-pull
                // after an update, or a move on another device): its doses are still due, only their person changed.
                var legacyRehome = false
                for (key in visibleKeys) {
                    if (key == null) {
                        if (keepLegacyMinute != null && slot / 60_000L == keepLegacyMinute) continue
                        if (pending.isEmpty() || data.isSuperseded(pending, nowMs)) notifier.cancel(slot, null)
                    } else {
                        val mine = byKey[key]
                        if (mine == null && pending.isNotEmpty() && items.any { it.key == key && it.ids == null }) legacyRehome = true
                        if (mine == null || data.isSuperseded(mine, nowMs)) notifier.cancel(slot, key)
                    }
                }
                // ...so post (silently) the people who now hold them, or the reminder would vanish from the shade
                // while the alarm still rings. Only doses a notification showed: one the user swiped away or snoozed
                // is never brought back.
                val shownIds = items.filter { it.key != null }.flatMap { it.ids.orEmpty() }.toSet()
                val moved = pending.filter { (legacyRehome || it.id in shownIds) && PersonSlots.keyOf(it, meds) !in visibleKeys }
                if (moved.isNotEmpty()) {
                    val people = data.people()
                    val movedKeys = moved.map { PersonSlots.keyOf(it, meds) }.toSet()
                    val missing = PersonSlots.group(pending, meds, people)
                        .filter { it.key in movedKeys && !data.isSuperseded(it.doses, nowMs) }
                    if (missing.isNotEmpty()) showAll(slot, missing, people, meds) { false }
                }
            }
        }
    }

    /** Shows each group (silently, except refused ones unless the alarm rings); returns the keys that failed. */
    private suspend fun showAll(
        plannedAt: Long, groups: List<PersonGroup>, people: List<PersonEntity>, meds: Map<String, MedicationEntity>,
        alarmRinging: Boolean = false, refused: (String) -> Boolean,
    ): Set<String> {
        val failed = mutableSetOf<String>()
        for (g in groups) {
            val r = refused(g.key)
            try {
                notifier.show(
                    plannedAt, g, people, meds,
                    isRealert = g.doses.any { it.alertCount > 1 },
                    silent = !r || alarmRinging,
                    refused = r,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed += g.key
            }
        }
        return failed
    }

    private suspend inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }
}

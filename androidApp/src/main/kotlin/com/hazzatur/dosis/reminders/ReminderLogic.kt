package com.hazzatur.dosis.reminders

import android.media.AudioManager
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.repo.DoseLogic
import com.hazzatur.dosis.shared.repo.DoseState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The decisions of the reminder path, kept free of Android calls so they can be unit-tested
 * (ReminderLogicTest). The Android code in [ReminderScheduler], [AlarmService] and [Notifications] only wires them up.
 */
internal object ReminderLogic {

    /** Posts the notification of one slot; [postFallback] is the plain last resort when [post] failed. */
    interface SlotPoster {
        suspend fun post(plannedAt: Long)
        suspend fun postFallback(plannedAt: Long)
    }

    /**
     * One alarm fire: [work] notifies the due slots, then [armNext] arms the next alarm whatever happened
     * (an exception, or the receiver's time budget cancelling us). Exceptions from [work] still propagate.
     */
    suspend fun fireThenArm(work: suspend () -> Unit, armNext: suspend () -> Unit) {
        try {
            work()
        } finally {
            withContext(NonCancellable) { armNext() }
        }
    }

    /**
     * Posts every slot, each on its own: a slot that fails gets the fallback and the rest still get posted.
     * Never throws, except to propagate cancellation. [onError] gets the failure (log its type only: no health data).
     */
    suspend fun postEach(slots: Collection<Long>, poster: SlotPoster, onError: (Throwable) -> Unit = {}) {
        for (plannedAt in slots) {
            try {
                poster.post(plannedAt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                runCatching { onError(e) }
                try {
                    poster.postFallback(plannedAt)
                } catch (c: CancellationException) {
                    throw c
                } catch (f: Throwable) {
                    runCatching { onError(f) }
                }
            }
        }
    }

    /**
     * Whether a reminder (real or test) rings from [AlarmService]; otherwise the notification keeps its channel sound.
     * Without the exact-alarm permission Android 17+ mutes background alarm audio, so we only ring ourselves when we
     * hold it (always true in foss).
     */
    fun ringsWithService(alarmStyle: Boolean, canPost: Boolean, canExact: Boolean): Boolean =
        alarmStyle && canPost && canExact

    enum class RingOutcome {
        /** The player is playing; nothing else to do. */
        RING,
        /** Keep the player (it may still be audible) and post the slots again with their channel sound too. */
        RING_AND_REPOST,
        /** No sound could start: post the slots again with their channel sound. */
        REPOST,
    }

    /** API level of Android 17, where background audio hardening can mute a player whose focus request was refused. */
    const val API_AUDIO_HARDENING = 37

    /** What to do after trying to start the alarm sound with [focusResult] from requestAudioFocus. */
    fun ringOutcome(sdk: Int, focusResult: Int, playerStarted: Boolean): RingOutcome = when {
        !playerStarted -> RingOutcome.REPOST
        sdk >= API_AUDIO_HARDENING && focusResult == AudioManager.AUDIOFOCUS_REQUEST_FAILED -> RingOutcome.RING_AND_REPOST
        else -> RingOutcome.RING
    }

    /**
     * A visible slot whose pending doses are ALL "not logged" (a later dose of the same medicine is already due,
     * see [DoseLogic.classify]): its notification can go. A slot that is merely overdue, or that still has one
     * dose that is due, is kept. [dosesByMed] holds every dose of each medicine in [pending].
     */
    fun isSuperseded(pending: List<DoseEntity>, dosesByMed: Map<String, List<DoseEntity>>, nowMs: Long): Boolean {
        if (pending.isEmpty()) return false
        val states = HashMap<String, DoseState>()
        for (doses in dosesByMed.values) states.putAll(DoseLogic.classify(doses, nowMs))
        return pending.all { states[it.id] == DoseState.NOT_LOGGED }
    }

    /**
     * Title and text of the plain notification posted when a slot's own notification could not be built.
     * Fixed text, never from resources and never formatted, so a broken translation can't break it too.
     * No medicine names: it is safe on the lock screen.
     */
    fun fallbackText(language: String): Pair<String, String> = when (language) {
        "es" -> "Es hora de tu medicina" to "Abre Dosis para ver qué medicinas tomar."
        else -> "Time for your medicine" to "Open Dosis to see which doses are due."
    }
}

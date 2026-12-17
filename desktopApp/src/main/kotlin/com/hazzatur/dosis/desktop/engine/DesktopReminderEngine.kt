package com.hazzatur.dosis.desktop.engine

import com.hazzatur.dosis.data.ReminderStyle
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.desktop.DesktopPrefs
import com.hazzatur.dosis.desktop.Log
import com.hazzatur.dosis.desktop.notify.DesktopNotice
import com.hazzatur.dosis.desktop.notify.Notifier
import com.hazzatur.dosis.desktop.notify.NotifierCaps
import com.hazzatur.dosis.desktop.notify.NotifierListener
import com.hazzatur.dosis.desktop.sound.AlarmSound
import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.reminders.AlertPlan
import com.hazzatur.dosis.sync.CatchUpNotices
import com.hazzatur.dosis.sync.CommonSyncController
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.desk_honesty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** Raises the main window (no daemon, no actions, or the user clicked the notification). */
fun interface WindowControl {
    fun raise()
}

/**
 * The desktop's reminders, running inside the app process (there is no OS alarm to wake us): a loop that ticks every
 * [tickMs] of wall-clock time, and exactly at the next reminder when that is sooner. Each tick:
 *  1. re-reads the time zone (`TZ`, then `/etc/localtime`);
 *  2. after a suspend, a new day or a zone change, extends the schedules (DosisRepository.extendHorizons);
 *  3. FIRE: notifies every due slot (AlertPlan.collect does the bookkeeping through DosisRepository: re-alerts up to
 *     the user's cap, superseded doses stop). An alert that is > 2 min late is a catch-up: with sync on, one pull
 *     from the server first (≤ 20 s), skipped if it was logged elsewhere meanwhile, else the "check your phone
 *     first" copy (notification + the Today card through CatchUpNotices);
 *  4. THEN ARM: closes notifications of slots that were handled (here, from the notification, or on another device)
 *     or superseded, stops the sound when every ringing slot was handled, and computes the next reminder.
 * Fire-then-arm: step 4 runs whatever happened in step 3. Never throws (codes only in the log).
 *
 * Notifications have no medicine names unless the user turned them on, and never while the desktop is in Do Not
 * Disturb ("Inhibited"): then there is also no sound and no window is raised. Without a notification service, or one
 * without action buttons, the main window is raised instead (only when not inhibited). No always-on-top window.
 *
 * v0.7 (plan §5.4, DECIDED 5): one notification per (minute, person), each with the person's label (always) and its
 * own Take, which logs exactly the dose ids it shows (`takeShown`); a refused Take (the ids now span 2+ people) logs
 * nothing, keeps ringing and re-posts the notification with a "not logged" line. What rings, and every clean-up, is
 * scoped to the people this computer rings for (`repo.alertPendingInSlot`, RingScope wired in [DesktopRingScope]).
 */
class DesktopReminderEngine(
    private val repo: DosisRepository,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val prefs: DesktopPrefs,
    private val clock: Clock,
    private val notifier: Notifier,
    private val sound: AlarmSound,
    private val texts: ReminderTexts,
    private val scope: CoroutineScope,
    private val window: WindowControl = WindowControl {},
    private val sync: () -> SyncUi? = { null },
    private val zones: ZoneWatcher? = ZoneWatcher(),
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val tickMs: Long = 30_000,
    private val testDelayMs: Long = 10_000,
) : ReminderHost {

    private val mutex = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val ringingState = MutableStateFlow(false)
    override val ringing: StateFlow<Boolean> = ringingState

    private val nextState = MutableStateFlow<Long?>(null)

    /** The next reminder (epoch ms), for the tray menu. */
    val next: StateFlow<Long?> = nextState

    /** A visible notification: its minute and person key (null = the person-free plain fallback). */
    internal data class ShownKey(val plannedAt: Long, val person: String?)

    /** (minute, person) → notification id on the server. */
    private val shown = ConcurrentHashMap<ShownKey, Int>()

    /** Notification id → exactly the dose ids it shows: its Take logs these and nothing else (RT C4). */
    private val shownIds = ConcurrentHashMap<Int, List<String>>()
    private val catchUps: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    @Volatile private var ringingSlots: Set<Long> = emptySet()
    private var ringJob: Job? = null
    @Volatile private var testId = 0
    private var lastTickAt: Long? = null
    private var lastHorizonDay: LocalDate? = null

    /** How many times each kind of thing happened (tests and the log). */
    val stats = Stats()

    class Stats {
        @Volatile var ticks = 0
        @Volatile var pulls = 0
        @Volatile var raises = 0
        @Volatile var fallbacks = 0
    }

    init {
        notifier.setListener(object : NotifierListener {
            override fun onAction(id: Int, key: String) {
                scope.launch { handleAction(id, key) }
            }

            override fun onClosed(id: Int, reason: Int) {
                scope.launch { handleClosed(id, reason) }
            }
        })
    }

    private fun nowMs() = clock.now().toEpochMilliseconds()

    // ---------- ReminderHost ----------

    override fun nextAlarmAt(): Long? = nextState.value

    /** Re-plans after a data or settings change: wakes the loop (never waits for it: callers may hold the DB). */
    override suspend fun reconcile() = wakeUp()

    override suspend fun soundChanged() = wakeUp()

    /** Settings → test reminder and the first-run sheet: a reminder in [testDelayMs] through the real path. */
    override suspend fun showTest() {
        scope.launch {
            delay(testDelayMs)
            safely("test_failed") { fireTest() }
        }
    }

    override val honestyText: StringResource get() = Res.string.desk_honesty

    /** Asks the loop for a tick now. Non-blocking: safe from the repository's write path. */
    fun wakeUp() {
        wake.trySend(Unit)
    }

    // ---------- loop ----------

    /** Runs until cancelled (the app's LaunchedEffect). */
    suspend fun run() {
        while (coroutineContext.isActive) {
            tick()
            val now = nowMs()
            val wait = nextState.value?.let { (it - now).coerceIn(MIN_WAIT_MS, tickMs) } ?: tickMs
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    /** One tick (see the class comment). Never throws, except to propagate cancellation. */
    suspend fun tick() = mutex.withLock {
        stats.ticks++
        val now = nowMs()
        try {
            val resumed = lastTickAt?.let { now - it > SUSPEND_GAP_MS } ?: false
            lastTickAt = now
            val zoneChanged = zones?.refresh() == true
            val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone()).date
            if (resumed) (sync() as? CommonSyncController)?.onResume()
            if (zoneChanged || resumed || lastHorizonDay != today) {
                safely("horizon_failed") { repo.extendHorizons() }
                lastHorizonDay = today
            }
            safely("fire_failed") { fireDue(now) }
        } finally {
            safely("arm_failed") { arm(nowMs()) }
        }
    }

    // ---------- fire ----------

    /** Y's recipe: AlertPlan.collect (bookkeeping), pull before catch-ups, skip what was handled meanwhile, ring. */
    private suspend fun fireDue(now: Long) {
        val s = settings.current()
        val plan = AlertPlan.collect(repo, DosisRepository.AlertPolicy(realertEveryMinutes = s.realertMinutes, maxAlerts = s.maxAlerts), GRACE_MS)
        if (plan.isEmpty) return
        var slots = plan.slots
        if (plan.catchUp.isNotEmpty()) {
            pullBeforeCatchUp()
            val t = nowMs()
            slots = slots.filter { sl -> !sl.catchUp || !slotHandled(sl.plannedAt, t) }
        }
        slots.filter { it.catchUp }.forEach { catchUps += it.plannedAt }
        if (slots.isEmpty() || !ringsHere()) return
        for (sl in slots) if (sl.plannedAt in catchUps) CatchUpNotices.post(sl.plannedAt)

        val caps = notifier.caps()
        if (!caps.daemon) caps.code?.let { Log.w(it) }
        val names = !caps.inhibited && runCatching { prefs.current().notificationNames }.getOrDefault(false)
        val meds = loadMeds()
        val people = loadPeople()
        val soundStarted = if (caps.inhibited) false else startRing(slots.map { it.plannedAt }.toSet(), loop = s.reminderStyle == ReminderStyle.ALARM)
        for (sl in slots) {
            try {
                post(sl, caps, names, meds, people, soundStarted, s.snoozeMinutes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("slot_notification_failed", e::class)
                postFallback(sl.plannedAt, caps, soundStarted)
            }
        }
        if ((!caps.daemon || !caps.actions) && !caps.inhibited) raise()
    }

    /** With sync on, one pull before a catch-up rings (≤ 20 s): the dose may already be logged on the phone. */
    private suspend fun pullBeforeCatchUp() {
        val sy = sync() ?: return
        if (sy is CommonSyncController) {
            if (!sy.isConnected()) return
            stats.pulls++
            sy.pullBeforeCatchUp(PULL_BEFORE_CATCH_UP_MS)
            return
        }
        val connected = try {
            sy.isConnected()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            false
        }
        if (!connected) return
        stats.pulls++
        withTimeoutOrNull(PULL_BEFORE_CATCH_UP_MS) {
            safely("pull_before_catch_up_failed") { sy.syncNow() }
        }
    }

    /** False only when sync is connected AND the user chose not to ring on this computer. Any error = ring. */
    private suspend fun ringsHere(): Boolean = try {
        when (val sy = sync()) {
            null -> true
            is CommonSyncController -> sy.ringsOnThisDevice()
            else -> settings.current().remindersOnThisDevice || !sy.isConnected()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        true
    }

    private suspend fun loadMeds(): Map<String, MedicationEntity>? = try {
        db.medications().all().associateBy { it.id }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /** Every person, tombstones included (labels). Null when unreadable: labels then fall back to "?", never silence. */
    private suspend fun loadPeople(): List<PersonEntity>? = try {
        repo.everyoneShown()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w("people_unavailable", e::class)
        null
    }

    /**
     * One notification per person who alerts now in [sl] (DECIDED 5). Each shows that person's doses that ring here
     * (`alertPendingInSlot`), and its Take carries exactly those ids. Throws when a notification could not be built
     * (the caller posts the plain fallback for the minute).
     */
    private suspend fun post(
        sl: AlertPlan.Slot,
        caps: NotifierCaps,
        names: Boolean,
        meds: Map<String, MedicationEntity>?,
        people: List<PersonEntity>?,
        soundStarted: Boolean,
        snoozeMinutes: Int,
    ) {
        val slot = sl.plannedAt
        val pending = repo.alertPendingInSlot(slot)
        if (pending.isEmpty()) return
        if (!caps.daemon) return
        checkNotNull(meds) { "medications unavailable" }
        val ppl = people.orEmpty()
        val alerting = sl.doses.groupBy { PersonSlots.keyOf(it, meds) }
        // Only the people who alert now: a person who snoozed this minute stays quiet while another re-alerts.
        val groups = PersonSlots.group(pending, meds, ppl).filter { it.key in alerting }
        var posted = 0
        for (g in groups) {
            val isRealert = alerting[g.key].orEmpty().any { it.alertCount > 1 }
            val ok = show(slot, g, caps, names, meds, ppl, isRealert, snoozeMinutes, refused = false, soundHint = !soundStarted && !caps.inhibited, suppressSound = soundStarted)
            if (ok) posted++ else postFallback(slot, caps, soundStarted)
        }
        // The person-free one (an earlier plain fallback) is replaced by the per-person ones.
        if (posted > 0 && posted == groups.size) forget(ShownKey(slot, null))?.let { notifier.close(it) }
    }

    /** Shows (or replaces) one (minute, person) notification. False when the service did not show it. */
    private suspend fun show(
        slot: Long,
        g: PersonGroup,
        caps: NotifierCaps,
        names: Boolean,
        meds: Map<String, MedicationEntity>,
        people: List<PersonEntity>,
        isRealert: Boolean,
        snoozeMinutes: Int,
        refused: Boolean,
        soundHint: Boolean,
        suppressSound: Boolean,
    ): Boolean {
        val time = texts.time(slot)
        val label = PersonSlots.label(g, people, numberedTexts(people))
        val body = buildList {
            if (refused) add(texts.takeRefused())
            if (slot in catchUps) add(texts.catchUp(time))
            if (names) {
                g.doses.mapNotNull { meds[it.medicationId] }.forEach { add(texts.medLine(it)) }
            } else {
                add(texts.openToSee())
            }
        }.joinToString("\n")
        val title = texts.personTitle(label, g.doses.size, time).let { if (isRealert) texts.again() + " · " + it else it }
        val actions = if (caps.actions) {
            val take = if (PersonSlots.single(people)) texts.takeAll() else texts.takeAllPerson(label)
            listOf(Notifier.ACTION_DEFAULT to texts.open(), Notifier.ACTION_TAKE to take, Notifier.ACTION_SNOOZE to texts.snooze(snoozeMinutes))
        } else {
            emptyList()
        }
        val key = ShownKey(slot, g.key)
        val notice = DesktopNotice(title, body, actions, soundHint = soundHint, suppressSound = suppressSound)
        val id = notifier.show(notice, shown[key] ?: 0) ?: return false
        remember(key, id, g.doses.map { it.id })
        return true
    }

    /** The fallback words for unnamed people ("Person 1"), read before [PersonSlots.label] needs them. */
    private suspend fun numberedTexts(people: List<PersonEntity>): (Int) -> String {
        val words = (1..people.size + 1).associateWith { texts.numbered(it) }
        return { n -> words[n] ?: "$n" }
    }

    private fun remember(key: ShownKey, id: Int, ids: List<String>?) {
        val old = shown.put(key, id)
        if (old != null && old != id) shownIds.remove(old)
        if (ids != null) shownIds[id] = ids else shownIds.remove(id)
    }

    /** Drops [key] from the bookkeeping; returns its notification id (to close it). */
    private fun forget(key: ShownKey): Int? = shown.remove(key)?.also { shownIds.remove(it) }

    /** The plain last resort: fixed words, no names, no actions; and the window when even that fails. */
    private suspend fun postFallback(slot: Long, caps: NotifierCaps, soundStarted: Boolean) {
        stats.fallbacks++
        val (title, body) = texts.fallback()
        val key = ShownKey(slot, null)
        val id = if (caps.daemon) {
            notifier.show(DesktopNotice(title, body, emptyList(), soundHint = !soundStarted && !caps.inhibited, suppressSound = soundStarted), shown[key] ?: 0)
        } else {
            null
        }
        if (id != null) remember(key, id, null) else if (!caps.inhibited) raise()
    }

    private suspend fun fireTest() {
        val caps = notifier.caps()
        val s = settings.current()
        val soundStarted = if (caps.inhibited) false else startRing(emptySet(), loop = s.reminderStyle == ReminderStyle.ALARM)
        if (caps.daemon) {
            val actions = if (caps.actions) listOf(Notifier.ACTION_DEFAULT to texts.open()) else emptyList()
            val id = notifier.show(DesktopNotice(texts.testTitle(), texts.testBody(), actions, soundHint = !soundStarted && !caps.inhibited, suppressSound = soundStarted), testId)
            if (id != null) testId = id
        }
        if ((!caps.daemon || !caps.actions) && !caps.inhibited) raise()
    }

    private fun raise() {
        stats.raises++
        runCatching { window.raise() }.onFailure { Log.w("raise_failed", it::class) }
    }

    // ---------- sound ----------

    /** Starts ringing for [slots] (≤ 3 min). True when a sound actually started. */
    private fun startRing(slots: Set<Long>, loop: Boolean): Boolean {
        ringingSlots = slots
        ringJob?.cancel()
        ringingState.value = true
        val started = try {
            sound.start(RING_MAX_MS, loop)
        } catch (e: Throwable) {
            Log.w("sound_failed", e::class)
            false
        }
        ringJob = scope.launch {
            delay(RING_MAX_MS)
            stopRing()
        }
        return started
    }

    fun stopRing() {
        runCatching { sound.stop() }
        ringingSlots = emptySet()
        ringingState.value = false
        ringJob?.cancel()
        ringJob = null
    }

    // ---------- arm ----------

    private suspend fun arm(now: Long) {
        // "Reminders on this device" turned off while connected: silence and clear this computer.
        if (!ringsHere()) {
            if (ringingState.value && ringingSlots.isNotEmpty()) stopRing()
            for (key in shown.keys.toList()) forget(key)?.let { notifier.close(it) }
        }
        // Each visible (minute, person) goes when that person's doses ringing here are gone or superseded (a muted
        // person included); the person-free one when the minute's are. Any error: that minute's notifications stay.
        for ((slot, keys) in shown.keys.toList().groupBy { it.plannedAt }) {
            safely("clear_failed") {
                val pending = repo.alertPendingInSlot(slot)
                val meds = if (keys.any { it.person != null }) loadMeds() ?: return@safely else emptyMap()
                val byPerson = pending.groupBy { PersonSlots.keyOf(it, meds) }
                // Doses a person's notification showed that now belong to someone else (a sync: the v0.7 full re-pull
                // after an update, a move on another device) are still due: show them for their new people, silently.
                // Only doses a notification showed: one the user closed or snoozed is never brought back.
                val visible = keys.mapNotNull { it.person }.toSet()
                val shownHere = keys.filter { it.person != null }.flatMap { k -> shown[k]?.let { shownIds[it] }.orEmpty() }.toSet()
                val moved = pending.filter { it.id in shownHere && PersonSlots.keyOf(it, meds) !in visible }
                for (key in keys) {
                    val mine = if (key.person == null) pending else byPerson[key.person].orEmpty()
                    if (mine.isEmpty() || isSuperseded(mine, now)) forget(key)?.let { notifier.close(it) }
                }
                if (moved.isNotEmpty()) rehome(slot, pending, meds, moved.map { PersonSlots.keyOf(it, meds) }.toSet(), now)
            }
        }
        for (slot in catchUps.toList()) if (slotHandled(slot, now)) catchUps.remove(slot)
        CatchUpNotices.retainOnly(catchUps.toSet())
        val ringingNow = ringingSlots
        if (ringingState.value && ringingNow.isNotEmpty() && ringingNow.all { slotHandled(it, now) }) stopRing()
        nextState.value = repo.nextAlertAt()
    }

    private suspend fun rehome(slot: Long, pending: List<DoseEntity>, meds: Map<String, MedicationEntity>, movedTo: Set<String>, now: Long) {
        val caps = notifier.caps()
        if (!caps.daemon) return
        val names = !caps.inhibited && runCatching { prefs.current().notificationNames }.getOrDefault(false)
        val snooze = runCatching { settings.current().snoozeMinutes }.getOrDefault(10)
        val people = loadPeople().orEmpty()
        for (g in PersonSlots.group(pending, meds, people)) {
            if (g.key !in movedTo || isSuperseded(g.doses, now)) continue
            show(slot, g, caps, names, meds, people, isRealert = false, snoozeMinutes = snooze, refused = false, soundHint = false, suppressSound = true)
        }
    }

    /** Every dose of [slot] that rings here was handled or superseded (scoped: a muted person's doses don't count). */
    private suspend fun slotHandled(slot: Long, now: Long): Boolean {
        val pending = repo.alertPendingInSlot(slot)
        return pending.isEmpty() || isSuperseded(pending, now)
    }

    /** Any error = false: the notification stays. */
    private suspend fun isSuperseded(pending: List<DoseEntity>, now: Long): Boolean = try {
        val byMed = pending.map { it.medicationId }.distinct().associateWith { db.doses().forMedication(it) }
        AlertPlan.isSuperseded(pending, byMed, now)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false
    }

    // ---------- notification callbacks ----------

    private fun keyOf(id: Int): ShownKey? = shown.entries.firstOrNull { it.value == id }?.key

    internal suspend fun handleAction(id: Int, key: String) = safely("action_failed") {
        if (id == testId && id != 0) {
            stopRing()
            if (key == Notifier.ACTION_DEFAULT) raise()
            return@safely
        }
        val shownKey = keyOf(id) ?: return@safely
        val slot = shownKey.plannedAt
        when (key) {
            Notifier.ACTION_TAKE -> {
                // Exactly the doses this notification showed (RT C4); a person-free one (no ids) = the guarded legacy entry.
                val ids = shownIds[id]
                val taken = if (ids != null) repo.takeShown(ids) else repo.takeAllInSlotOrNull(slot)
                if (taken == null) {
                    // Refused (the doses now belong to 2+ people): nothing logged, keep ringing, show it again.
                    repostRefused(shownKey)
                    return@safely
                }
                stopRing()
                forget(shownKey)?.let { notifier.close(it) }
            }
            Notifier.ACTION_SNOOZE -> {
                stopRing()
                repo.snoozeSlot(slot, settings.current().snoozeMinutes, PersonSlots.personIdOf(shownKey.person))
                forget(shownKey)?.let { notifier.close(it) }
            }
            else -> {
                stopRing()
                raise()
            }
        }
        wakeUp()
    }

    /**
     * A refused Take: the notification stays (re-posted with the "not logged" line, replacing itself) and nothing is
     * silenced. Its sound: the service's own unless Dosis is ringing. When nothing of that person is left, the next
     * tick closes it as usual.
     */
    private suspend fun repostRefused(key: ShownKey) {
        // The person-free notification (plain fallback) has no Take: it simply stays.
        if (key.person == null) return
        val caps = notifier.caps()
        if (!caps.daemon) return
        val meds = loadMeds() ?: return
        val people = loadPeople().orEmpty()
        val pending = repo.alertPendingInSlot(key.plannedAt)
        val g = PersonSlots.group(pending, meds, people).firstOrNull { it.key == key.person } ?: return
        val names = !caps.inhibited && runCatching { prefs.current().notificationNames }.getOrDefault(false)
        val ringingNow = ringingState.value
        val ok = show(
            key.plannedAt, g, caps, names, meds, people,
            isRealert = g.doses.any { it.alertCount > 1 },
            snoozeMinutes = settings.current().snoozeMinutes,
            refused = true,
            soundHint = !ringingNow && !caps.inhibited,
            suppressSound = ringingNow,
        )
        if (!ok) Log.w("refused_repost_failed")
    }

    internal suspend fun handleClosed(id: Int, reason: Int) = safely("closed_failed") {
        if (id == testId && id != 0) {
            testId = 0
            stopRing()
            return@safely
        }
        val key = keyOf(id) ?: return@safely
        forget(key)
        // Dismissed by the user: they saw it. The dose stays pending and re-alerts as usual.
        if (reason == Notifier.CLOSED_DISMISSED && key.plannedAt in ringingSlots) stopRing()
    }

    /** Shuts the notifications of this process down (Quit). */
    suspend fun shutdown() {
        stopRing()
        for (id in shown.values.toList()) runCatching { notifier.close(id) }
        shown.clear()
        shownIds.clear()
        notifier.shutdown()
    }

    private suspend inline fun safely(code: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(code, e::class)
        }
    }

    companion object {
        /** A gap this long between two ticks means the computer was suspended (or the process stopped). */
        const val SUSPEND_GAP_MS = 90_000L

        /** The longest a reminder rings (sound loop) for one alert. */
        const val RING_MAX_MS = 3 * 60_000L

        /** At most this long waiting for the server before a catch-up rings anyway. */
        const val PULL_BEFORE_CATCH_UP_MS = 20_000L

        /** Doses due within this are fired now (the loop wakes exactly at the next reminder; Android's is 30 s). */
        const val GRACE_MS = 1_000L
        private const val MIN_WAIT_MS = 500L
    }
}

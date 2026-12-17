package com.hazzatur.dosis.web

import com.hazzatur.dosis.platform.ReminderHost
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.sync.catchUpText
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.web_notif_body
import com.hazzatur.dosis.ui.res.web_reminders_honesty
import com.hazzatur.dosis.ui.res.web_test_body
import com.hazzatur.dosis.ui.res.web_test_title
import com.hazzatur.dosis.ui.text.WasmDateTimeText
import com.hazzatur.dosis.web.res.web_notif_person_title
import com.hazzatur.dosis.web.res.web_person_numbered
import com.hazzatur.dosis.web.res.web_take_refused
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import com.hazzatur.dosis.web.res.Res as WebRes

/**
 * Reminders while this tab is open. Browsers throttle and pause timers in background tabs and stop everything
 * when the computer sleeps, so the engine never trusts one long timer: it wakes at least every [CHUNK_MS] (and
 * whenever the tab becomes visible or the data changes), compares the wall clock with the next alert, and rings
 * what is due. A ringing slot shows a card in the page (Take all / Snooze), beeps (after the first click), and
 * posts a system notification when allowed. What rings is decided only by [WebAlertPlan].
 * v0.7 (DECIDED 5): one card + one notification per (minute, person), each with the person's label; a card's Take
 * logs exactly the doses it shows, and a refused Take (they now span 2+ people) logs nothing and keeps the card
 * ringing with a "not logged" line.
 * Every public call is fire-and-forget safe: it never throws; on error it logs a code and keeps going.
 */
class WebReminderEngine(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val db: AppDatabase,
    private val plan: WebAlertPlan,
) : ReminderHost {
    companion object {
        const val CHUNK_MS = 30_000L
        const val HORIZON_EVERY_MS = 6 * 60 * 60_000L
        const val TEST_SLOT = -1L
    }

    /**
     * A card on screen: one person's part of a minute ([person] = person key; null only for the test card).
     * [names]: medicine names for the in-page card only (never in notifications by default). [ids]: exactly the doses
     * the card shows (Take logs these). [single]: one live person (v0.6 button words). [refused]: Take was refused.
     */
    data class RingingSlot(
        val plannedAt: Long,
        val names: List<String>,
        val catchUp: Boolean,
        val test: Boolean = false,
        val person: String? = null,
        val label: String = "",
        val ids: List<String> = emptyList(),
        val single: Boolean = true,
        val refused: Boolean = false,
    ) {
        val count: Int get() = if (ids.isNotEmpty()) ids.size else names.size
    }

    private val _slots = MutableStateFlow<List<RingingSlot>>(emptyList())
    val slots: StateFlow<List<RingingSlot>> = _slots

    private val _ringing = MutableStateFlow(false)
    override val ringing: StateFlow<Boolean> = _ringing

    override val honestyText: StringResource get() = Res.string.web_reminders_honesty

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val mutex = Mutex()
    private var next: Long? = null
    private var lastHorizon = 0L
    private var job: Job? = null
    private val timeText = WasmDateTimeText()

    override fun nextAlarmAt(): Long? = next

    fun start() {
        if (job != null) return
        WebAlarmOutput.onUnlocked = { if (_slots.value.isNotEmpty()) WebAlarmOutput.startSound() }
        onDocumentEvent("visibilitychange") { wake.trySend(Unit) }
        onWindowEvent("focus") { wake.trySend(Unit) }
        job = scope.launch {
            while (true) {
                safely("tick") { tick() }
                val now = clock.now().toEpochMilliseconds()
                val wait = next?.let { (it - now).coerceIn(0, CHUNK_MS) } ?: CHUNK_MS
                withTimeoutOrNull(wait.coerceAtLeast(50)) { wake.receive() }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        WebAlarmOutput.stopSound()
        _slots.value.forEach { WebAlarmOutput.closeNotification(tagOf(it)) }
        _slots.value = emptyList()
        _ringing.value = false
    }

    override suspend fun reconcile() {
        wake.trySend(Unit)
    }

    override suspend fun soundChanged() = reconcile()

    override suspend fun showTest() = safely("test") {
        val title = getString(Res.string.web_test_title)
        val card = RingingSlot(TEST_SLOT, emptyList(), catchUp = false, test = true)
        add(listOf(card))
        WebAlarmOutput.notify(tagOf(card), title, getString(Res.string.web_test_body))
    }

    /**
     * "Take all" on a card: exactly its doses. Logged (or already logged) → the card goes; refused → the card stays,
     * keeps ringing and says "not logged"; an error → the card stays (it rings or does nothing, never loses a dose).
     */
    fun takeAll(card: RingingSlot) {
        if (card.test) {
            remove(card)
            return
        }
        scope.launch {
            safely("take") {
                val taken = plan.takeShown(card.ids)
                if (taken != null) remove(card) else refuse(card)
            }
            wake.trySend(Unit)
        }
    }

    /** "Snooze" on a card: only that person's doses of the minute. */
    fun snooze(card: RingingSlot) {
        remove(card)
        if (card.test) return
        scope.launch {
            safely("snooze") { plan.snooze(card.plannedAt, card.person ?: WebAlertPlan.UNKNOWN_KEY) }
            wake.trySend(Unit)
        }
    }

    private suspend fun refuse(card: RingingSlot) {
        // The card now shows that person's doses as they are, with the "not logged" line, and rings again.
        val fresh = plan.parts(WebAlertPlan.Slot(card.plannedAt, emptyList(), card.catchUp), ::numbered, everyone = true)
            .firstOrNull { it.key == card.person }
        val next = if (fresh == null) card.copy(refused = true) else card.copy(refused = true, ids = fresh.ids, names = fresh.names, label = fresh.label, single = fresh.single)
        _slots.value = _slots.value.map { if (it.plannedAt == card.plannedAt && it.person == card.person) next else it }
        _ringing.value = true
        WebAlarmOutput.startSound()
        notifyCard(next)
    }

    private suspend fun tick() = mutex.withLock {
        val now = clock.now().toEpochMilliseconds()
        val p = plan
        if (now - lastHorizon > HORIZON_EVERY_MS) {
            lastHorizon = now
            safely("horizon") { p.extendHorizons() }
        }
        // Cards whose doses were handled elsewhere (Today screen, another device), superseded, or of a person this
        // browser no longer rings for, stop ringing.
        val closing = ArrayList<RingingSlot>()
        for (s in _slots.value) {
            if (!s.test) safely("close") { if (p.shouldClose(s.plannedAt, s.person)) closing += s }
        }
        // Before they go (so the sound never stops in between): doses they showed that now belong to someone else.
        if (closing.isNotEmpty()) safely("rehome") { if (p.ringsHere()) rehome(p, closing) }
        closing.forEach { remove(it) }
        safely("catch_up_prune") { p.pruneCatchUps() }
        // Bookkeeping always runs (as on Android); this tab rings only when "Reminders on this device" allows it.
        val due = p.collectDue()
        if (p.ringsHere()) {
            if (due.isNotEmpty()) ring(due)
        } else {
            _slots.value.filterNot { it.test }.forEach { remove(it) }
        }
        next = p.nextAt()
    }

    private suspend fun numberedWords(): (Int) -> String {
        val words = (1..8).associateWith { getString(WebRes.string.web_person_numbered, it) }
        return { n -> words[n] ?: "$n" }
    }

    private var numberedCache: ((Int) -> String)? = null

    private fun numbered(n: Int): String = numberedCache?.invoke(n) ?: "$n"

    private suspend fun ring(due: List<WebAlertPlan.Slot>) {
        if (numberedCache == null) numberedCache = runCatching { numberedWords() }.getOrNull()
        val cards = ArrayList<RingingSlot>()
        for (s in due) safely("parts") {
            for (part in plan.parts(s, ::numbered)) {
                cards += RingingSlot(
                    s.plannedAt, part.names, s.catchUp, person = part.key, label = part.label, ids = part.ids, single = part.single,
                )
            }
            // A notification left by a page from before v0.7 (one per minute) is replaced by the per-person ones.
            WebAlarmOutput.closeNotification(legacyTag(s.plannedAt))
        }
        if (cards.isEmpty()) return
        add(cards)
        for (c in cards) safely("notify") { notifyCard(c) }
    }

    /**
     * Doses a closing card showed that a sync moved to another person (e.g. the v0.7 full re-pull, a move on another
     * device) are still due: show cards for their new people, without restarting the sound. Only doses a card showed:
     * a person snoozed here is never brought back early.
     */
    private suspend fun rehome(p: WebAlertPlan, closing: List<RingingSlot>) {
        val cards = ArrayList<RingingSlot>()
        for ((minute, gone) in closing.filter { it.person != null }.groupBy { it.plannedAt }) {
            val atMinute = _slots.value.filter { it.plannedAt == minute && !it.test }
            val keys = atMinute.map { it.person }.toSet()
            val shownIds = atMinute.flatMap { it.ids }.toSet()
            for (part in p.parts(WebAlertPlan.Slot(minute, emptyList(), false), ::numbered, everyone = true)) {
                if (part.key in keys || part.ids.none { it in shownIds } || p.shouldClose(minute, part.key)) continue
                cards += RingingSlot(
                    minute, part.names, gone.any { it.catchUp }, person = part.key, label = part.label, ids = part.ids, single = part.single,
                )
            }
        }
        if (cards.isEmpty()) return
        add(cards, sound = false)
        for (c in cards) safely("notify") { notifyCard(c) }
    }

    private suspend fun notifyCard(c: RingingSlot) {
        val time = timeText.time(c.plannedAt)
        val title = getPluralString(WebRes.plurals.web_notif_person_title, c.count, c.count, time, c.label)
        val body = buildList {
            if (c.refused) add(getString(WebRes.string.web_take_refused))
            add(if (c.catchUp) catchUpText(time) else getString(Res.string.web_notif_body))
        }.joinToString("\n")
        WebAlarmOutput.notify(tagOf(c), title, body)
    }

    private fun add(cards: List<RingingSlot>, sound: Boolean = true) {
        val byKey = LinkedHashMap<Pair<Long, String?>, RingingSlot>()
        _slots.value.forEach { byKey[it.plannedAt to it.person] = it }
        cards.forEach { c ->
            val k = c.plannedAt to c.person
            byKey[k] = byKey[k]?.let { old -> c.copy(catchUp = old.catchUp || c.catchUp) } ?: c
        }
        // By minute; inside a minute the people keep the order they were first rung in (display order). Stable sort.
        _slots.value = byKey.values.sortedBy { it.plannedAt }
        _ringing.value = true
        if (sound) WebAlarmOutput.startSound()
    }

    private fun remove(card: RingingSlot) {
        WebAlarmOutput.closeNotification(tagOf(card))
        _slots.value = _slots.value.filterNot { it.plannedAt == card.plannedAt && it.person == card.person }
        if (_slots.value.isEmpty()) {
            WebAlarmOutput.stopSound()
            _ringing.value = false
        }
    }

    /** One system notification per (minute, person): "dosis-slot-<minute>-<person key>". */
    private fun tagOf(card: RingingSlot) = if (card.person == null) legacyTag(card.plannedAt) else legacyTag(card.plannedAt) + "-" + card.person

    private fun legacyTag(plannedAt: Long) = "dosis-slot-$plannedAt"

    private suspend inline fun safely(code: String, block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logError("reminder_$code", e)
        }
    }
}

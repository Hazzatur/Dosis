package com.hazzatur.dosis.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.ui.common.DosisCard
import com.hazzatur.dosis.ui.meds.whenText
import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.cancel
import com.hazzatur.dosis.ui.res.computer_catch_up
import com.hazzatur.dosis.ui.res.computer_clock_skew
import com.hazzatur.dosis.ui.res.computer_stale
import com.hazzatur.dosis.ui.res.computer_never_synced
import com.hazzatur.dosis.ui.res.computer_zone_confirm
import com.hazzatur.dosis.ui.res.computer_zone_confirm_desktop
import com.hazzatur.dosis.ui.res.computer_zone_utc
import com.hazzatur.dosis.ui.res.computer_zone_utc_desktop
import com.hazzatur.dosis.ui.res.save
import com.hazzatur.dosis.ui.text.dateTimeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/*
 * Desktop/web notices around sync and reminders (copy: v0.5 red team, exact). Nothing shows on Android: its sync is
 * SyncController (not [CommonSyncController]) and its alarms never "catch up".
 */

/**
 * Catch-up slots the platform's reminder engine wants shown on Today ("Due at … while this computer was asleep").
 * The engine posts a slot when it rings it as a catch-up and clears it once the slot is handled or superseded.
 * Process-wide (one engine per process). Never throws.
 */
object CatchUpNotices {
    private val state = MutableStateFlow<List<Long>>(emptyList())

    /** Planned times (epoch ms) of the catch-up slots to show, oldest first. */
    val slots: StateFlow<List<Long>> get() = state

    fun post(plannedAt: Long) {
        val cur = state.value
        if (plannedAt !in cur) state.value = (cur + plannedAt).sorted()
    }

    fun clear(plannedAt: Long) {
        state.value = state.value - plannedAt
    }

    /** Keeps only the slots that still have something pending (call after each engine pass). */
    fun retainOnly(stillPending: Set<Long>) {
        val cur = state.value
        val kept = cur.filter { it in stillPending }
        if (kept.size != cur.size) state.value = kept
    }

    fun clearAll() {
        state.value = emptyList()
    }
}

/** The catch-up text for a notification body; [timeText] = the slot's planned time, already formatted. */
suspend fun catchUpText(timeText: String): String = getString(Res.string.computer_catch_up, timeText)

private fun AppServices.nowMs(): Long = clock.now().toEpochMilliseconds()

private val AppServices.computer: Boolean get() = !platform.isAndroid

/**
 * Today (desktop/web): catch-up cards, the staleness line (connected, last good sync > 15 min) and the clock-skew
 * banner (> 5 min). Nothing on Android or when there is nothing to say.
 */
@Composable
fun ComputerSyncNotices() {
    val services = LocalServices.current
    if (!services.computer) return
    val catchUps by CatchUpNotices.slots.collectAsState()
    val c = services.sync as? CommonSyncController
    val status = c?.status?.collectAsState()?.value
    val skew = c?.clockSkewMs?.collectAsState()?.value
    var now by remember { mutableLongStateOf(services.nowMs()) }
    LaunchedEffect(status) {
        while (true) {
            now = services.nowMs()
            delay(60_000)
        }
    }
    val stale = status != null && CommonSyncRules.isStale(status, now)
    // Connected but no sync has worked yet (wrong address, server down): say so instead of nothing.
    val neverSynced = status != null && status.configured && status.lastSuccessAt == null
    val skewMin = if (status?.configured == true) CommonSyncRules.skewMinutes(skew) else null
    // Web only: the tab must stay open (desktop says it in its setup sheet and Settings).
    val honesty = if (services.platform.isWeb) services.reminders.honestyText else null
    if (catchUps.isEmpty() && !stale && !neverSynced && skewMin == null && honesty == null) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val dt = dateTimeText
        if (honesty != null) {
            Text(
                stringResource(honesty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        catchUps.forEach { at ->
            DosisCard(containerColor = MaterialTheme.colorScheme.tertiaryContainer) {
                Text(
                    stringResource(Res.string.computer_catch_up, dt.time(at)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
        if (skewMin != null) {
            DosisCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
                Text(
                    pluralStringResource(Res.plurals.computer_clock_skew, skewMin, skewMin),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        if (neverSynced) {
            Text(
                stringResource(Res.string.computer_never_synced),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (stale) {
            Text(
                stringResource(Res.string.computer_stale, whenText(status.lastSuccessAt!!)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** PRN dialogs (desktop/web): the clock-skew note, since as-needed limits depend on this computer's clock. */
@Composable
fun ClockSkewNote(modifier: Modifier = Modifier) {
    val services = LocalServices.current
    if (!services.computer) return
    val c = services.sync as? CommonSyncController ?: return
    val status by c.status.collectAsState()
    val skew by c.clockSkewMs.collectAsState()
    val min = if (status.configured) CommonSyncRules.skewMinutes(skew) else null
    if (min != null) {
        Text(
            pluralStringResource(Res.plurals.computer_clock_skew, min, min),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier,
        )
    }
}

/** Zone checks for the editor (pure; tested). */
object ZoneCheck {
    /** UTC-like zones some browsers report for privacy. */
    fun isUtcLike(zoneId: String): Boolean {
        val z = zoneId.trim()
        return z == "UTC" || z == "Z" || z == "GMT" || z.startsWith("Etc/") || z == "UCT" || z == "Universal" || z == "Zulu"
    }

    /**
     * The zone the user's OTHER medicines use when it differs from [current] (the most common one), else null.
     * "SYSTEM" and blank ids are ignored (never persisted by v0.5, but old data may hold them).
     */
    fun mismatch(current: String, others: List<String>): String? {
        val counted = others.filter { it.isNotBlank() && it != "SYSTEM" }.groupingBy { it }.eachCount()
        if (counted.isEmpty() || counted.keys == setOf(current)) return null
        val top = counted.entries.filter { it.key != current }.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        return top?.key
    }

    /** Why the editor should ask before saving with [current], or null when it shouldn't. */
    fun reason(current: String, others: List<String>): ZoneReason? {
        val other = mismatch(current, others)
        return when {
            other != null -> ZoneReason.Mismatch(other)
            isUtcLike(current) -> ZoneReason.UtcOnly
            else -> null
        }
    }
}

sealed interface ZoneReason {
    /** The user's other medicines use [other]. */
    data class Mismatch(val other: String) : ZoneReason

    /** No other zone to compare with, but the device reports UTC (often a privacy setting, not where the user is). */
    data object UtcOnly : ZoneReason
}

/**
 * Asks before the editor saves with a time zone that differs from the user's other medicines (desktop/web: a
 * browser in UTC for privacy, a computer set to the wrong zone). Asked once per editor; never on Android.
 */
@Stable
class ZoneConfirmGate internal constructor(internal val zoneId: String) {
    internal var reason by mutableStateOf<ZoneReason?>(null)
    internal var retry by mutableStateOf<(() -> Unit)?>(null)
    private var confirmed = false

    /**
     * Call at the start of a save. @return true when the dialog is shown instead ([then] runs after the user
     * confirms); false = go ahead and save.
     */
    fun intercept(then: () -> Unit): Boolean {
        if (confirmed || reason == null) return false
        retry = then
        return true
    }

    internal fun confirm() {
        confirmed = true
        val r = retry
        retry = null
        r?.invoke()
    }
}

/** @param editingMedId the medicine being edited (left out of "your other medicines"), null for a new one. */
@Composable
fun rememberZoneConfirm(zoneId: String, editingMedId: String?): ZoneConfirmGate {
    val services = LocalServices.current
    val gate = remember(zoneId) { ZoneConfirmGate(zoneId) }
    if (services.computer) {
        LaunchedEffect(gate, editingMedId) {
            gate.reason = try {
                val repo = services.repo
                val zones = repo.db.medications().all().filter { it.id != editingMedId }
                    .mapNotNull { m -> runCatching { repo.specOf(m).zoneId }.getOrNull() }
                ZoneCheck.reason(zoneId, zones)
            } catch (_: Exception) {
                null
            }
        }
    }
    return gate
}

/** Place once in the editor; shows while [gate] intercepted a save. */
@Composable
fun ZoneConfirmDialog(gate: ZoneConfirmGate) {
    val reason = gate.reason ?: return
    if (gate.retry == null) return
    val web = LocalServices.current.platform.isWeb
    val text = when (reason) {
        is ZoneReason.Mismatch -> stringResource(
            if (web) Res.string.computer_zone_confirm else Res.string.computer_zone_confirm_desktop, gate.zoneId, reason.other,
        )
        ZoneReason.UtcOnly -> stringResource(if (web) Res.string.computer_zone_utc else Res.string.computer_zone_utc_desktop, gate.zoneId)
    }
    AlertDialog(
        onDismissRequest = { gate.retry = null },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { gate.confirm() }) { Text(stringResource(Res.string.save)) } },
        dismissButton = { TextButton(onClick = { gate.retry = null }) { Text(stringResource(Res.string.cancel)) } },
    )
}

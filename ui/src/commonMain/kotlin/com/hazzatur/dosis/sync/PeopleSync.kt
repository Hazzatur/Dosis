package com.hazzatur.dosis.sync

import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.sync.SyncTables
import kotlinx.coroutines.flow.StateFlow

/**
 * v0.7 multi-person extras of a sync controller (plan-final §4.4, §4.6, §4.7, lead Q2). Android's `AndroidSyncUi` and
 * desktop/web's [CommonSyncController] implement it next to [SyncUi]; reach it with [peopleSync]. Every method never
 * throws (except cancellation of the caller) and logs nothing.
 */
interface PeopleSync {
    /**
     * May this household add a person (plan §4.6, RT H7)? Re-reads the server's `/info`: SUPPORTED when it is ≥ 0.7.0 or
     * a `person` record was accepted before; OLD_SERVER (show `sync_old_server_title/body`) when it is older;
     * UNREACHABLE when it can't be asked and nothing proves support. NO_SYNC when no server is configured (allowed).
     */
    suspend fun checkPeopleSupport(): PeopleSupport

    /**
     * True once a sync run completed after the upgrade to v0.7 (the one full re-pull of plan §4.4). The naming prompt
     * (U1) waits for it on a synced device. Re-check when [SyncUi.status] changes. True when no server is configured.
     */
    suspend fun fullPullV7Done(): Boolean

    /** True while the last run had `person` records refused as `unknown_table` (a v0.6 server): `sync_old_server` note. */
    val oldServer: StateFlow<Boolean>

    /**
     * The first-connect collision probe (plan §4.7, lead Q2 → MUST): pulls everything from [url] with [token] WITHOUT
     * pushing or applying and returns the local prescription / medication rows ("table/id") already on the server.
     * Null when the server couldn't be asked (the caller refuses to connect: nothing was checked).
     */
    suspend fun probeCollisions(url: String, token: String): Set<String>?
}

enum class PeopleSupport { NO_SYNC, SUPPORTED, OLD_SERVER, UNREACHABLE }

/** This controller's [PeopleSync], or null (a build or test fake without the v0.7 extras: treated as "no check possible"). */
fun SyncUi.peopleSync(): PeopleSync? = this as? PeopleSync

/** Pure rules shared by both controllers (unit-tested). */
object PeopleServerRules {
    /** First server version that stores `person` records (plan §4.8: `SERVER_VERSION = "0.7.0"`). */
    private const val MIN_MAJOR = 0
    private const val MIN_MINOR = 7

    /** True when [version] ("0.7.0", "0.7.1-dev", "1.0") is at least 0.7.0. Null, "?" or unparsable = false. */
    fun supportsPeople(version: String?): Boolean {
        val parts = version?.trim()?.split('.') ?: return false
        val major = parts.getOrNull(0)?.takeWhile(Char::isDigit)?.toIntOrNull() ?: return false
        val minor = parts.getOrNull(1)?.takeWhile(Char::isDigit)?.toIntOrNull() ?: 0
        return major > MIN_MAJOR || (major == MIN_MAJOR && minor >= MIN_MINOR)
    }

    /**
     * The add-person decision of plan §4.6. [freshVersion] = the version `/info` returned just now (null = couldn't be
     * read); [storedVersion] = the one saved at connect or at the last check; [personAccepted] = a `person` record was
     * accepted by this server.
     */
    fun decide(configured: Boolean, personAccepted: Boolean, freshVersion: String?, storedVersion: String?): PeopleSupport = when {
        !configured -> PeopleSupport.NO_SYNC
        personAccepted -> PeopleSupport.SUPPORTED
        freshVersion != null -> if (supportsPeople(freshVersion)) PeopleSupport.SUPPORTED else PeopleSupport.OLD_SERVER
        // Offline: a server once seen at ≥ 0.7.0 is trusted (servers are not downgraded); otherwise nothing proves it.
        supportsPeople(storedVersion) -> PeopleSupport.SUPPORTED
        else -> PeopleSupport.UNREACHABLE
    }

    /**
     * After a run: the new (accepted, refused) flags from its tables. An accepted `person` clears the refusal; a
     * refusal never clears an earlier acceptance of the same server (a later 0.6 rollback is not expected).
     */
    fun afterRun(accepted: Set<String>, rejected: Set<String>, wasAccepted: Boolean, wasRefused: Boolean): Pair<Boolean, Boolean> {
        val ok = wasAccepted || SyncTables.PERSON in accepted
        val refused = when {
            SyncTables.PERSON in accepted -> false
            SyncTables.PERSON in rejected -> true
            else -> wasRefused
        }
        return ok to refused
    }
}

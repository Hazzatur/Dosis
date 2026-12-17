package com.hazzatur.dosis.shared.sync

import kotlinx.coroutines.CancellationException

/**
 * Clone guard for desktop and web (Android keeps its own `CloneGuard`, same idea): a copy of another computer's
 * data (home directory copied to a new laptop, a restored disk image) must not keep that computer's device id. Sync
 * keys records by (updatedAt, deviceId), so two live devices with one id can tie and silently diverge forever.
 *
 * The platform passes a fingerprint of the machine/profile the data was created on (desktop:
 * `fingerprint(salt, /etc/machine-id)`; web: a random per-browser id, or null), stored next to the sync state.
 * Never throws: on any error the stored device id is kept.
 */
object DeviceIdentity {
    enum class Decision {
        /** Same machine as before, or a fresh install, or the fingerprint is unknown: keep the device id. */
        KEEP,

        /** The data was copied from another machine: new device id, forget the sync state. */
        CLONE,
    }

    /**
     * - fingerprint unavailable now → KEEP (can't tell; never wipe on doubt);
     * - stored fingerprint equals the current one → KEEP;
     * - stored fingerprint differs → CLONE;
     * - none stored, but sync state is present → CLONE (same rule as Android: sync state without our marker came
     *   from somewhere else);
     * - none stored and no sync state → KEEP (fresh install).
     */
    fun decide(storedFingerprint: String?, currentFingerprint: String?, syncStatePresent: Boolean): Decision = when {
        currentFingerprint.isNullOrEmpty() -> Decision.KEEP
        storedFingerprint == currentFingerprint -> Decision.KEEP
        storedFingerprint != null -> Decision.CLONE
        syncStatePresent -> Decision.CLONE
        else -> Decision.KEEP
    }

    /** Hex sha256 of salt + raw id (e.g. /etc/machine-id): the raw id never leaves the machine or gets stored. */
    fun fingerprint(salt: String, raw: String): String = Sha256.hex("$salt\n${raw.trim()}".encodeToByteArray())

    /**
     * Applies [decide]. On CLONE, [adoptAsNewDevice] gets the old id and must reset the device id, wipe the sync state
     * and return the new id. The current fingerprint is saved with [saveFingerprint] whenever it is known and differs
     * from the stored one. Never throws (except cancellation): any error keeps [storedDeviceId].
     * @return the device id to build the repository with.
     */
    suspend fun resolve(
        storedFingerprint: String?,
        currentFingerprint: String?,
        syncStatePresent: Boolean,
        storedDeviceId: String,
        adoptAsNewDevice: suspend (oldId: String) -> String,
        saveFingerprint: suspend (String) -> Unit,
    ): String = try {
        val decision = decide(storedFingerprint, currentFingerprint, syncStatePresent)
        val id = if (decision == Decision.CLONE) adoptAsNewDevice(storedDeviceId) else storedDeviceId
        if (!currentFingerprint.isNullOrEmpty() && currentFingerprint != storedFingerprint) {
            try {
                saveFingerprint(currentFingerprint)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Next start decides again; with sync state wiped that is a KEEP.
            }
        }
        id
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        storedDeviceId
    }
}

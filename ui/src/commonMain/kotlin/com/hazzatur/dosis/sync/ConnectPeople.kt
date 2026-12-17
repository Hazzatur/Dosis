package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.repo.PersonRules
import kotlinx.coroutines.CancellationException

/**
 * The people part of "Connect to a server" (plan-final §4.7, lead Q2, DECIDED 7), run by SyncSection's connect dialog
 * between the safety copy and the first sync. Order, all before anything is uploaded:
 *  1. [Plan]: does this database need the collision probe and the re-key of its default person?
 *  2. probe (a database that never exchanged data and has prescriptions/medicines): any local prescription/medicine id
 *     already on the server = the same prescription file was imported on both sides; its rows would merge into
 *     someone else's person, so connecting is refused (`connect_collision`). An unreachable server refuses too.
 *  3. re-key (never exchanged + the default person owns live rows): the local default person becomes `person-<uuid>`
 *     with the name typed in the dialog (`connect_local_whose_*`), so it can't merge with the household's default person.
 *  4. the caller's connect (saves the server and runs the first sync, which uploads).
 */
class ConnectPeople(private val repo: DosisRepository) {

    /**
     * @property probe run the collision probe before the first upload.
     * @property rekey re-key the default person; the dialog asks its name ([currentName] prefilled).
     */
    data class Plan(val probe: Boolean, val rekey: Boolean, val currentName: String) {
        companion object {
            /** Nothing to do (a database that exchanged data before: its ids already came from a server). */
            val NONE = Plan(probe = false, rekey = false, currentName = "")
        }
    }

    sealed interface Outcome {
        /** Go on with the connect; [personId] = the re-keyed person's new id, or null when nothing was re-keyed. */
        data class Ready(val personId: String?) : Outcome

        /** Refused: [count] local prescription/medicine rows are already on the server (`connect_collision`). */
        data class Collision(val count: Int) : Outcome

        /** Refused: the server couldn't be checked (nothing was changed). */
        data object ProbeFailed : Outcome

        /** Refused: the name is blank (the dialog keeps Connect disabled; this is the guard). */
        data object NameRequired : Outcome
    }

    /** Never throws: an error reading the database plans the safest path (probe, no re-key → nothing re-keyed by guess). */
    suspend fun plan(): Plan = try {
        if (repo.hasExchangedData()) {
            Plan.NONE
        } else {
            val hasRows = repo.db.prescriptions().everything().isNotEmpty() || repo.db.medications().everything().isNotEmpty()
            val def = repo.person(PersonEntity.DEFAULT_ID)
            val owns = !repo.personUsage(PersonEntity.DEFAULT_ID).isEmpty
            Plan(probe = hasRows, rekey = owns, currentName = def?.name.orEmpty())
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        Plan(probe = true, rekey = false, currentName = "")
    }

    /**
     * Steps 2–3 of the class doc. [probe] = `PeopleSync.probeCollisions(url, token)` (null = couldn't ask; a controller
     * without [PeopleSync] passes `{ null }`, so it refuses whenever a probe is needed). Nothing is written unless the
     * result is [Outcome.Ready].
     * @param label the short label from the dialog (v0.8 item 5); used when it is valid among the local people
     *   (`PersonRules.labelError` == null), else the fallback below (blank, too long or taken → never blocks here).
     */
    suspend fun prepare(plan: Plan, name: String, label: String? = null, probe: suspend () -> Set<String>?): Outcome {
        val clean = name.trim()
        if (plan.rekey && clean.isEmpty()) return Outcome.NameRequired
        if (plan.probe) {
            val hits = try {
                probe()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: return Outcome.ProbeFailed
            if (hits.isNotEmpty()) return Outcome.Collision(hits.size)
        }
        if (!plan.rekey) return Outcome.Ready(null)
        val people = repo.everyone()
        val old = people.firstOrNull { it.id == PersonEntity.DEFAULT_ID }
        // The dialog's label when valid; else keep a label the user already chose for this name; else the suggested one
        // (first word, RT L2).
        val chosen = label?.trim()?.takeIf { PersonRules.labelError(it, people, PersonEntity.DEFAULT_ID) == null }
        val finalLabel = chosen
            ?: old?.label?.trim()?.takeIf { it.isNotEmpty() && PersonRules.fold(old.name) == PersonRules.fold(clean) }
            ?: PersonRules.suggestLabel(clean, people, selfId = PersonEntity.DEFAULT_ID).ifEmpty { clean.take(PersonRules.MAX_LABEL) }
        return Outcome.Ready(repo.rekeyDefaultPerson(clean, finalLabel))
    }
}

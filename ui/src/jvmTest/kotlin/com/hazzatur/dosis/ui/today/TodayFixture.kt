package com.hazzatur.dosis.ui.today

import com.hazzatur.dosis.shared.db.DoseEntity
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.reminders.RingScope
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.schedule.EndCondition
import com.hazzatur.dosis.shared.schedule.ScheduleRule
import com.hazzatur.dosis.shared.schedule.ScheduleSpec
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.testing.FixedClock
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Synthetic Today data (never real medicines). Clock: 2026-12-14 09:00 in America/Mexico_City (15:00Z).
 *  - Testamol, every 6 h: 02:30 never logged (superseded → back-fill only), 08:30 due now, 14:30 and 20:30 later,
 *    tomorrow 02:30 (the "Next" slot).
 *  - Placebina, also at 08:30 (so that slot has two doses: "Take all") and 20:30.
 *  - Placebina gotas, as needed: at least 4 h apart, at most 3 a day.
 */
class TodayFixture(val services: FakeServices = FakeServices()) {
    val zone: TimeZone = services.zone
    val clock: FixedClock get() = services.clock as FixedClock

    fun at(h: Int, m: Int, day: Int = 14): Long = LocalDateTime(2026, 12, day, h, m).toInstant(zone).toEpochMilliseconds()
    val now: Long get() = clock.now().toEpochMilliseconds()
    fun setNow(ms: Long) { clock.now = Instant.fromEpochMilliseconds(ms) }

    val testamol = med("med-testamol", "Testamol", "500 mg", ScheduleRule.Interval(Instant.fromEpochMilliseconds(at(2, 30)), 360))
    val placebina = med("med-placebina", "Placebina", "10 mg", ScheduleRule.Interval(Instant.fromEpochMilliseconds(at(8, 30)), 720))
    val gotas = med("med-gotas", "Placebina gotas", "", ScheduleRule.AsNeeded(minIntervalMinutes = 240, maxPerDay = 3))

    private fun med(id: String, name: String, strength: String, rule: ScheduleRule) = MedicationEntity(
        id = id, name = name, strength = strength, doseAmount = 1.0, doseUnit = "tablet",
        scheduleJson = DosisRepository.scheduleJson.encodeToString(
            ScheduleSpec.serializer(), ScheduleSpec(rule, EndCondition.Never, zone.id),
        ),
        createdAt = 1, updatedAt = 1, updatedBy = "seed",
    )

    fun dose(med: MedicationEntity, plannedAt: Long, status: DoseStatus = DoseStatus.PLANNED, actualAt: Long? = null) = DoseEntity(
        id = "${med.id}@${plannedAt / 1000}", medicationId = med.id, plannedAt = plannedAt, status = status,
        actualAt = actualAt, updatedAt = 1, updatedBy = "seed",
    )

    val testamolMissed get() = dose(testamol, at(2, 30))
    val testamolDue get() = dose(testamol, at(8, 30))
    val placebinaDue get() = dose(placebina, at(8, 30))

    suspend fun seed(withQuestion: Boolean = false) {
        val db = services.db
        db.medications().upsert(testamol, placebina, gotas)
        db.doses().upsert(
            testamolMissed, testamolDue, dose(testamol, at(14, 30)), dose(testamol, at(20, 30)), dose(testamol, at(2, 30, day = 15)),
            placebinaDue, dose(placebina, at(20, 30)),
        )
        if (withQuestion) db.instructions().upsert(
            InstructionEntity(id = "q1", kind = InstructionKind.QUESTION, text = "Can I take Testamol with food?", updatedAt = 1, updatedBy = "seed"),
        )
    }

    // ----- v0.7: two people (synthetic: "Persona Uno" = the default person, "Persona Dos") -----

    val uno = PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno")
    lateinit var dos: PersonEntity

    /** Dos's medicines: Placebina (moved to Dos) and Dosamol, both at 08:30 like Uno's Testamol. Gotas are Dos's too. */
    val dosamol get() = med("med-dosamol", "Dosamol", "5 mg", ScheduleRule.Interval(Instant.fromEpochMilliseconds(at(2, 30)), 360)).copy(personId = dos.id)

    /**
     * [seed] + a second person: 08:30 = Uno's Testamol + Dos's Placebina and Dosamol (a 2-person minute); 02:30 = Uno's
     * Testamol and Dos's Dosamol, both superseded (one back-fill card each). [groups] puts Dos's Placebina in "Supplements".
     */
    suspend fun seedTwoPeople(groups: Boolean = false) {
        seed()
        val repo = services.repo
        repo.savePerson(uno)
        dos = repo.addPerson("Persona Dos", "Dos")
        val db = services.db
        db.medications().upsert(
            placebina.copy(personId = dos.id, groupName = if (groups) "Supplements" else ""),
            gotas.copy(personId = dos.id), dosamol,
        )
        db.doses().upsert(dose(dosamol, at(2, 30)), dose(dosamol, at(8, 30)), dose(dosamol, at(14, 30)))
    }

    /** What the ViewModel shows: [ui] + people, the stored filter and a ring scope. */
    suspend fun peopleUi(filter: ViewFilter = ViewFilter.Everyone, scope: RingScope = RingScope.ALL): TodayUi =
        withPeople(ui(), PeopleInfo(services.repo.everyone(), services.db.medications().observeAll().first()), filter.encode(), scope)

    /** The phone rings only for [rings] (sync fresh, master on, everyone else muted). */
    suspend fun scopeOnly(vararg rings: String): RingScope {
        val live = services.repo.livePersonIds()
        return RingScope(connectedFresh = true, master = true, muted = live - rings.toSet(), livePeople = live)
    }

    /** What the ViewModel builds, from the same queries, with the database as it is now. */
    suspend fun ui(): TodayUi {
        val db = services.db
        return buildTodayUi(
            now, zone, db.doses().observeRange(at(0, 0, day = 10), at(0, 0, day = 18)).first(),
            db.medications().observeAll().first(), db.instructions().observeAll().first(), db.appointments().observeAll().first(),
        ) { services.repo.specOf(it) }
    }
}

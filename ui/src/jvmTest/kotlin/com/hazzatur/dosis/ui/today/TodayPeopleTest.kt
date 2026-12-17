package com.hazzatur.dosis.ui.today

import androidx.compose.material3.SnackbarHostState
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.ui.meds.PrnFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * v0.7 Today with two people (plan-final §6, RT C1, DECIDED 3/5): cards per (time, person), "Take all" = the card's
 * ids only, filters only hide (with the hidden-due count), the muted banner, back-fill and as-needed per person.
 * Synthetic data: "Persona Uno" (default) / "Persona Dos", Testamol / Placebina / Dosamol / Placebina gotas.
 */
class TodayPeopleTest {
    private val f = TodayFixture()
    private val vm = TodayViewModel(f.services)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun close() {
        // Wait for the coroutines before the database closes (a query still running would crash the JVM).
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        f.services.db.close()
    }

    private suspend fun status(id: String) = f.services.db.doses().byId(id)!!.status
    private fun dosDue(id: String) = "$id@${f.at(8, 30) / 1000}"

    /** RT C1: 2-person slot, filter = Dos, this phone rings only for Uno → Take all logs exactly Dos's shown ids. */
    @Test fun take_all_on_dos_card_logs_exactly_dos_shown_ids_whatever_the_filter_and_scope() = runBlocking {
        f.seedTwoPeople()
        val scopeUno = f.scopeOnly(PersonEntity.DEFAULT_ID)
        f.services.repo.ringScope = { scopeUno }
        val ui = f.peopleUi(filter = ViewFilter.Person(f.dos.id), scope = scopeUno)

        val card = ui.dueNow.single()
        assertEquals(f.dos.id, card.personId)
        assertEquals(setOf(dosDue(f.placebina.id), dosDue(f.dosamol.id)), card.takeAllIds.toSet())
        assertFalse(ui.rings(card), "Dos is muted here: the card says so")

        val previous = assertNotNull(vm.takeAllNow(card))
        assertEquals(card.takeAllIds.toSet(), previous.map { it.id }.toSet())
        assertEquals(DoseStatus.TAKEN, status(dosDue(f.placebina.id)))
        assertEquals(DoseStatus.TAKEN, status(dosDue(f.dosamol.id)))
        // Uno's dose of the same minute (the one this phone rings for) is untouched.
        assertEquals(DoseStatus.PLANNED, status(f.testamolDue.id))
        // Nothing of the 02:30 back-fill either.
        assertEquals(DoseStatus.PLANNED, status(f.testamolMissed.id))
        // A second tap writes nothing more.
        assertEquals(emptyList(), vm.takeAllNow(card))
    }

    @Test fun take_all_with_ids_of_two_people_is_refused_and_writes_nothing() = runBlocking {
        f.seedTwoPeople()
        val mixed = Slot(f.at(8, 30), f.ui().dueNow.flatMap { it.items })
        assertEquals(null, vm.takeAllNow(mixed))
        assertTrue(f.services.db.doses().everything().all { it.status == DoseStatus.PLANNED })
    }

    @Test fun slot_cards_are_per_time_and_person_in_display_order() = runBlocking {
        f.seedTwoPeople()
        val ui = f.peopleUi()
        assertTrue(ui.multiple)
        assertTrue(ui.people.showFilterRow)
        assertEquals(listOf(PersonEntity.DEFAULT_ID, f.dos.id), ui.dueNow.map { it.personId })
        assertTrue(ui.dueNow.all { it.plannedAt == f.at(8, 30) })
        assertEquals(listOf("Testamol"), ui.dueNow[0].items.map { it.med.name })
        assertEquals(listOf("Dosamol", "Placebina"), ui.dueNow[1].items.map { it.med.name })
        // Each card holds one person only, in every section.
        for (s in ui.notLogged + ui.dueNow + ui.todaySlots + ui.nextSlots) {
            assertTrue(s.items.all { it.med.personId == s.personId }, "card ${s.key} spans people")
        }
        // Tomorrow 02:30 ("Next"): only Uno has a dose there.
        assertEquals(listOf(PersonEntity.DEFAULT_ID), ui.nextSlots.map { it.personId })
        assertEquals(0, ui.hiddenDue)
    }

    @Test fun backfill_cards_are_per_time_and_person_and_all_on_time_logs_one_person() = runBlocking {
        f.seedTwoPeople()
        val ui = f.peopleUi()
        assertEquals(listOf(PersonEntity.DEFAULT_ID, f.dos.id), ui.notLogged.map { it.personId })
        val dosCard = ui.notLogged[1]
        val prev = vm.allOnTimeNow(dosCard)
        assertEquals(listOf("${f.dosamol.id}@${f.at(2, 30) / 1000}"), prev.map { it.id })
        assertEquals(DoseStatus.PLANNED, status(f.testamolMissed.id))
    }

    @Test fun filter_hides_cards_but_counts_hidden_due_and_not_logged_doses() = runBlocking {
        f.seedTwoPeople()
        val ui = f.peopleUi(filter = ViewFilter.Person(f.dos.id))
        assertEquals(ViewFilter.Person(f.dos.id), ui.filter)
        assertTrue((ui.notLogged + ui.dueNow + ui.todaySlots).all { it.personId == f.dos.id })
        // Uno: Testamol due at 08:30 + not logged at 02:30 → 2 hidden.
        assertEquals(2, ui.hiddenDue)
        // As-needed + questions follow the filter (gotas are Dos's).
        assertEquals(listOf("Placebina gotas"), ui.prn.map { it.med.name })
        assertEquals(0, f.peopleUi(filter = ViewFilter.Person(PersonEntity.DEFAULT_ID)).prn.size)

        // Logging Uno's doses clears the banner; a muted person counts too (the filter, not the ringing, hides them).
        f.services.repo.take(f.testamolDue.id)
        f.services.repo.take(f.testamolMissed.id, f.at(2, 30))
        assertEquals(0, f.peopleUi(filter = ViewFilter.Person(f.dos.id)).hiddenDue)
    }

    @Test fun hidden_due_counts_muted_people_too() = runBlocking {
        f.seedTwoPeople()
        val ui = f.peopleUi(filter = ViewFilter.Person(f.dos.id), scope = f.scopeOnly(f.dos.id))
        assertEquals(2, ui.hiddenDue)
    }

    @Test fun group_filter_shows_one_group_and_counts_the_rest_as_hidden() = runBlocking {
        f.seedTwoPeople(groups = true)
        val ui = f.peopleUi(filter = ViewFilter.Group(f.dos.id, "Supplements"))
        assertEquals(ViewFilter.Group(f.dos.id, "Supplements"), ui.filter)
        assertEquals(listOf("Placebina"), ui.dueNow.single().items.map { it.med.name })
        // Uno's 2 + Dos's Dosamol due + Dosamol 02:30 not logged.
        assertEquals(4, ui.hiddenDue)
        assertEquals(listOf("Supplements"), ui.people.groupsOf(f.dos.id))
    }

    @Test fun a_stale_filter_falls_back_to_everyone() = runBlocking {
        f.seedTwoPeople()
        val ui = f.peopleUi(filter = ViewFilter.Person("person-gone"))
        assertEquals(ViewFilter.Everyone, ui.filter)
        assertEquals(2, ui.dueNow.size)
        assertEquals(ViewFilter.Everyone, f.peopleUi(filter = ViewFilter.Group(f.dos.id, "Nope")).filter)
    }

    @Test fun one_person_looks_like_v06_and_never_filters() = runBlocking {
        f.seed()
        f.services.repo.savePerson(f.uno)
        val ui = f.peopleUi(filter = ViewFilter.Person(PersonEntity.DEFAULT_ID))
        assertFalse(ui.multiple)
        assertFalse(ui.people.showFilterRow)
        assertEquals(ViewFilter.Everyone, ui.filter)
        assertEquals(1, ui.dueNow.size)
        assertEquals(2, ui.dueNow.single().items.size)
        assertEquals(0, ui.hiddenDue)
        assertTrue(ui.mutedPeople.isEmpty())
    }

    @Test fun a_blank_default_without_medicines_is_not_a_second_person() = runBlocking {
        f.seed()
        val repo = f.services.repo
        val tres = repo.addPerson("Niño Prueba", "Niño")
        f.services.db.medications().upsert(f.testamol.copy(personId = tres.id), f.placebina.copy(personId = tres.id), f.gotas.copy(personId = tres.id))
        val ui = f.peopleUi()
        assertEquals(listOf(tres.id), ui.people.visible.map { it.id })
        assertFalse(ui.multiple)
    }

    @Test fun muted_banner_lists_muted_people_but_not_when_everyone_is_muted() = runBlocking {
        f.seedTwoPeople()
        assertEquals(listOf(f.dos.id), f.peopleUi(scope = f.scopeOnly(PersonEntity.DEFAULT_ID)).mutedPeople.map { it.id })
        // Everyone muted → Y's ring_nobody banner, not this one.
        assertTrue(f.peopleUi(scope = f.scopeOnly()).mutedPeople.isEmpty())
        // Stale sync rings for everyone: no muted banner, every card rings.
        val stale = f.scopeOnly(PersonEntity.DEFAULT_ID).copy(connectedFresh = false)
        val ui = f.peopleUi(scope = stale)
        assertTrue(ui.mutedPeople.isEmpty())
        assertTrue(ui.dueNow.all { ui.rings(it) })
        // Master off: v0.6's banner (RemindersOffBanner), not this one.
        assertTrue(f.peopleUi(scope = f.scopeOnly(PersonEntity.DEFAULT_ID).copy(master = false)).mutedPeople.isEmpty())
    }

    @Test fun view_model_reads_the_stored_filter_and_the_ring_scope() = runBlocking {
        f.seedTwoPeople()
        val scopeUno = f.scopeOnly(PersonEntity.DEFAULT_ID)
        f.services.repo.ringScope = { scopeUno }
        f.services.settings.setViewFilter(ViewFilter.Person(f.dos.id).encode())
        val job = scope.launch { vm.ui.collect { } }
        try {
            val ui = withTimeout(10_000) { vm.ui.first { it.loaded && it.filter != ViewFilter.Everyone } }
            assertEquals(ViewFilter.Person(f.dos.id), ui.filter)
            assertEquals(scopeUno, ui.ringScope)
            assertEquals(listOf(f.dos.id), ui.mutedPeople.map { it.id })
            vm.setFilter(ViewFilter.Everyone)
            withTimeout(10_000) { while (f.services.settings.current().viewFilter != "") delay(10) }
        } finally {
            job.cancel()
        }
    }

    @Test fun quick_question_is_saved_for_the_chosen_person() = runBlocking {
        f.seedTwoPeople()
        assertTrue(vm.addQuestionNow("Can Dos take it with milk?", f.dos.id))
        val q = f.services.db.instructions().observeAll().first().single { it.kind == InstructionKind.QUESTION }
        assertEquals(f.dos.id, q.personId)
        assertEquals(listOf(q.id), f.peopleUi(filter = ViewFilter.Person(f.dos.id)).questions.map { it.id })
        assertTrue(f.peopleUi(filter = ViewFilter.Person(PersonEntity.DEFAULT_ID)).questions.isEmpty())
    }

    @Test fun as_needed_checks_and_recent_list_use_only_that_persons_doses() = runBlocking {
        f.seedTwoPeople()
        val repo = f.services.repo
        // Uno took Testamol at 08:30; Dos had gotas at 08:00.
        repo.take(f.testamolDue.id, f.at(8, 30))
        repo.takeAsNeeded(f.gotas.id, f.at(8, 0))
        val flow = PrnFlow(f.services, scope, SnackbarHostState())
        flow.takeNow(f.gotas)
        withTimeout(10_000) { while (flow.pending == null) delay(10) }
        val check = flow.pending!!.check
        val dosMeds = setOf(f.placebina.id, f.gotas.id, f.dosamol.id)
        assertTrue(check.recentAll.isNotEmpty())
        assertTrue(check.recentAll.all { it.medicationId in dosMeds }, "recent list must be Dos's only")
        assertEquals(1, check.takenLast24h)

        // Today's 24 h line per person: Dos's filter shows only Dos's recent doses.
        val ui = f.peopleUi(filter = ViewFilter.Person(f.dos.id))
        assertTrue(ui.recent24h.all { it.med.personId == f.dos.id })
        assertTrue(f.peopleUi().recent24h.any { it.med.personId == PersonEntity.DEFAULT_ID })
    }
}

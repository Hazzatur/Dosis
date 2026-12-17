package com.hazzatur.dosis.sync

import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.shared.importer.PrescriptionFile
import com.hazzatur.dosis.testing.FakeServices
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/** v0.8 item 5: the label of the person the connect dialog re-keys (ConnectPeople.prepare). Synthetic people only. */
class ConnectPeopleTest {
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun close() = opened.forEach { it.db.close() }

    /** A never-synced device whose default person owns a medicine (so connecting re-keys it). */
    private fun device(name: String = "", label: String = ""): FakeServices = FakeServices().also { f ->
        opened += f
        runBlocking {
            f.repo.importPrescription(PrescriptionFile.parse(RingSwitchesUiTest.RX))
            if (name.isNotEmpty() || label.isNotEmpty()) f.repo.savePerson(PersonEntity.DEFAULT.copy(name = name, label = label))
        }
    }

    private fun FakeServices.rekey(name: String, label: String?): PersonEntity = runBlocking {
        val flow = ConnectPeople(repo)
        val plan = flow.plan()
        val out = flow.prepare(plan.copy(probe = false), name, label) { emptySet() }
        val id = assertNotNull(assertIs<ConnectPeople.Outcome.Ready>(out).personId)
        assertNotNull(repo.person(id))
    }

    @Test fun aValidLabelIsUsed() {
        assertEquals("Uno", device().rekey("Persona Uno", "Uno").label)
        assertEquals("P. Uno", device().rekey("Persona Uno", "  P. Uno ").label, "trimmed")
    }

    @Test fun withoutALabelTodaysFallbackApplies() {
        assertEquals("Persona", device().rekey("Persona Uno", null).label, "the suggestion (first word)")
        // The label the user already chose for the same name is kept.
        assertEquals("Uno", device("Persona Uno", "Uno").rekey("persona  uno", null).label)
        // A new name: the old label doesn't follow it.
        assertEquals("Otra", device("Persona Uno", "Uno").rekey("Otra Persona", null).label)
    }

    @Test fun anInvalidLabelFallsBack() {
        assertEquals("Persona", device().rekey("Persona Uno", "   ").label, "blank → the suggestion")
        assertEquals("Persona", device().rekey("Persona Uno", "x".repeat(13)).label, "too long → the suggestion")
        // Taken among the local people (the dialog disables Connect; this is the guard).
        val f = device()
        runBlocking { f.repo.addPerson("Persona Dos", "Dos") }
        assertEquals("Persona", f.rekey("Persona Uno", "dos").label)
    }

    @Test fun theDefaultPersonsOwnLabelIsNotTaken() {
        // The label moves with the re-key: the default person's current label is free for the new person.
        assertEquals("Uno", device("Persona Uno", "Uno").rekey("Otra Persona", "Uno").label)
    }
}

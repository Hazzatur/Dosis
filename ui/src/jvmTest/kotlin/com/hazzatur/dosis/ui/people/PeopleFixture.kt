package com.hazzatur.dosis.ui.people

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.db.MedicationEntity
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.meds.EditorValues
import com.hazzatur.dosis.ui.meds.EndKind
import com.hazzatur.dosis.ui.meds.FirstDoseMode
import com.hazzatur.dosis.ui.meds.RuleKind
import com.hazzatur.dosis.ui.meds.saveEditor
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Synthetic households for the people UI tests ("Persona Uno", "Persona Dos", "Testamol", "Placebina"). */
object PeopleFixture {
    fun services(sync: SyncUi? = null) = FakeServices(sync = sync)

    /** Every 8 h, 3 doses, the first logged as taken (so it has history). */
    fun addMed(s: FakeServices, name: String, personId: String = PersonEntity.DEFAULT_ID, group: String = ""): MedicationEntity = runBlocking {
        val today = LocalDate(2026, 12, 14)
        val v = EditorValues(
            name = name, strength = "500 mg", amount = "1", unit = "tablet", startDate = today,
            rule = RuleKind.INTERVAL, everyMinutes = 480,
            firstMode = FirstDoseMode.JUST_TOOK, firstDate = today, firstTime = LocalTime(9, 0),
            end = EndKind.COUNT, count = "3", personId = personId, group = group,
        )
        saveEditor(s, null, v.toDraft(null, s.zone.id, false)!!, v, null, true)
        s.db.medications().all().first { it.name == name }
    }

    fun nameDefault(s: FakeServices, name: String = "Persona Uno", label: String = "Uno") = runBlocking {
        s.repo.savePerson(PersonEntity.DEFAULT.copy(name = name, label = label, colorArgb = PersonPalette[0]))
    }

    fun addPerson(s: FakeServices, name: String = "Persona Dos", label: String = "Dos"): PersonEntity = runBlocking {
        s.repo.addPerson(name, label, PersonPalette[1])
    }
}

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
    waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.waitForGone(text: String, substring: Boolean = false) =
    waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isEmpty() }

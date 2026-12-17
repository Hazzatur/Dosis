package com.hazzatur.dosis.ui.report

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.hazzatur.dosis.shared.db.PersonEntity
import com.hazzatur.dosis.testing.FakeServices

/**
 * Test stand-ins for the people UI (U3 screens): a plain chip per person labelled "pick:<name>", so the tests don't
 * depend on how U1's shared PersonPicker draws itself; and a household of synthetic people.
 */
object TestPeople {
    val picker: @Composable (String, List<PersonEntity>, (String) -> Unit, Modifier) -> Unit = { selected, people, onSelect, modifier ->
        Row(modifier) {
            people.forEach { p -> FilterChip(p.id == selected, { onSelect(p.id) }, { Text("pick:" + p.name) }) }
        }
    }

    /** Names the default person "Persona Uno" (label Uno) and adds the others; @return their ids in that order. */
    suspend fun household(s: FakeServices, vararg others: Pair<String, String>): List<String> {
        s.repo.savePerson(PersonEntity.DEFAULT.copy(name = "Persona Uno", label = "Uno"))
        return listOf(PersonEntity.DEFAULT_ID) + others.map { (name, label) -> s.repo.addPerson(name, label).id }
    }
}

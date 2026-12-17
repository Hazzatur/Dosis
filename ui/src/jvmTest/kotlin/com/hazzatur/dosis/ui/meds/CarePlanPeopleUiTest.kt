package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.InstructionEntity
import com.hazzatur.dosis.shared.db.InstructionKind
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.report.LocalPersonPicker
import com.hazzatur.dosis.ui.report.TestPeople
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The care plan per person (plan v0.7 §6): chips with 2+ people, one person's items, quick-add goes to that person. */
@OptIn(ExperimentalTestApi::class)
class CarePlanPeopleUiTest {
    private val saved = Locale.getDefault()
    private val services = FakeServices()

    @AfterTest fun restore() {
        services.db.close()
        Locale.setDefault(saved)
    }

    private fun ComposeUiTest.waitFor(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitGone(text: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    @Test fun onePersonsCarePlanAndQuickAddGoesToThem() = runComposeUiTest {
        val ids = runBlocking {
            val ids = TestPeople.household(services, "Persona Dos" to "Dos")
            services.repo.saveInstruction(InstructionEntity(id = "q1", kind = InstructionKind.QUESTION, text = "Uno question", updatedAt = 0, updatedBy = "", personId = ids[0]))
            services.repo.saveInstruction(InstructionEntity(id = "q2", kind = InstructionKind.QUESTION, text = "Dos question", updatedAt = 0, updatedBy = "", personId = ids[1]))
            ids
        }
        Locale.setDefault(Locale.US)
        val dt = JvmDateTimeText(locale = { Locale.US }, zone = { java.time.ZoneId.of(services.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides services, LocalDateTimeText provides dt, LocalPersonPicker provides TestPeople.picker) {
                    CarePlanScreen(PaddingValues(), SnackbarHostState()) { Text("Header") }
                }
            }
        }
        // No filter: the first person.
        waitFor("Uno question")
        onNodeWithText("Dos question").assertDoesNotExist()
        onNodeWithText("pick:Persona Dos").performClick()
        waitFor("Dos question")
        waitGone("Uno question")

        onAllNodes(hasSetTextAction()).onFirst().performTextInput("Another one")
        onNodeWithContentDescription("Add").performClick()
        waitUntil(timeoutMillis = 10_000) { runBlocking { services.db.instructions().observeAll().first().size } == 3 }
        val added = runBlocking { services.db.instructions().observeAll().first() }.first { it.text == "Another one" }
        assertEquals(ids[1], added.personId)
    }
}

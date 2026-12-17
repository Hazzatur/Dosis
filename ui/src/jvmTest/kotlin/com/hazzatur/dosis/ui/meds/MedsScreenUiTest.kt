package com.hazzatur.dosis.ui.meds

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.theme.DosisTheme
import com.hazzatur.dosis.ui.today.TodayFixture
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Renders the Meds tab and the editor (new + edit) on the JVM with in-memory services. Synthetic data only. */
@OptIn(ExperimentalTestApi::class)
class MedsScreenUiTest {
    private val saved = Locale.getDefault()

    @BeforeTest fun english() = Locale.setDefault(Locale.US)
    @AfterTest fun restore() = Locale.setDefault(saved)

    /** Testamol every 8 h, 3 doses, the first logged as taken now (so it has history). */
    private fun servicesWithTestamol(): FakeServices = FakeServices().also { s ->
        val today = LocalDate(2026, 12, 14)
        val v = EditorValues(
            name = "Testamol", strength = "500 mg", amount = "1", unit = "tablet", startDate = today, color = MedSwatches[0],
            rule = RuleKind.INTERVAL, everyMinutes = 480,
            firstMode = FirstDoseMode.JUST_TOOK, firstDate = today, firstTime = LocalTime(9, 0),
            end = EndKind.COUNT, count = "3",
        )
        runBlocking { saveEditor(s, null, v.toDraft(null, s.zone.id, false)!!, v, null, true) }
    }

    private fun ComposeUiTest.showMeds(s: FakeServices) {
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides s) {
                    MedsScreen(PaddingValues(0.dp), remember { SnackbarHostState() })
                }
            }
        }
    }

    private fun ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    @Test fun listShowsTheCourse() = runComposeUiTest {
        showMeds(servicesWithTestamol())
        waitForText("Testamol")
        onNodeWithText("Meds").assertExists()
        onNodeWithText("Medicines").assertExists()
        onNodeWithText("Care plan").assertExists()
        onNodeWithText("500 mg · 1 tablet · every 8 h").assertExists()
        onNodeWithText("1 of 3 doses taken", substring = true).assertExists()
        onNodeWithText("Stop course").assertExists()
        onNodeWithText("Add medicine", useUnmergedTree = true).assertExists()
        // Material 3 1.5 names an extended FAB after its icon's content description (the text is hidden from
        // accessibility): the button must still be announced as "Add medicine".
        onNodeWithContentDescription("Add medicine").assertExists()
    }

    @Test fun untouchedEditorClosesWithoutAsking() = runComposeUiTest {
        showMeds(servicesWithTestamol())
        waitForText("Testamol")
        onNodeWithText("Testamol").performClick()
        waitForText("Edit medicine")
        onNodeWithContentDescription("Close").performClick()
        waitForText("Stop course")
        onNodeWithText("Discard changes?").assertDoesNotExist()
    }

    @Test fun emptyListAndNewEditor() = runComposeUiTest {
        showMeds(FakeServices())
        waitForText("No medicines yet", substring = true)
        onNodeWithText("Add medicine", useUnmergedTree = true).performClick()
        waitForText("What")
        onNodeWithText("Add medicine").assertExists() // editor title
        onNodeWithText("When").assertExists()
        onNodeWithText("Every few hours").performClick()
        onNodeWithText("How often").assertExists()
        onNodeWithText("Every 8 h").performClick()
        onNodeWithText("Preview").assertExists()
        onNodeWithText("Fill in the schedule to see the doses.").assertExists()
        // Something was chosen: closing asks first.
        onNodeWithContentDescription("Close").performClick()
        onNodeWithText("Discard changes?").assertExists()
        onNodeWithText("Discard").performClick()
        waitForText("No medicines yet", substring = true)
    }

    @Test fun editExistingCourse() = runComposeUiTest {
        showMeds(servicesWithTestamol())
        waitForText("Testamol")
        onNodeWithText("Testamol").performClick()
        waitForText("Edit medicine")
        onNodeWithText("Changes start from").assertExists()
        onNodeWithText("Stop treatment").assertExists()
        onNodeWithText("Preview").assertExists()
        onNodeWithContentDescription("More options").performClick()
        onNodeWithText("Delete medicine").performClick()
        onNodeWithText("Delete Testamol?").assertExists()
        onNodeWithText("Its 1 logged dose will no longer be shown.", substring = true).assertExists()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Stop treatment").performScrollTo().performClick()
        onNodeWithText("Stop Testamol?").assertExists()
    }

    @Test fun dirtyEditorBackAsksToDiscard() = runComposeUiTest {
        showMeds(servicesWithTestamol())
        waitForText("Testamol")
        onNodeWithText("Testamol").performClick()
        waitForText("Edit medicine")
        onAllNodes(hasSetTextAction())[0].performTextInput(" forte")
        // The Close button runs the same back action PlatformBackHandler gets.
        onNodeWithContentDescription("Close").performClick()
        onNodeWithText("Discard changes?").assertExists()
        onNodeWithText("Keep editing").performClick()
        onNodeWithText("Discard changes?").assertDoesNotExist()
        onNodeWithText("Edit medicine").assertExists()
        onNodeWithContentDescription("Close").performClick()
        onNodeWithText("Discard").performClick()
        waitForText("Stop course")
        onNodeWithText("Testamol").assertExists()
    }

    /** The as-needed card's "Last uses" line reads like the PRN sheet ([whenText]): today, yesterday and older. */
    @Test fun lastUsesMatchWhenText() = runComposeUiTest {
        val f = TodayFixture()
        val uses = listOf(f.at(7, 5), f.at(21, 0, day = 13), f.at(21, 0, day = 11))
        runBlocking {
            f.seed()
            uses.forEach { f.services.repo.takeAsNeeded(f.gotas.id, it) }
        }
        var expected: List<String> = emptyList()
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides f.services) {
                    expected = uses.map { whenText(it) }
                    MedsScreen(PaddingValues(0.dp), remember { SnackbarHostState() })
                }
            }
        }
        waitForText("Last uses:", substring = true)
        assertEquals(3, expected.size)
        assertTrue(expected[1].startsWith("yesterday "), expected[1])
        assertTrue(expected[2].startsWith("Dec 11, 2026 "), expected[2])
        onNodeWithText("Last uses: " + expected.joinToString(", ")).performScrollTo().assertExists()
        f.services.db.close()
    }
}

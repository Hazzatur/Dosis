package com.hazzatur.dosis.ui.today

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlinx.coroutines.runBlocking
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * TodayScreen + the as-needed sheet rendered with FakeServices (in-memory Room, synthetic doses: Testamol 02:30
 * superseded, Testamol + Placebina due at 08:30, Placebina gotas as needed and taken at 08:00).
 */
@OptIn(ExperimentalTestApi::class)
class TodayScreenUiTest {
    private val saved = Locale.getDefault()
    private val f = TodayFixture()
    private val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    @AfterTest fun restore() {
        owner.viewModelStore.clear()
        f.services.db.close()
        Locale.setDefault(saved)
    }

    private fun ComposeUiTest.show(locale: Locale) {
        Locale.setDefault(locale)
        runBlocking {
            f.seed(withQuestion = true)
            f.services.repo.takeAsNeeded(f.gotas.id, f.at(8, 0))
        }
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(
                    LocalServices provides f.services,
                    LocalDateTimeText provides dt,
                    LocalViewModelStoreOwner provides owner,
                ) {
                    // Default vm parameter: viewModel { TodayViewModel(LocalServices.current) }.
                    TodayScreen(remember { SnackbarHostState() }, PaddingValues(), onImport = {})
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.scrollTo(text: String, substring: Boolean = false) {
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = substring))
        onAllNodesWithText(text, substring = substring)[0].assertExists()
    }

    @Test fun today_and_prn_sheet_in_english() = runComposeUiTest {
        show(Locale.US)
        waitFor("Due now")
        onNodeWithText("Monday, December 14, 2026").assertExists()

        // Back-fill card: record only.
        onNodeWithText("Earlier doses not logged").assertExists()
        onNodeWithText("Never take two doses to catch up", substring = true).assertExists()
        onNodeWithText("All on time").assertExists()
        onNodeWithText("Took it at…").assertExists()
        onNodeWithText("Not taken").assertExists()
        onNodeWithText("Not sure").assertExists()

        // Due now: two doses at 08:30, "Take all", and Take only on those two (never on the superseded one).
        scrollTo("Take all")
        assertEquals(2, onAllNodesWithText("Take").fetchSemanticsNodes().size)
        onAllNodesWithText("Testamol")[0].assertExists()
        onAllNodesWithText("Placebina")[0].assertExists()

        // As needed, with the guard's "available from" line.
        scrollTo("As needed")
        scrollTo("Take Placebina gotas now")
        onNodeWithText("Available from", substring = true).assertExists()
        onNodeWithText("1 of 3 in 24 h", substring = true).assertExists()

        // PRN sheet: too soon → explain, Wait logs nothing.
        onNodeWithText("Take Placebina gotas now").performClick()
        waitFor("Too soon for another dose of Placebina gotas")
        onNodeWithText("Log it anyway").assertExists()
        onNodeWithText("Other medicines can contain the same ingredient", substring = true).assertExists()
        onNodeWithText("Wait").performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithText("Too soon for another dose of Placebina gotas").fetchSemanticsNodes().size)
        assertEquals(1, runBlocking { f.services.db.doses().takenForMedication(f.gotas.id).size })

        // "Took it earlier…" asks for the time.
        onNodeWithText("Took it earlier…").performClick()
        waitFor("When did you take Placebina gotas?")
        onNodeWithText("Cancel").performClick()
        waitForIdle()

        scrollTo("Can I take Testamol with food?")
    }

    @Test fun today_in_spanish() = runComposeUiTest {
        show(Locale.forLanguageTag("es-MX"))
        waitFor("Es hora")
        onNodeWithText("Lunes, 14 de diciembre de 2026").assertExists()
        scrollTo("Tomé todas")
        scrollTo("Si es necesario")
    }
}

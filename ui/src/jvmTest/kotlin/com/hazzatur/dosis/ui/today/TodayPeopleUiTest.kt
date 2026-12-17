package com.hazzatur.dosis.ui.today

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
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
import com.hazzatur.dosis.data.ViewFilter
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.db.DoseStatus
import com.hazzatur.dosis.shared.db.PersonEntity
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
 * Today rendered with two people (synthetic "Persona Uno" / "Persona Dos"): per-person "Take all · Dos", the
 * hidden-due banner and "Show everyone", the muted card, in English and Spanish (es-MX).
 */
@OptIn(ExperimentalTestApi::class)
class TodayPeopleUiTest {
    private val saved = Locale.getDefault()
    private val f = TodayFixture()
    private val snackbar = SnackbarHostState()
    private val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    @AfterTest fun restore() {
        owner.viewModelStore.clear()
        f.services.db.close()
        Locale.setDefault(saved)
    }

    private fun ComposeUiTest.show(locale: Locale, filter: (() -> ViewFilter)? = null, onlyUno: Boolean = false) {
        Locale.setDefault(locale)
        runBlocking {
            f.seedTwoPeople()
            if (filter != null) f.services.settings.setViewFilter(filter().encode())
            if (onlyUno) {
                val s = f.scopeOnly(PersonEntity.DEFAULT_ID)
                f.services.repo.ringScope = { s }
            }
        }
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of(f.zone.id) })
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(
                    LocalServices provides f.services,
                    LocalDateTimeText provides dt,
                    LocalViewModelStoreOwner provides owner,
                ) {
                    TodayScreen(snackbar, PaddingValues(), onImport = {})
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.count(text: String, substring: Boolean = false) =
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().size

    private fun ComposeUiTest.scrollTo(text: String, substring: Boolean = false) {
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = substring))
        onAllNodesWithText(text, substring = substring)[0].assertExists()
    }

    @Test fun filtered_to_dos_shows_hidden_due_banner_and_take_all_logs_only_dos() = runComposeUiTest {
        show(Locale.US, filter = { ViewFilter.Person(f.dos.id) }, onlyUno = true)
        waitFor("2 doses due for other people are hidden")
        onNodeWithText("Show everyone").assertExists()
        onNodeWithText("This device doesn't ring for: Dos").assertExists()
        scrollTo("Take all · Dos")
        assertEquals(0, count("Take all · Uno"))
        assertEquals(0, count("Take all"))
        // Dos's cards say this phone doesn't ring for them.
        waitFor("Doesn't ring here")

        onNodeWithText("Take all · Dos").performClick()
        // Undo snackbar names whose card was hit (the scaffold shows it; the state is ours here).
        waitUntil(timeoutMillis = 15_000) { snackbar.currentSnackbarData?.visuals?.message == "Logged · Dos" }
        runBlocking {
            assertEquals(DoseStatus.TAKEN, f.services.db.doses().byId("${f.placebina.id}@${f.at(8, 30) / 1000}")!!.status)
            assertEquals(DoseStatus.TAKEN, f.services.db.doses().byId("${f.dosamol.id}@${f.at(8, 30) / 1000}")!!.status)
            assertEquals(DoseStatus.PLANNED, f.services.db.doses().byId(f.testamolDue.id)!!.status)
        }

        // "Show everyone" resets the remembered filter; Uno's card comes back.
        scrollTo("Show everyone")
        onNodeWithText("Show everyone").performClick()
        waitUntil(timeoutMillis = 15_000) { count("Show everyone") == 0 }
        assertEquals("", runBlocking { f.services.settings.current().viewFilter })
    }

    @Test fun everyone_shows_one_card_per_person_in_spanish() = runComposeUiTest {
        show(Locale.forLanguageTag("es-MX"))
        waitFor("Es hora")
        scrollTo("Tomar todas · Dos")
        assertEquals(0, count("Tomé todas"))
        assertEquals(0, count("Ver a todos"))
        scrollTo("Si es necesario")
    }

    @Test fun spanish_hidden_due_banner() = runComposeUiTest {
        show(Locale.forLanguageTag("es-MX"), filter = { ViewFilter.Person(PersonEntity.DEFAULT_ID) })
        // Dos: Placebina + Dosamol due, Dosamol 02:30 not logged.
        waitFor("3 dosis de otras personas están ocultas")
        onNodeWithText("Ver a todos").assertExists()
    }
}

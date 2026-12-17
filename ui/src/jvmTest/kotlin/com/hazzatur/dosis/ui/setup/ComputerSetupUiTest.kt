package com.hazzatur.dosis.ui.setup

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.theme.DosisTheme
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The desktop first-run sheet: honesty, phone question → own list, no-lock line, test reminder, start at login. */
@OptIn(ExperimentalTestApi::class)
class ComputerSetupUiTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    @Test fun englishFlow() = runComposeUiTest {
        Locale.setDefault(Locale.US)
        val services = FakeServices()
        var done = 0
        var autostart = false
        setContent {
            var on by remember { mutableStateOf(false) }
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides services) {
                    ComputerSetup(onDone = { done++ }, startAtLogin = on, onStartAtLogin = { on = it; autostart = it })
                }
            }
        }
        onNodeWithText("Dosis reminds you on this computer only while it's on", substring = true).assertExists()
        onNodeWithText("Do you also use Dosis on a phone?").assertExists()
        onNodeWithText("No").performClick()
        onNodeWithText("This computer keeps its own list.", substring = true).assertExists()
        onNodeWithText("There's no app lock on this computer.", substring = true).assertExists()
        onNodeWithText("Test reminder in 10 s").performScrollTo().performClick()
        waitForIdle()
        assertEquals(1, services.reminders.tests)
        onNodeWithText("A test reminder will appear in 10 seconds.").assertExists()
        onNodeWithText("Start at login").performScrollTo().performClick()
        waitForIdle()
        assertEquals(true, autostart)
        onNodeWithText("Done").performScrollTo().performClick()
        assertEquals(1, done)
    }

    @Test fun spanishCopy() = runComposeUiTest {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        setContent {
            DosisTheme(AppSettings()) {
                CompositionLocalProvider(LocalServices provides FakeServices()) { ComputerSetup(onDone = {}) }
            }
        }
        onNodeWithText("¿También usas Dosis en un teléfono?").assertExists()
        onNodeWithText("Sí").performClick()
        // No sync in this build: the own-list line instead of the connect section.
        onNodeWithText("Esta computadora lleva su propia lista.", substring = true).assertExists()
        onNodeWithText("Abrir al iniciar sesión").assertDoesNotExist()
    }
}

package com.hazzatur.dosis.ui.common

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ThemeMode
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.shared.repo.DoseState
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.icons.DosisIcons
import com.hazzatur.dosis.ui.meds.durationText
import com.hazzatur.dosis.ui.theme.DosisTheme
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test

/** Smoke test of the moved widgets + the runComposeUiTest setup wave 1 uses (fake services, Spanish strings). */
@OptIn(ExperimentalTestApi::class)
class CommonUiTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    @Test fun widgetsRenderInSpanishWithEveryTheme() {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        val services = FakeServices()
        for (mode in ThemeMode.entries) runComposeUiTest {
            setContent {
                DosisTheme(AppSettings(themeMode = mode)) {
                    CompositionLocalProvider(LocalServices provides services) {
                        DosisCard {
                            SectionTitle("Testamol")
                            StatusIcon(DoseState.TAKEN)
                            StatusIcon(DoseState.OVERDUE)
                            MedDot(0xFF00897BL)
                            Text(amountText(2.0, "tablet"))
                            Text(durationText(130 * 60_000L))
                            Text(timeText(0L))
                        }
                    }
                }
            }
            onNodeWithText("Testamol").assertExists()
            onNodeWithContentDescription("Tomada").assertExists()
            onNodeWithText("2 h 10 min").assertExists()
        }
    }

    @Test fun everyIconBuilds() {
        val all: List<Any> = listOf(DosisIcons.Filled, DosisIcons.AutoMirrored.Filled)
        var n = 0
        for (o in all) for (m in o.javaClass.methods.filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType.simpleName == "ImageVector" }) {
            val v = m.invoke(o) as androidx.compose.ui.graphics.vector.ImageVector
            check(v.defaultWidth.value == 24f)
            n++
        }
        check(n == 41) { "expected 41 icons, got $n" }
    }
}

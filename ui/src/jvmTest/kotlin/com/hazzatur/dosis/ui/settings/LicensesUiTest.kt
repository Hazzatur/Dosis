package com.hazzatur.dosis.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.LocalServices
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.testing.FakeServices
import com.hazzatur.dosis.ui.text.JvmDateTimeText
import com.hazzatur.dosis.ui.text.LocalDateTimeText
import com.hazzatur.dosis.ui.theme.DosisTheme
import java.time.ZoneId
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Settings → About → Open-source licenses, rendered inside SettingsScreen with FakeServices: open, platform rows,
 * one show/hide toggle per license, Back closes it (the desktop/web Esc path goes through NavigationEventDispatcher).
 */
@OptIn(ExperimentalTestApi::class)
class LicensesUiTest {
    private val saved = Locale.getDefault()
    private val opened = mutableListOf<FakeServices>()

    @AfterTest fun restore() {
        opened.forEach { it.db.close() }
        Locale.setDefault(saved)
    }

    private fun services(platform: Platform): AppServices {
        val f = FakeServices().also { opened += it }
        return object : AppServices by f {
            override val platform: Platform = platform
        }
    }

    private fun ComposeUiTest.show(s: AppServices, locale: Locale, dispatcher: NavigationEventDispatcher, fontScale: Float = 1f) {
        Locale.setDefault(locale)
        val dt = JvmDateTimeText(locale = { locale }, zone = { ZoneId.of("America/Mexico_City") })
        setContent {
            val owner = remember {
                object : NavigationEventDispatcherOwner {
                    override val navigationEventDispatcher: NavigationEventDispatcher = dispatcher
                }
            }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                DosisTheme(AppSettings()) {
                    CompositionLocalProvider(
                        LocalServices provides s,
                        LocalDateTimeText provides dt,
                        LocalNavigationEventDispatcherOwner provides owner,
                    ) {
                        SettingsScreen(PaddingValues(), onImport = {}, onLoadBundled = null, onExport = {}, onRunSetup = {})
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.waitFor(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.count(text: String, substring: Boolean = false) =
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().size

    private fun ComposeUiTest.scrollList(text: String, substring: Boolean = false) =
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = substring))

    /** Scrolls to the section heading of [title] (rows show the same license name, but not as a heading). */
    private fun ComposeUiTest.scrollToSection(title: String) =
        onNode(hasScrollToNodeAction()).performScrollToNode(hasText(title) and isHeading())

    private fun ComposeUiTest.toggleOf(title: String) =
        onNode(hasAnySibling(hasText(title) and isHeading()) and (hasText("Show license text") or hasText("Hide license text")))

    private fun ComposeUiTest.open(button: String, title: String) {
        waitFor(button)
        onNodeWithText(button).performScrollTo().performClick()
        waitUntil(timeoutMillis = 15_000) {
            onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun desktop_english_open_toggle_and_back() = runComposeUiTest {
        val dispatcher = NavigationEventDispatcher()
        val back = DirectNavigationEventInput()
        dispatcher.addInput(back)
        show(services(Platform(Platform.DESKTOP, isDebug = false)), Locale.US, dispatcher)
        open("Open-source licenses", "Open-source licenses")
        // Settings is gone (own root, not nested in its scroll); the heading and the GPL body are there.
        assertEquals(0, count("Appearance"))
        onNodeWithText("Dosis is free software under the GNU General Public License", substring = true).assertExists()
        // No version from the host: no version line.
        assertEquals(0, count("Version ", substring = true))
        onNodeWithText("github.com/Hazzatur/Dosis").assertExists()

        // GPL-3.0 text: shown on demand, as reflowed paragraphs, and hidden again.
        onAllNodesWithText("Show license text").onFirst().performClick()
        waitFor("GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007")
        onNodeWithText("Hide license text").assertExists()
        onNodeWithText("Hide license text").performClick()
        waitUntil(timeoutMillis = 15_000) { count("GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007") == 0 }

        // Desktop rows: Skia's bundle, dbus-java, the Java runtime, qrcode-kotlin; no Android-only or web-only rows.
        scrollList("Skia and the libraries it bundles", substring = true)
        scrollList("dbus-java")
        scrollList("qrcode-kotlin")
        onNodeWithText("Copyright (c) 2021 Rafael Lins").assertExists()
        scrollList("OpenJDK (Eclipse Temurin), in the AppImage")
        assertEquals(0, count("CameraX"))
        assertEquals(0, count("Noto Sans", substring = true))

        // One section per license below the rows: the MIT text opens once for every MIT library.
        scrollToSection("MIT License")
        toggleOf("MIT License").performClick()
        waitFor("Permission is hereby granted", substring = true)
        toggleOf("MIT License").performClick()
        scrollToSection("BSD 3-Clause License")
        assertEquals(0, count("SIL Open Font License 1.1"))

        // Back (Esc on desktop and web) closes the screen and lands on Settings again.
        runOnIdle { back.backCompleted() }
        waitFor("Appearance", substring = false)
        assertEquals(0, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Open-source licenses")).fetchSemanticsNodes().size)
        onNodeWithText("Open-source licenses").assertExists()
    }

    @Test fun web_spanish_version_font_and_close_button() = runComposeUiTest {
        show(services(Platform(Platform.WEB, isDebug = false, version = "0.8.0")), Locale.forLanguageTag("es-MX"), NavigationEventDispatcher())
        open("Licencias de código abierto", "Licencias de código abierto")
        onNodeWithText("Versión 0.8.0").assertExists()
        onNodeWithText("github.com/Hazzatur/Dosis/tree/v0.8.0").assertExists()
        onNodeWithText("Dosis incluye código de estos proyectos", substring = true).assertExists()
        scrollList("Noto Sans (DosisSans font subset)")
        scrollList("js-joda (core and time zones)")
        assertEquals(0, count("dbus-java"))
        scrollToSection("SIL Open Font License 1.1")
        // The close button (48 dp, "Cerrar") closes it too.
        onNodeWithContentDescription("Cerrar").performClick()
        waitFor("Licencias de código abierto")
        waitFor("Apariencia")
    }

    @Test fun android_large_font_apache_section_with_notice() = runComposeUiTest {
        show(services(Platform(Platform.ANDROID, isDebug = false, version = "0.8.0")), Locale.US, NavigationEventDispatcher(), fontScale = 2f)
        open("Open-source licenses", "Open-source licenses")
        onNodeWithText("Version 0.8.0").assertExists()
        assertEquals(0, count("Skia and the libraries it bundles", substring = true))
        scrollList("Jakarta Dependency Injection")
        scrollToSection("Apache License 2.0")
        // Open the Apache section: its text and Jakarta's NOTICE load below it.
        toggleOf("Apache License 2.0").performClick()
        // At 200% text the screen still scrolls to the end of the long text (no fixed heights, no crash).
        waitUntil(timeoutMillis = 15_000) { runCatching { scrollList("Jakarta Dependency Injection: NOTICE") }.isSuccess }
        scrollList("Notices for Eclipse Jakarta Dependency Injection", substring = true)
        scrollList("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION")
    }
}

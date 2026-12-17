package com.hazzatur.dosis.ui.settings

import com.hazzatur.dosis.i18n.StringTrees
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.ui.res.Res
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** LicenseList data, the shipped license texts and the strings of Settings → About → Open-source licenses. */
class LicensesTest {
    private val repo = File(System.getProperty("dosis.repoRoot") ?: "..")
    private val licenses = File(StringTrees.compose, "files/licenses")

    private fun names(platform: String) = Licenses.forPlatform(platform).map { it.name }.toSet()

    @Test fun gplTextIsByteIdenticalToLicense() {
        assertContentEquals(File(repo, "LICENSE").readBytes(), File(licenses, "GPL-3.0.txt").readBytes())
    }

    @Test fun everyLicenseTextAndNoticeLoadsThroughComposeResources() = runBlocking {
        val files = LicenseId.entries.mapNotNull { it.file } + Licenses.all.mapNotNull { it.notice?.let { n -> "notices/$n" } }
        assertTrue(files.size >= 6, "$files")
        for (f in files) {
            val text = Res.readBytes(Licenses.resourcePath(f)).decodeToString()
            assertTrue(text.isNotBlank(), f)
            assertTrue(licenseParagraphs(text).size >= 3, f)
        }
        // Only the link-only licenses have no text file.
        assertEquals(setOf(LicenseId.PUBLIC_DOMAIN, LicenseId.GPL_2_CE), LicenseId.entries.filter { it.file == null }.toSet())
    }

    @Test fun platformFiltering() {
        val android = names(Platform.ANDROID)
        val desktop = names(Platform.DESKTOP)
        val web = names(Platform.WEB)
        val skia = Licenses.all.single { it.name.startsWith("Skia and the libraries it bundles") }.name
        // qrcode-kotlin (L0 added it to :ui) and MaterialKolor (MIT) everywhere.
        for (all in listOf(android, desktop, web)) {
            assertTrue("qrcode-kotlin" in all && "MaterialKolor" in all && "SQLite" in all && "Ktor" in all, "$all")
        }
        // Skia's bundle: desktop and web only (Android uses the platform's Skia).
        assertTrue(skia in desktop && skia in web)
        assertFalse(skia in android)
        assertTrue("dbus-java" in desktop && "dbus-java" !in android && "dbus-java" !in web)
        assertTrue(Licenses.all.single { it.license == LicenseId.GPL_2_CE }.platforms == setOf(Platform.DESKTOP))
        assertTrue("CameraX" in android && "CameraX" !in desktop && "CameraX" !in web)
        assertTrue("js-joda (core and time zones)" in web && "js-joda (core and time zones)" !in desktop)
        val font = Licenses.all.single { it.license == LicenseId.OFL_1_1 }
        assertEquals(setOf(Platform.WEB), font.platforms)
        // Server-only code (Logback) never appears in an app.
        assertTrue(Licenses.all.none { it.name.contains("Logback", ignoreCase = true) })
        assertEquals(emptyList(), Licenses.forPlatform("server"))
        // One text section per license used there; OFL only on the web.
        assertEquals(listOf(LicenseId.APACHE_2, LicenseId.MIT, LicenseId.BSD_3), Licenses.sectionsFor(Licenses.forPlatform(Platform.ANDROID)))
        assertEquals(listOf(LicenseId.APACHE_2, LicenseId.MIT, LicenseId.BSD_3, LicenseId.OFL_1_1), Licenses.sectionsFor(Licenses.forPlatform(Platform.WEB)))
    }

    @Test fun entriesAreWellFormed() {
        val valid = setOf(Platform.ANDROID, Platform.DESKTOP, Platform.WEB)
        assertEquals(Licenses.all.size, Licenses.all.map { it.name }.toSet().size, "duplicate names")
        for (e in Licenses.all) {
            assertTrue(e.platforms.isNotEmpty() && valid.containsAll(e.platforms), e.name)
            assertTrue(e.url.startsWith("https://"), e.name)
            if (e.license == LicenseId.MIT || e.license == LicenseId.BSD_3) {
                assertTrue(e.copyright.isNotEmpty() && e.copyright.all { it.contains("copyright", ignoreCase = true) }, e.name)
            }
            e.notice?.let { assertTrue(File(licenses, "notices/$it").isFile, it) }
        }
        // The one Apache NOTICE file in the Android classpath ships with its library.
        assertEquals("jakarta.inject-api-NOTICE.md", Licenses.all.single { it.name == "Jakarta Dependency Injection" }.notice)
    }

    @Test fun paragraphsReflowHardWraps() {
        val text = "  TITLE\n\nFirst line\n   wraps here.\n\n\n  Second\tparagraph\n"
        assertEquals(listOf("TITLE", "First line wraps here.", "Second\tparagraph"), licenseParagraphs(text))
        assertEquals(listOf("a b"), licenseParagraphs("a\r\nb\r\n"))
    }

    @Test fun sourceLinkPointsAtTheReleaseTag() {
        assertEquals("https://github.com/Hazzatur/Dosis/tree/v0.8.0", licensesSourceUrl("0.8.0"))
        assertEquals("https://github.com/Hazzatur/Dosis", licensesSourceUrl(""))
        assertEquals("https://github.com/Hazzatur/Dosis", licensesSourceUrl("0.8.0-dev"))
    }

    @Test fun stringsMatchTheFinalCopy() {
        val en = StringTrees.parse(File(StringTrees.compose, "values/strings_licenses.xml")).associate { it.name to it.texts.getValue("") }
        val es = StringTrees.parse(File(StringTrees.compose, "values-es/strings_licenses.xml")).associate { it.name to it.texts.getValue("") }
        assertEquals(en.keys, es.keys)
        val expected = mapOf(
            "licenses_button" to ("Open-source licenses" to "Licencias de código abierto"),
            "licenses_title" to ("Open-source licenses" to "Licencias de código abierto"),
            "licenses_app_body" to (
                "Dosis is free software under the GNU General Public License, version 3 or later: you may use, share and change it under its terms. It comes with no warranty." to
                    "Dosis es software libre bajo la Licencia Pública General de GNU, versión 3 o posterior: puedes usarla, compartirla y modificarla según sus términos. Se ofrece sin ninguna garantía."
                ),
            "licenses_source" to ("Source code" to "Código fuente"),
            "licenses_third_party" to (
                "Dosis includes code from these open-source projects, each under its own license. Some of them include other libraries; follow each link for their notices." to
                    "Dosis incluye código de estos proyectos de código abierto, cada uno con su propia licencia. Algunos incluyen otras bibliotecas; sigue cada enlace para ver sus avisos."
                ),
            "licenses_show_text" to ("Show license text" to "Ver el texto de la licencia"),
            "licenses_hide_text" to ("Hide license text" to "Ocultar el texto de la licencia"),
            "licenses_version" to ("Version %1\$s" to "Versión %1\$s"),
            "licenses_text_error" to (
                "The license text could not be loaded. It is also at %1\$s" to "No se pudo cargar el texto de la licencia. También está en %1\$s"
                ),
        )
        assertEquals(expected.keys, en.keys)
        for ((k, v) in expected) {
            assertEquals(v.first, en[k], k)
            assertEquals(v.second, es[k], k)
        }
    }
}

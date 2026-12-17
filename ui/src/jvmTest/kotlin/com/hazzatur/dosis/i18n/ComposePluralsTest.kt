package com.hazzatur.dosis.i18n

import com.hazzatur.dosis.ui.res.Res
import com.hazzatur.dosis.ui.res.allPluralStringResources
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getPluralString
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Renders every Compose plural through the real resource reader: es-MX {0,1,2,5,1000000} and en {0,1,2}. Proves the
 * CLDR categories (es: one / many / other) match the XML, every placeholder is filled and no "%" is left.
 */
class ComposePluralsTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    private fun expectedCategory(lang: String, n: Int): String = when {
        n == 1 -> "one"
        lang == "es" && n != 0 && n % 1_000_000 == 0 -> "many"
        else -> "other"
    }

    private fun fill(template: String, n: Int): String = Regex("""%(\d+)\$[ds]""").replace(template) { n.toString() }

    @Test fun everyPluralRendersInSpanishAndEnglish() = runTest {
        val xml = mapOf(
            "en" to StringTrees.all(StringTrees.compose, "values"),
            "es" to StringTrees.all(StringTrees.compose, "values-es"),
        )
        val plurals = Res.allPluralStringResources
        assertTrue(plurals.isNotEmpty(), "no compose plurals found")
        val problems = mutableListOf<String>()
        for ((lang, tag, counts) in listOf(Triple("es", "es-MX", listOf(0, 1, 2, 5, 1_000_000)), Triple("en", "en-US", listOf(0, 1, 2)))) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            for ((name, res) in plurals.toSortedMap()) {
                val entry = xml.getValue(lang)["plurals:$name"] ?: run { problems += "$lang:$name missing in XML"; null } ?: continue
                val argCount = Regex("""%(\d+)\$""").findAll(entry.texts.values.joinToString()).maxOfOrNull { it.groupValues[1].toInt() } ?: 0
                for (n in counts) {
                    val args = Array<Any>(argCount) { n }
                    val text = getPluralString(res, n, *args)
                    val expected = fill(entry.texts.getValue(expectedCategory(lang, n)), n).replace("\\n", "\n")
                    if (text != expected) problems += "$tag:$name($n): \"$text\" != \"$expected\""
                    if ('%' in text) problems += "$tag:$name($n): % left in \"$text\""
                }
            }
        }
        assertEquals(emptyList(), problems, problems.joinToString("\n"))
    }
}

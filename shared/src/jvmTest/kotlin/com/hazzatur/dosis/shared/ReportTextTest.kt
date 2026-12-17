package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.report.ReportText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDate
import org.w3c.dom.Element
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The report's words (ReportText) against v0.4's Android strings_report.xml. A frozen copy of those files lives in
 * test resources (report-v04/), because A6 deletes the Android originals once nothing uses them.
 */
class ReportTextTest {
    private val langs = listOf(ReportText.EN, ReportText.ES)

    private class Xml(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    /** The document part of v0.4's strings_report.xml (from report_doc_title on), aapt escapes resolved. */
    private fun v04(dir: String): Xml {
        val stream = javaClass.getResourceAsStream("/report-v04/$dir/strings_report.xml") ?: error("missing report-v04/$dir")
        val doc = stream.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        var started = false
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val name = e.getAttribute("name")
            if (name == "report_doc_title") started = true
            if (!started) continue
            when (e.tagName) {
                "string" -> strings[name] = normalize(e.textContent)
                "plurals" -> {
                    val items = e.getElementsByTagName("item")
                    plurals[name] = (0 until items.length).associate {
                        val item = items.item(it) as Element
                        item.getAttribute("quantity") to normalize(item.textContent)
                    }
                }
            }
        }
        return Xml(strings, plurals)
    }

    /** aapt escapes (\' \" \\) resolved, unnumbered %d/%s numbered in order (%d ≡ %1$d). */
    private fun normalize(s: String): String {
        var n = 0
        val numbered = Regex("""%(\d+\$)?([ds%])""").replace(s) { m ->
            when {
                m.groupValues[2] == "%" -> "%%"
                m.groupValues[1].isNotEmpty() -> m.value
                else -> { n++; "%$n$" + m.groupValues[2] }
            }
        }
        return numbered.replace("\\'", "'").replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private val placeholder = Regex("""%(\d+)\$([ds])""")
    private fun placeholders(s: String) = placeholder.findAll(s).map { it.value }.toSortedSet()

    /** Wording changed on purpose since v0.4 (v0.6 es-MX pass): (lang, key) to (v0.4 text, current text). */
    private val changedSinceV04 = mapOf(
        (ReportText.ES to "report_sched_times") to ("diario a las %1\$s" to "diario: %1\$s"),
        (ReportText.ES to "report_fever_ended") to ("siguiente medición más baja %1\$s" to "primera medición más baja %1\$s"),
    )

    @Test fun everyV04ReportStringIsHereWithTheSameText() {
        for ((lang, dir) in listOf(ReportText.EN to "values", ReportText.ES to "values-es")) {
            val xml = v04(dir)
            assertEquals(86, xml.strings.size + xml.plurals.size, "document part of strings_report.xml ($dir)")
            assertEquals(xml.strings.keys, ReportText.strings(lang).keys, "$lang string keys")
            for ((k, v) in xml.strings) {
                val changed = changedSinceV04[lang to k]
                if (changed == null) assertEquals(v, normalize(ReportText.strings(lang).getValue(k)), "$lang $k")
                else {
                    assertEquals(changed.first, v, "$lang $k: v0.4 text")
                    assertEquals(changed.second, normalize(ReportText.strings(lang).getValue(k)), "$lang $k: v0.6 text")
                }
            }
            assertEquals(xml.plurals, ReportText.plurals(lang).mapValues { (_, f) -> f.mapValues { normalize(it.value) } }, "$lang plurals")
        }
    }

    /** While A6 has not deleted it yet, the live Android file must still match the frozen copy. */
    @Test fun frozenCopyMatchesTheAndroidFileWhileItExists() {
        for (dir in listOf("values", "values-es")) {
            val live = File("../androidApp/src/main/res/$dir/strings_report.xml")
            if (!live.exists()) continue
            val frozen = javaClass.getResourceAsStream("/report-v04/$dir/strings_report.xml")!!.use { it.readBytes() }
            assertTrue(frozen.contentEquals(live.readBytes()), "$dir/strings_report.xml changed: update ReportText and the frozen copy")
        }
    }

    @Test fun englishAndSpanishHaveTheSameKeysAndPlaceholders() {
        val en = ReportText.strings(ReportText.EN)
        val es = ReportText.strings(ReportText.ES)
        assertEquals(en.keys, es.keys)
        for (k in en.keys) assertEquals(placeholders(en.getValue(k)), placeholders(es.getValue(k)), k)
        assertEquals(ReportText.plurals(ReportText.EN).keys, ReportText.plurals(ReportText.ES).keys)
        for (k in ReportText.plurals(ReportText.EN).keys) {
            val all = langs.flatMap { ReportText.plurals(it).getValue(k).values }
            for (t in all) assertEquals(sortedSetOf("%1\$d"), placeholders(t), "$k: the count placeholder in every form: $t")
        }
    }

    @Test fun pluralFormsFollowCldr() {
        for ((k, forms) in ReportText.plurals(ReportText.EN)) assertEquals(setOf("one", "other"), forms.keys, k)
        for ((k, forms) in ReportText.plurals(ReportText.ES)) {
            assertEquals(setOf("one", "many", "other"), forms.keys, k)
            assertEquals(forms["other"], forms["many"], "$k: Spanish many = other")
        }
        assertEquals(listOf("other", "one", "other", "other", "other"), listOf(0, 1, 2, 5, 1_000_000).map { ReportText.pluralCategory("en", it) })
        assertEquals(listOf("other", "one", "other", "other", "many", "other"), listOf(0, 1, 2, 5, 1_000_000, 1_000_001).map { ReportText.pluralCategory("es-MX", it) })
        assertEquals("(1 more question in the PDF)", ReportText.q("en", "report_text_more_questions", 1, 1))
        assertEquals("(3 more questions in the PDF)", ReportText.q("en", "report_text_more_questions", 3, 3))
        assertEquals("(1 pregunta más en el PDF)", ReportText.q("es", "report_text_more_questions", 1, 1))
        assertEquals("(0 preguntas más en el PDF)", ReportText.q("es", "report_text_more_questions", 0, 0))
        assertEquals("(1000000 preguntas más en el PDF)", ReportText.q("es", "report_text_more_questions", 1_000_000, 1_000_000))
    }

    /** [ReportText.format] gives what Resources.getString(id, args) gave: java.util.Formatter in the report's locale. */
    @Test fun formatMatchesJavaFormatterForEveryString() {
        for ((lang, locale) in listOf("en" to Locale.forLanguageTag("en"), "es" to Locale.forLanguageTag("es-MX"))) {
            val all = ReportText.strings(lang) + ReportText.plurals(lang).flatMap { (k, f) -> f.map { (q, t) -> "$k[$q]" to t } }
            for ((k, t) in all) {
                val args: Array<Any> = (1..7).map { i ->
                    if (t.contains("%$i\$d")) (i * 1234) as Any else ("a$i ü %d \$1" as Any)
                }.toTypedArray()
                assertEquals(String.format(locale, t, *args), ReportText.format(t, args), "$lang $k")
            }
        }
        assertEquals("5% of 2 and x", ReportText.format("%d%% of %d and %s", arrayOf<Any>(5, 2, "x")))
        assertEquals("100%", ReportText.format("100%", arrayOf<Any>()))
        assertEquals("Patient: %1\$s", ReportText.s("en", "report_doc_patient"))
    }

    @Test fun datesMatchV04Patterns() {
        val en = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.forLanguageTag("en"))
        val es = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.forLanguageTag("es-MX"))
        var d = LocalDate(2026, 1, 1)
        repeat(400) {
            assertEquals(d.toJavaLocalDate().format(en), ReportText.date("en", d))
            assertEquals(d.toJavaLocalDate().format(es), ReportText.date("es-MX", d))
            d = LocalDate.fromEpochDays(d.toEpochDays() + 1)
        }
        assertEquals("Sep 5, 0999", ReportText.date("en", LocalDate(999, 9, 5)))
        assertEquals("05/09/0999", ReportText.date("es", LocalDate(999, 9, 5)))
        assertEquals("07:05", ReportText.time(LocalDateTime(2026, 12, 14, 7, 5)))
        assertEquals("23:59", ReportText.time(LocalDateTime(2026, 12, 14, 23, 59)))
    }
}

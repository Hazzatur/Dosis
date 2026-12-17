package com.hazzatur.dosis.i18n

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Checks the string resources as plain XML (no Android runtime):
 * - every Spanish <plurals> has one/many/other (CLDR 42+: "many" is for 1 000 000; give it the "other" text),
 *   every English one has one/other;
 * - English and Spanish files declare the same names, and each string uses the same placeholders in both;
 * - a plain <string> never puts a count right before a word ("%1$d minutes"): use <plurals> or "label: %d".
 */
class StringResourcesTest {
    private val res = listOf(File("src/main/res"), File("androidApp/src/main/res")).first { it.isDirectory }

    /** Plain strings with a count + word that are fine on purpose. */
    private val allowedCountWord = setOf("report_more") // "…and %1$d more": no noun to agree with

    /** Known offenders still to be fixed; empty for v0.4. Add a name only with a plan to fix it. */
    private val pendingCountWord = setOf<String>()

    private data class Entry(val kind: String, val name: String, val texts: Map<String, String>)

    private fun parse(file: File): List<Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = mutableListOf<Entry>()
        val root = doc.documentElement
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val name = e.getAttribute("name")
            if (e.getAttribute("translatable") == "false") continue
            when (e.tagName) {
                "string" -> out += Entry("string", name, mapOf("" to e.textContent))
                "plurals" -> {
                    val items = e.getElementsByTagName("item")
                    out += Entry("plurals", name, (0 until items.length).associate {
                        val it2 = items.item(it) as Element
                        it2.getAttribute("quantity") to it2.textContent
                    })
                }
                "string-array" -> {
                    val items = e.getElementsByTagName("item")
                    out += Entry("array", name, (0 until items.length).associate { it.toString() to items.item(it).textContent })
                }
            }
        }
        return out
    }

    private fun files(dir: String) = File(res, dir).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }
        .orEmpty().sortedBy { it.name }

    private val placeholder = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[sdfx]""")
    private fun placeholders(s: String) = placeholder.findAll(s.replace("%%", "")).map { m ->
        m.value.last() + (m.groupValues[1].ifEmpty { "?" })
    }.toSortedSet()

    @Test fun everySpanishPluralHasOneManyOther() {
        val bad = files("values-es").flatMap { f -> parse(f).filter { it.kind == "plurals" && it.texts.keys != setOf("one", "many", "other") }.map { "${f.name}:${it.name} ${it.texts.keys}" } }
        assertTrue(bad.isEmpty(), "es plurals need one/many/other: $bad")
    }

    @Test fun everyEnglishPluralHasOneOther() {
        val bad = files("values").flatMap { f -> parse(f).filter { it.kind == "plurals" && it.texts.keys != setOf("one", "other") }.map { "${f.name}:${it.name} ${it.texts.keys}" } }
        assertTrue(bad.isEmpty(), "en plurals need one/other: $bad")
    }

    @Test fun englishAndSpanishDeclareTheSameNames() {
        val problems = mutableListOf<String>()
        for (en in files("values")) {
            val es = File(res, "values-es/${en.name}")
            if (!es.exists()) { problems += "missing values-es/${en.name}"; continue }
            val a = parse(en).associateBy { it.kind + ":" + it.name }
            val b = parse(es).associateBy { it.kind + ":" + it.name }
            (a.keys - b.keys).forEach { problems += "${en.name}: only in English: $it" }
            (b.keys - a.keys).forEach { problems += "${en.name}: only in Spanish: $it" }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test fun placeholdersMatchAcrossLanguagesAndQuantities() {
        val problems = mutableListOf<String>()
        for (en in files("values")) {
            val es = File(res, "values-es/${en.name}").takeIf { it.exists() } ?: continue
            val b = parse(es).associateBy { it.kind + ":" + it.name }
            for (e in parse(en)) {
                if (e.kind == "array") continue
                val ref = placeholders(e.texts["other"] ?: e.texts.getValue(""))
                val all = e.texts.values + (b[e.kind + ":" + e.name]?.texts?.values ?: emptyList())
                for (t in all) {
                    val p = placeholders(t)
                    if (p != ref) problems += "${en.name}:${e.name}: $p vs $ref in \"${t.take(60)}\""
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test fun plainStringsDoNotPutACountBeforeAWord() {
        // A count followed by a word, except units/abbreviations and "of"/"de"/"in"/"en" ("2 of 3", "5 h", "10 min").
        val countWord = Regex("""%(\d+\$)?d\s+(?!(?:h|min|mmHg|of|de|del|in|en)\b)\p{L}""")
        val offenders = (files("values") + files("values-es")).flatMap { f ->
            parse(f).filter { it.kind == "string" && countWord.containsMatchIn(it.texts.getValue("")) }.map { it.name }
        }.toSortedSet()
        val unexpected = offenders - allowedCountWord - pendingCountWord
        if (unexpected.isNotEmpty()) fail("Use <plurals> or \"label: %d\" for: $unexpected")
        val fixed = pendingCountWord - offenders
        if (fixed.isNotEmpty()) fail("Fixed: remove from pendingCountWord: $fixed")
    }
}

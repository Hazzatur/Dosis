package com.hazzatur.dosis.i18n

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The two string trees, read as plain XML: Android res (androidApp) and Compose resources (:ui). */
object StringTrees {
    /** Declared as jvmTest inputs in ui/build.gradle.kts. */
    val android: File = File(System.getProperty("dosis.androidRes") ?: "../androidApp/src/main/res")
    val compose: File = File(System.getProperty("dosis.composeRes") ?: "src/commonMain/composeResources")

    data class Entry(val kind: String, val name: String, val texts: Map<String, String>, val translatable: Boolean = true)

    fun parse(file: File): List<Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = mutableListOf<Entry>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val name = e.getAttribute("name")
            val translatable = e.getAttribute("translatable") != "false"
            when (e.tagName) {
                "string" -> out += Entry("string", name, mapOf("" to e.textContent), translatable)
                "plurals" -> {
                    val items = e.getElementsByTagName("item")
                    out += Entry("plurals", name, (0 until items.length).associate {
                        val it2 = items.item(it) as Element
                        it2.getAttribute("quantity") to it2.textContent
                    }, translatable)
                }
                "string-array" -> {
                    val items = e.getElementsByTagName("item")
                    out += Entry("array", name, (0 until items.length).associate { it.toString() to items.item(it).textContent }, translatable)
                }
            }
        }
        return out
    }

    fun files(root: File, dir: String): List<File> = File(root, dir)
        .listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty().sortedBy { it.name }

    /** kind:name -> entry, over all files of one language folder. */
    fun all(root: File, dir: String): Map<String, Entry> =
        files(root, dir).flatMap { parse(it) }.associateBy { it.kind + ":" + it.name }

    /**
     * The same text written for either tree: unpositioned %d/%s numbered in order (%d ≡ %1$d), \' ≡ ', \" ≡ ",
     * %% ≡ %. Used to accept a name living in both trees while A6 has not deleted the Android copy yet.
     */
    fun normalize(s: String): String {
        var n = 0
        val numbered = Regex("""%(\d+\$)?([ds%])""").replace(s) { m ->
            when {
                m.groupValues[2] == "%" -> "%"
                m.groupValues[1].isNotEmpty() -> m.value
                else -> { n++; "%$n$" + m.groupValues[2] }
            }
        }
        return numbered.replace("\\'", "'").replace("\\\"", "\"")
    }
}

package com.hazzatur.dosis.i18n

import com.hazzatur.dosis.i18n.StringTrees.all
import com.hazzatur.dosis.i18n.StringTrees.files
import com.hazzatur.dosis.i18n.StringTrees.normalize
import com.hazzatur.dosis.i18n.StringTrees.parse
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every rule of v0.4's androidApp StringResourcesTest, over BOTH string trees (Android res and :ui Compose
 * resources), plus the Compose-only grammar and the cross-tree name rule. Lint's MissingQuantity /
 * MissingTranslation / StringFormat do not see Compose resources: these tests are their only guard.
 */
class StringResourcesTest {
    private val trees = listOf("android" to StringTrees.android, "compose" to StringTrees.compose)

    /** Plain strings with a count + word that are fine on purpose. */
    private val allowedCountWord = setOf("report_more") // "…and %1$d more": no noun to agree with

    /** Known offenders still to be fixed; empty for v0.4. Add a name only with a plan to fix it. */
    private val pendingCountWord = setOf<String>()

    private val placeholder = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(\.\d+)?[sdfx]""")
    private fun placeholders(s: String) = placeholder.findAll(s.replace("%%", "")).map { m ->
        m.value.last() + (m.groupValues[1].ifEmpty { "?" })
    }.toSortedSet()

    @Test fun treesExist() {
        for ((tree, root) in trees) {
            assertTrue(files(root, "values").isNotEmpty(), "$tree: no strings in ${root.absolutePath}/values")
            assertTrue(files(root, "values-es").isNotEmpty(), "$tree: no strings in ${root.absolutePath}/values-es")
        }
    }

    @Test fun everySpanishPluralHasOneManyOther() {
        val bad = trees.flatMap { (tree, root) ->
            files(root, "values-es").flatMap { f -> parse(f).filter { it.kind == "plurals" && it.texts.keys != setOf("one", "many", "other") }.map { "$tree/${f.name}:${it.name} ${it.texts.keys}" } }
        }
        assertTrue(bad.isEmpty(), "es plurals need one/many/other: $bad")
    }

    @Test fun everyEnglishPluralHasOneOther() {
        val bad = trees.flatMap { (tree, root) ->
            files(root, "values").flatMap { f -> parse(f).filter { it.kind == "plurals" && it.texts.keys != setOf("one", "other") }.map { "$tree/${f.name}:${it.name} ${it.texts.keys}" } }
        }
        assertTrue(bad.isEmpty(), "en plurals need one/other: $bad")
    }

    @Test fun englishAndSpanishDeclareTheSameNames() {
        val problems = mutableListOf<String>()
        for ((tree, root) in trees) for (en in files(root, "values")) {
            val es = File(root, "values-es/${en.name}")
            if (!es.exists()) { problems += "$tree: missing values-es/${en.name}"; continue }
            val a = parse(en).filter { it.translatable }.associateBy { it.kind + ":" + it.name }
            val b = parse(es).associateBy { it.kind + ":" + it.name }
            (a.keys - b.keys).forEach { problems += "$tree/${en.name}: only in English: $it" }
            (b.keys - a.keys).forEach { problems += "$tree/${en.name}: only in Spanish: $it" }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test fun placeholdersMatchAcrossLanguagesAndQuantities() {
        val problems = mutableListOf<String>()
        for ((tree, root) in trees) for (en in files(root, "values")) {
            val es = File(root, "values-es/${en.name}").takeIf { it.exists() } ?: continue
            val b = parse(es).associateBy { it.kind + ":" + it.name }
            for (e in parse(en)) {
                if (e.kind == "array") continue
                val ref = placeholders(e.texts["other"] ?: e.texts.getValue(""))
                val all = e.texts.values + (b[e.kind + ":" + e.name]?.texts?.values ?: emptyList())
                for (t in all) {
                    val p = placeholders(t)
                    if (p != ref) problems += "$tree/${en.name}:${e.name}: $p vs $ref in \"${t.take(60)}\""
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test fun plainStringsDoNotPutACountBeforeAWord() {
        // A count followed by a word, except units/abbreviations and "of"/"de"/"in"/"en" ("2 of 3", "5 h", "10 min").
        val countWord = Regex("""%(\d+\$)?d\s+(?!(?:h|min|mmHg|of|de|del|in|en)\b)\p{L}""")
        val offenders = trees.flatMap { (_, root) ->
            (files(root, "values") + files(root, "values-es")).flatMap { f ->
                parse(f).filter { it.kind == "string" && countWord.containsMatchIn(it.texts.getValue("")) }.map { it.name }
            }
        }.toSortedSet()
        val unexpected = offenders - allowedCountWord - pendingCountWord
        if (unexpected.isNotEmpty()) fail("Use <plurals> or \"label: %d\" for: $unexpected")
        val fixed = pendingCountWord - offenders
        if (fixed.isNotEmpty()) fail("Fixed: remove from pendingCountWord: $fixed")
    }

    /** Compose resources replace only %N$s / %N$d and decode only \n, \t, \uXXXX, \\: anything else shows raw. */
    @Test fun composeTreeUsesOnlyPositionalPlaceholdersAndNoEscapes() {
        val problems = mutableListOf<String>()
        val percent = Regex("%")
        val okPlaceholder = Regex("""%\d+\$[ds]""")
        for (dir in listOf("values", "values-es")) for (f in files(StringTrees.compose, dir)) {
            val raw = f.readText()
            if (Regex("""<string[^>]*>\s*"""").containsMatchIn(raw)) problems += "$dir/${f.name}: quoted string"
            for (e in parse(f)) for ((q, t) in e.texts) {
                val where = "$dir/${f.name}:${e.name}${if (q.isEmpty()) "" else "[$q]"}"
                for (m in percent.findAll(t)) {
                    val rest = t.substring(m.range.first)
                    if (!okPlaceholder.matchesAt(t, m.range.first) && Regex("""%[0-9a-zA-Z%.]""").matchesAt(rest, 0)) {
                        problems += "$where: '${rest.take(5)}' is not %N\$s / %N\$d"
                    }
                }
                Regex("""\\(.)""").findAll(t).forEach { if (it.groupValues[1] != "n") problems += "$where: escape \\${it.groupValues[1]}" }
            }
            if (Regex("""<(b|i|u|xliff:g|font|a)\b""").containsMatchIn(raw)) problems += "$dir/${f.name}: markup"
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    /**
     * Compose resources merge every file of a folder: a name may be declared once per tree. A name in both trees is
     * fine only while the texts are the same after normalising (%d ≡ %1$d, \' ≡ '): A6 deletes the Android copies.
     */
    @Test fun namesAreUniquePerTreeAndSharedNamesMatch() {
        val problems = mutableListOf<String>()
        for ((tree, root) in trees) for (dir in listOf("values", "values-es")) {
            val seen = mutableMapOf<String, String>()
            for (f in files(root, dir)) for (e in parse(f)) {
                val prev = seen.put(e.name, f.name)
                if (prev != null) problems += "$tree/$dir: ${e.name} declared in $prev and ${f.name}"
            }
        }
        for (dir in listOf("values", "values-es")) {
            val a = all(StringTrees.android, dir).values.associateBy { it.name }
            val c = all(StringTrees.compose, dir).values.associateBy { it.name }
            for (name in a.keys intersect c.keys) {
                val x = a.getValue(name)
                val y = c.getValue(name)
                if (x.kind != y.kind) { problems += "$dir:$name is a ${x.kind} in android and a ${y.kind} in compose"; continue }
                if (x.texts.mapValues { normalize(it.value) } != y.texts.mapValues { normalize(it.value) }) {
                    problems += "$dir:$name differs between android and compose"
                }
            }
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test fun normalizeTreatsAndroidAndComposeFormsAlike() {
        kotlin.test.assertEquals(normalize("%1\$d of %2\$d"), normalize("%d of %d"))
        kotlin.test.assertEquals(normalize("didn't"), normalize("didn\\'t"))
        kotlin.test.assertEquals(normalize("say \"hi\""), normalize("say \\\"hi\\\""))
        kotlin.test.assertEquals("5%", normalize("5%%"))
    }
}

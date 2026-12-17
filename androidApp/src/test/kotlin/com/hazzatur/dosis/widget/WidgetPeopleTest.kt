package com.hazzatur.dosis.widget

import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.shared.summary.WidgetTake
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v0.7 widget (plan §5.3, DECIDED 2/6/8): the person's label first on every line (drawn apart, so never cut), Take only
 * for one person's slot, a mixed slot → "Open Dosis to log", "won't ring for anyone" when sync is on and nobody rings
 * here, Open carries EXTRA_FROM_REMINDER, and the §8 copy. Synthetic medicines and people only.
 */
class WidgetPeopleTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val at = now - 5 * min

    private fun item(name: String) = NextSlot.Item("m-$name", name, "10 mg", 1.0, "tablet", "m-$name@${at / 1000}")

    private val texts = object : WidgetLayout.Texts {
        override fun count(n: Int) = "$n medicines"
        override fun more(n: Int) = "+$n more"
        override fun item(item: NextSlot.Item) = "${item.name} ${item.strength}"
    }

    private fun data(
        groups: List<WidgetData.Group>,
        state: NextSlot.State = NextSlot.State.DUE_NOW,
        hideNames: Boolean = false,
        offer: WidgetTake.Offer? = null,
        takeOn: Boolean = true,
        nobody: Boolean = false,
        refusedAt: Long? = null,
    ): WidgetData {
        val items = groups.flatMap { it.items }
        val slot = NextSlot(state, if (items.isEmpty() && state == NextSlot.State.NONE) null else at, items, 0)
        return WidgetData(slot, hideNames, now, takeOn, offer, refusedAtMs = refusedAt, groups = groups, nobody = nobody)
    }

    private val uno = WidgetData.Group("Uno", listOf(item("Placebina"), item("Testamol")))
    private val dos = WidgetData.Group("Dos", listOf(item("Testamol")))
    private val nino = WidgetData.Group("Niño", listOf(item("Placebina")))
    private val ghost = WidgetData.Group("?", listOf(item("Ignota")))

    private fun offerFor(g: WidgetData.Group) = WidgetTake.Offer(at, g.items.map { it.doseId }.sorted(), now + 60 * min)

    @Test fun onePersonTakeShowsWithTheirLabel() {
        val d = data(listOf(uno), offer = offerFor(uno))
        val take = assertNotNull(WidgetLayout.pick(250f, 110f, d).take)
        assertEquals(offerFor(uno).ids, take.ids)
        val lines = assertNotNull(WidgetLayout.takeLines(d, "8:00 · ", texts))
        assertEquals(WidgetLayout.Line("Uno", "8:00 · 2 medicines", secondary = true), lines.first)
        assertEquals(listOf("Placebina 10 mg", "Testamol 10 mg"), lines.below.map { it.text })
        assertTrue(lines.below.all { it.label == "Uno" })
        // Names hidden: only the count line, still labelled.
        assertEquals(emptyList(), WidgetLayout.takeLines(d.copy(hideNames = true), "8:00 · ", texts)!!.below)
    }

    @Test fun aMixedSlotHasNoTakeAndSaysOpenDosisToLog() {
        val d = data(listOf(uno, dos)) // WidgetScope.offer gives null for a mixed slot
        val m = WidgetLayout.pick(250f, 110f, d)
        assertNull(m.take)
        assertEquals(WidgetLayout.Header.OPEN_TO_LOG, m.header)
        // Even if an offer slipped through, two people never get a Take button.
        assertNull(WidgetLayout.pick(250f, 110f, d.copy(offer = offerFor(uno))).take)
        assertNull(WidgetLayout.takeLines(d, "8:00 · ", texts))
        // Take switch off: v0.6 look (app name), still no Take.
        assertEquals(WidgetLayout.Header.APP_NAME, WidgetLayout.pick(250f, 110f, d.copy(takeButtonOn = false)).header)
    }

    @Test fun ringingForNobodyShowsNoTakeAndNoDoses() {
        val d = data(emptyList(), state = NextSlot.State.NONE, nobody = true, offer = offerFor(uno))
        val m = WidgetLayout.pick(250f, 110f, d)
        assertNull(m.take)
        assertEquals(WidgetLayout.Header.APP_NAME, m.header)
        assertNull(WidgetLayout.pick(110f, 40f, d).take)
        // A tap that was just refused still says so.
        assertEquals(WidgetLayout.Header.REFUSED, WidgetLayout.pick(250f, 110f, d.copy(refusedAtMs = now - min)).header)
    }

    @Test fun theLabelComesFirstOnEveryLine() {
        val combos = listOf(listOf(uno), listOf(uno, dos), listOf(uno, dos, nino), listOf(uno, dos, nino, ghost))
        for (groups in combos) for (hide in listOf(false, true)) for (state in listOf(NextSlot.State.DUE_NOW, NextSlot.State.UPCOMING)) {
            val d = data(groups, state = state, hideNames = hide)
            val prefix = if (state == NextSlot.State.DUE_NOW) "8:00 · " else ""
            val lines = WidgetLayout.largeLines(d, prefix, texts) + listOfNotNull(WidgetLayout.smallLine(d, prefix, texts))
            assertTrue(lines.isNotEmpty())
            val labels = groups.map { it.label }.toSet()
            for (line in lines) {
                val parts = line.label.split(", ")
                assertTrue(parts.isNotEmpty() && parts.all { it in labels }, "every line starts with whose it is: $line")
                assertFalse(groups.flatMap { it.items }.any { line.label.contains(it.name) }, "no medicine name in the label part")
            }
            assertTrue(lines.size <= 1 + WidgetLayout.MAX_LINES + 1, "fits the large bucket like v0.6: $lines")
            if (hide) assertFalse(lines.any { l -> groups.flatMap { it.items }.any { l.text.contains(it.name) } }, "names hidden")
        }
    }

    @Test fun onePersonLinesAreV06LinesAfterTheLabel() {
        val d = data(listOf(uno))
        assertEquals(
            listOf(
                WidgetLayout.Line("Uno", "8:00 · 2 medicines", secondary = true),
                WidgetLayout.Line("Uno", "Placebina 10 mg"),
                WidgetLayout.Line("Uno", "Testamol 10 mg"),
            ),
            WidgetLayout.largeLines(d, "8:00 · ", texts),
        )
        assertEquals(WidgetLayout.Line("Uno", "8:00 · Placebina, Testamol"), WidgetLayout.smallLine(d, "8:00 · ", texts))
        assertEquals(WidgetLayout.Line("Uno", "8:00 · 2 medicines"), WidgetLayout.smallLine(d.copy(hideNames = true), "8:00 · ", texts))
        assertEquals(listOf(WidgetLayout.Line("Uno", "2 medicines")), WidgetLayout.largeLines(data(listOf(uno), NextSlot.State.UPCOMING, hideNames = true), "", texts))
    }

    @Test fun severalPeopleSplitTheirLinesAndTheRestSaysWhose() {
        val d = data(listOf(uno, dos, nino))
        val lines = WidgetLayout.largeLines(d, "8:00 · ", texts)
        assertEquals(WidgetLayout.Line("Uno, Dos, Niño", "8:00 · 4 medicines", secondary = true), lines.first())
        assertEquals(listOf("Uno", "Uno", "Dos, Niño"), lines.drop(1).map { it.label })
        assertEquals("+2 more", lines.last().text)
        // Small: all labels, then how many (several people's names on one line couldn't say whose they are).
        assertEquals(WidgetLayout.Line("Uno, Dos, Niño", "8:00 · 4 medicines"), WidgetLayout.smallLine(d, "8:00 · ", texts))
        // Names hidden: one count line per person.
        assertEquals(
            listOf(WidgetLayout.Line("Uno", "8:00 · 2 medicines"), WidgetLayout.Line("Dos", "8:00 · 1 medicines"), WidgetLayout.Line("Niño", "8:00 · 1 medicines")),
            WidgetLayout.largeLines(d.copy(hideNames = true), "8:00 · ", texts),
        )
    }

    // v0.8: Uno's dose has been due since 8:00 and Dos's since 8:23; no line may say Dos's dose is from 8:00.
    @Test fun peopleDueAtDifferentTimesEachGetTheirOwnTime() {
        val d = data(listOf(uno.copy(atMs = at), dos.copy(atMs = at + 23 * min)))
        val own = { g: WidgetData.Group -> if (g.atMs == at) "8:00 · " else "8:23 · " }
        assertEquals(
            listOf(WidgetLayout.Line("Uno", "8:00 · 2 medicines"), WidgetLayout.Line("Dos", "8:23 · 1 medicines")),
            WidgetLayout.largeLines(d.copy(hideNames = true), "8:00 · ", texts, own),
        )
        // Lines naming both people leave the time out.
        assertEquals(WidgetLayout.Line("Uno, Dos", "3 medicines", secondary = true), WidgetLayout.largeLines(d, "8:00 · ", texts, own).first())
        assertEquals(WidgetLayout.Line("Uno, Dos", "3 medicines"), WidgetLayout.smallLine(d, "8:00 · ", texts))
        // Same time for both: unchanged.
        val same = data(listOf(uno.copy(atMs = at), dos.copy(atMs = at)))
        assertEquals(WidgetLayout.Line("Uno, Dos", "8:00 · 3 medicines"), WidgetLayout.smallLine(same, "8:00 · ", texts))
        // Upcoming (no prefix): no time anywhere.
        val upcoming = data(listOf(uno.copy(atMs = at), dos.copy(atMs = at + 23 * min)), NextSlot.State.UPCOMING, hideNames = true)
        assertEquals(listOf("2 medicines", "1 medicines"), WidgetLayout.largeLines(upcoming, "", texts, own).map { it.text })
    }

    @Test fun openCarriesFromReminder() {
        assertEquals("com.hazzatur.dosis.FROM_REMINDER", MainActivity.EXTRA_FROM_REMINDER)
        assertEquals(MainActivity.EXTRA_FROM_REMINDER, OpenParams.FROM_REMINDER.name)
        assertEquals(true, OpenParams.of()[OpenParams.FROM_REMINDER])
    }

    @Test fun copyIsThePlansExactText() {
        val en = mapOf(
            "widget_description" to "The next medicines at a glance. Tap it to open Dosis.",
            "widget_settings_desc" to "Shows the next doses for the people this device rings for. Tap it to open Dosis.",
            "widget_take_hint_on" to "On: one tap logs the medicines due now as taken. The button shows only when one person's group is due and nothing needs checking (a dose not logged, or the next dose close). Otherwise, open Dosis. To undo, open Dosis.",
            "widget_ring_nobody" to "This device won't ring for anyone.",
            "widget_person_numbered" to "Person %1\$d",
        )
        val es = mapOf(
            "widget_description" to "Las próximas medicinas de un vistazo. Tócalo para abrir Dosis.",
            "widget_settings_desc" to "Muestra las próximas dosis de las personas para las que suena este dispositivo. Tócalo para abrir Dosis.",
            "widget_take_hint_on" to "Activado: con un toque registras como tomadas las medicinas que tocan ahora. El botón solo aparece cuando es hora de un solo grupo de una sola persona y no hay nada que revisar (una dosis sin registrar o la siguiente dosis cerca). Si no, abre Dosis. Para deshacer, abre Dosis.",
            "widget_ring_nobody" to "Este dispositivo no sonará para nadie.",
            "widget_person_numbered" to "Persona %1\$d",
        )
        for ((dir, want) in listOf("values" to en, "values-es" to es)) {
            val have = strings(dir)
            for ((k, v) in want) assertEquals(v, have[k], "$dir/$k")
        }
    }

    @Test fun widgetAndSummaryNeverReadTheViewFilter() {
        val roots = listOf("", "androidApp/").map { File(it + "src/main/kotlin/com/hazzatur/dosis/widget") } +
            listOf("../", "").map { File(it + "shared/src/commonMain/kotlin/com/hazzatur/dosis/shared/summary") }
        val files = roots.filter { it.isDirectory }.flatMap { r -> r.walk().filter { it.extension == "kt" }.toList() }
        assertTrue(files.size >= 10, "sources found")
        files.forEach { assertFalse(it.readText().contains("ViewFilter") || it.readText().contains("viewFilter"), "${it.name} reads the view filter") }
    }

    private fun strings(dir: String): Map<String, String> {
        val res = listOf(File("src/main/res"), File("androidApp/src/main/res")).first { it.isDirectory }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings_widget.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate { i ->
            (nodes.item(i) as Element).let { it.getAttribute("name") to it.textContent.replace("\\'", "'") }
        }
    }
}

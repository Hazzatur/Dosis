package com.hazzatur.dosis.widget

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
 * The widget's layout decisions (glance-appwidget-testing needs Robolectric, which this module doesn't have, so the
 * Glance code only draws what [WidgetLayout] decides). Synthetic medicines only.
 */
class WidgetLayoutTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val names = listOf("Testamol", "Placebina")

    private fun slot(state: NextSlot.State = NextSlot.State.DUE_NOW, attention: Int = 0) = NextSlot(
        state = state,
        atMs = now - 5 * min,
        items = names.mapIndexed { i, n -> NextSlot.Item("m$i", n, "10 mg", 1.0, "tablet", "m$i@${(now - 5 * min) / 1000}") },
        needsAttentionCount = attention,
    )

    private val offer = WidgetTake.Offer(now - 5 * min, slot().items.map { it.doseId }.sorted(), now + 60 * min)

    private fun data(
        offer: WidgetTake.Offer? = this.offer,
        takeOn: Boolean = true,
        slot: NextSlot? = slot(),
        hideNames: Boolean = false,
        loggedAt: Long? = null,
        refusedAt: Long? = null,
        groups: List<WidgetData.Group>? = null,
        nobody: Boolean = false,
    ) = WidgetData(
        slot, hideNames, now, takeOn, offer, loggedAt, refusedAt,
        groups = groups ?: slot?.let { listOf(WidgetData.Group("Uno", it.items)) }.orEmpty(),
        nobody = nobody,
    )

    @Test fun largeBucketShowsTakeInTheTitleRowWithoutTheAppName() {
        val m = WidgetLayout.pick(250f, 110f, data())
        assertTrue(m.large)
        val take = assertNotNull(m.take)
        assertNull(m.header) // the app-name line is hidden while Take shows
        assertEquals(offer.plannedAt, take.plannedAt)
        assertEquals(offer.ids, take.ids)
        assertEquals(2, take.count)
        assertTrue(take.all)
        // Bigger than the bucket is still the large layout.
        assertNotNull(WidgetLayout.pick(320f, 220f, data()).take)
    }

    @Test fun takeDescriptionHasCountAndTimeButNoNames() {
        val take = assertNotNull(WidgetLayout.pick(250f, 110f, data()).take)
        val args = WidgetLayout.takeDescriptionArgs(take, "8:00", "Uno")
        for (dir in listOf("values", "values-es")) {
            for ((quantity, text) in plural(dir, "widget_take_desc_person")) {
                val described = String.format(text, *args)
                assertTrue(described.startsWith("Uno · "), "$dir/$quantity: the person's label comes first: $described")
                assertTrue(described.contains("2") && described.contains("8:00"), "$dir/$quantity: $described")
                names.forEach { assertFalse(described.contains(it), "$dir/$quantity names a medicine") }
            }
        }
        // One medicine: "Take", not "Take all".
        val one = WidgetLayout.Take(offer.plannedAt, offer.ids.take(1))
        assertFalse(one.all)
        assertEquals(1, WidgetLayout.takeDescriptionArgs(one, "8:00", "Uno")[0])
    }

    @Test fun smallBucketIsAlwaysReadOnly() {
        val m = WidgetLayout.pick(110f, 40f, data(refusedAt = now - min, loggedAt = now - min))
        assertFalse(m.large)
        assertNull(m.take)
        assertNull(m.header)
        // Wide but short (4×1) is small too: no 48 dp target fits.
        assertNull(WidgetLayout.pick(250f, 56f, data()).take)
    }

    @Test fun takeOffLooksLikeV05() {
        val m = WidgetLayout.pick(250f, 110f, data(offer = null, takeOn = false))
        assertNull(m.take)
        assertEquals(WidgetLayout.Header.APP_NAME, m.header)
    }

    @Test fun takeOnButNotOfferedSaysOpenDosisToLog() {
        assertEquals(WidgetLayout.Header.OPEN_TO_LOG, WidgetLayout.pick(250f, 110f, data(offer = null, slot = slot(attention = 1))).header)
        // Nothing due: plain header.
        assertEquals(WidgetLayout.Header.APP_NAME, WidgetLayout.pick(250f, 110f, data(offer = null, slot = slot(NextSlot.State.UPCOMING))).header)
        assertEquals(WidgetLayout.Header.APP_NAME, WidgetLayout.pick(250f, 110f, data(offer = null, slot = null)).header)
    }

    @Test fun refusedTapSaysNotLoggedForTenMinutesUnlessTakeShows() {
        assertEquals(WidgetLayout.Header.REFUSED, WidgetLayout.pick(250f, 110f, data(offer = null, refusedAt = now - min)).header)
        assertEquals(WidgetLayout.Header.REFUSED, WidgetLayout.pick(250f, 110f, data(offer = null, refusedAt = now - min, loggedAt = now - min)).header)
        assertEquals(WidgetLayout.Header.APP_NAME, WidgetLayout.pick(250f, 110f, data(offer = null, takeOn = false, refusedAt = now - 10 * min)).header)
        // A fresh Take offer wins.
        assertNotNull(WidgetLayout.pick(250f, 110f, data(refusedAt = now - min)).take)
    }

    @Test fun loggedAtShowsFor30MinutesAndExpiresOnANegativeAge() {
        fun header(loggedAt: Long) = WidgetLayout.pick(250f, 110f, data(offer = null, slot = slot(NextSlot.State.UPCOMING), loggedAt = loggedAt)).header
        assertEquals(WidgetLayout.Header.LOGGED_AT, header(now))
        assertEquals(WidgetLayout.Header.LOGGED_AT, header(now - 29 * min))
        assertEquals(WidgetLayout.Header.APP_NAME, header(now - 30 * min))
        assertEquals(WidgetLayout.Header.APP_NAME, header(now + 1)) // clock went back
        // A due Take wins over "Logged at".
        assertNotNull(WidgetLayout.pick(250f, 110f, data(loggedAt = now - min)).take)
    }

    @Test fun nextRefreshIsTheEarliestExpiry() {
        assertEquals(offer.validUntil, WidgetLayout.nextRefreshAt(data()))
        assertEquals(now - min + WidgetLayout.REFUSED_SHOW_MS, WidgetLayout.nextRefreshAt(data(refusedAt = now - min)))
        assertEquals(now - 5 * min + WidgetLayout.LOGGED_SHOW_MS, WidgetLayout.nextRefreshAt(data(offer = null, loggedAt = now - 5 * min)))
        assertNull(WidgetLayout.nextRefreshAt(data(offer = null)))
        assertNull(WidgetLayout.nextRefreshAt(data(offer = null, loggedAt = now - 31 * min)))
    }

    @Test fun callbackNameAndParameterKeysAreFrozen() {
        // Launchers keep old RemoteViews that call the callback by name: never change these (redteam L4).
        assertEquals("com.hazzatur.dosis.widget.TakeCallback", TakeCallback::class.java.canonicalName)
        assertEquals("dosis.take.plannedAt", TakeParams.PLANNED_AT.name)
        assertEquals("dosis.take.ids", TakeParams.IDS.name)
        val ids = listOf("b@1", "a@1")
        assertEquals(ids.sorted(), TakeParams.splitIds(TakeParams.joinIds(ids)))
        val p = TakeParams.of(42L, ids)
        assertEquals(42L, p[TakeParams.PLANNED_AT])
        assertEquals("a@1\nb@1", p[TakeParams.IDS])
        assertTrue(java.lang.reflect.Modifier.isPublic(TakeCallback::class.java.modifiers))
        assertNotNull(TakeCallback::class.java.getConstructor())
    }

    private fun plural(dir: String, name: String): Map<String, String> {
        val res = listOf(File("src/main/res"), File("androidApp/src/main/res")).first { it.isDirectory }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings_widget.xml"))
        val nodes = doc.getElementsByTagName("plurals")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            if (e.getAttribute("name") != name) continue
            val items = e.getElementsByTagName("item")
            return (0 until items.length).associate { (items.item(it) as Element).let { el -> el.getAttribute("quantity") to el.textContent } }
        }
        error("no plurals $name in $dir")
    }
}

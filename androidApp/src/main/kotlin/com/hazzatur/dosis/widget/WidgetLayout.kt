package com.hazzatur.dosis.widget

import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.shared.summary.NextSlot

/**
 * Pure layout decisions for [DosisWidget] (unit-tested; no Android classes). The Glance code only draws what this
 * returns.
 *
 * Sizes are Glance's `SizeMode.Responsive` buckets: `LocalSize` is the bucket (110×40 or 250×110), not the real size.
 * - SMALL (2×1): read-only, always. No button: a 40 dp row can't hold a 48 dp target.
 * - LARGE (≥ 4×2): Take sits at the end of the title row (title weight 1f) and the app-name line is hidden while it
 *   shows; otherwise that first line is a status line (refused tap / "Open Dosis to log" / "Logged at") or the app name.
 *
 * v0.7 (plan §5.3, DECIDED 2/6/8): every line about doses is a [Line] whose person label comes first and is drawn
 * apart from the rest, so the label is never ellipsized (labels are ≤ 12 characters); only the medicine text may be.
 * Take shows only for a single person's slot; [WidgetData.nobody] shows "This device won't ring for anyone." instead.
 */
internal object WidgetLayout {
    const val LARGE_MIN_WIDTH_DP = 250f
    const val LARGE_MIN_HEIGHT_DP = 110f

    /** "Logged at 8:02" shows while 0 ≤ age < 30 min (a negative age — the clock went back — counts as expired). */
    const val LOGGED_SHOW_MS: Long = 30 * 60_000L

    /** "Not logged. Open Dosis." shows for 10 min after a refused tap (or until a Take shows again). */
    const val REFUSED_SHOW_MS: Long = 10 * 60_000L

    /** The first line of the large layout. */
    enum class Header { APP_NAME, REFUSED, OPEN_TO_LOG, LOGGED_AT }

    /** The Take button: what the callback gets back (slot + sorted ids) and what the label/description need. No names. */
    data class Take(val plannedAt: Long, val ids: List<String>) {
        val count: Int get() = ids.size
        /** true → "Take all" / "Tomé todas"; false → "Take" / "Tomar". */
        val all: Boolean get() = count > 1
    }

    /** [header] null = no first line (small size, or the Take row replaces it). */
    data class Model(val large: Boolean, val take: Take?, val header: Header?)

    /**
     * One line about doses: [label] (one person's label, or several joined by ", ") is drawn first and never cut;
     * [text] follows (" · " in between) and may be ellipsized. [secondary] = a summary line ("8:00 · 2 medicines",
     * "+2 more"), drawn in the muted colour as in v0.6.
     */
    data class Line(val label: String, val text: String, val secondary: Boolean = false)

    /** Localized pieces the lines are built from (the Glance code passes resources; tests pass plain text). */
    interface Texts {
        /** "2 medicines" */
        fun count(n: Int): String
        /** "+2 more" */
        fun more(n: Int): String
        /** "Testamol 75 mg · 1 tablet" */
        fun item(item: NextSlot.Item): String
    }

    /**
     * Name lines under the large layout's title (v0.6: 3), and under the Take row (v0.6: 2: 10 + 48 + 2 × 19 + 10 dp
     * fits the 110 dp bucket, v0.6 advice-android W1).
     */
    const val MAX_LINES = 3
    const val MAX_TAKE_LINES = 2

    /** "Uno, Dos": every label of [groups], in order. */
    fun labels(groups: List<WidgetData.Group>): String = groups.joinToString(", ") { it.label }

    /**
     * v0.8: whether one "8:00 · " can stand for every person of the slot: false when their due times differ, so a line
     * naming several people never gives them a time that is right for only one of them.
     */
    fun sameTime(groups: List<WidgetData.Group>): Boolean = groups.mapNotNull { it.atMs }.distinct().size <= 1

    fun isLarge(widthDp: Float, heightDp: Float): Boolean = widthDp >= LARGE_MIN_WIDTH_DP && heightDp >= LARGE_MIN_HEIGHT_DP

    fun loggedVisible(atMs: Long, nowMs: Long): Boolean = nowMs - atMs in 0 until LOGGED_SHOW_MS
    fun refusedVisible(atMs: Long, nowMs: Long): Boolean = nowMs - atMs in 0 until REFUSED_SHOW_MS

    fun pick(widthDp: Float, heightDp: Float, d: WidgetData): Model {
        if (!isLarge(widthDp, heightDp)) return Model(large = false, take = null, header = null)
        val offer = d.offer
        // Take needs one person (their label goes on the button's row and description); never when ringing for nobody.
        if (offer != null && !d.nobody && d.groups.size == 1) {
            return Model(large = true, take = Take(offer.plannedAt, offer.ids), header = null)
        }
        val header = when {
            d.refusedAtMs != null && refusedVisible(d.refusedAtMs, d.nowMs) -> Header.REFUSED
            d.nobody -> Header.APP_NAME
            // Also a slot with two people's doses: no Take, log in the app (one tap never logs two people).
            d.takeButtonOn && d.slot?.state == NextSlot.State.DUE_NOW -> Header.OPEN_TO_LOG
            d.loggedAtMs != null && loggedVisible(d.loggedAtMs, d.nowMs) -> Header.LOGGED_AT
            else -> Header.APP_NAME
        }
        return Model(large = true, take = null, header = header)
    }

    /**
     * Format arguments of `R.plurals.widget_take_desc_person` ("%3$s · Take all: %1$d medicines due at %2$s"): a count,
     * a time and the person's label. Never medicine names.
     */
    fun takeDescriptionArgs(take: Take, time: String, label: String): Array<Any> = arrayOf(take.count, time, label)

    /**
     * The line under the title in the small (2×1) layout, or null when the slot has no items. [prefix] = "8:00 · " when
     * due now, else "". One person: v0.6's line (names, or how many) after the label; 2+ people: every label, then how
     * many (names of several people on one short line can't say whose they are).
     */
    fun smallLine(d: WidgetData, prefix: String, t: Texts): Line? {
        val slot = d.slot ?: return null
        if (slot.items.isEmpty() || d.groups.isEmpty()) return null
        val text = if (d.hideNames || d.groups.size > 1) t.count(slot.items.size) else slot.items.joinToString(", ") { it.name }
        return Line(labels(d.groups), (if (sameTime(d.groups)) prefix else "") + text)
    }

    /**
     * The lines under the title in the large layout without Take (v0.6 + labels):
     * - names hidden: one "label · [8:00 · ]N medicines" line per person, with that person's own time from
     *   [groupPrefix] (all labels on one line if they don't fit);
     * - names shown: when due now, "labels · 8:00 · N medicines"; then up to [MAX_LINES] "label · medicine" lines in
     *   person order, then "labels · +N more" for the rest.
     * A line naming several people whose due times differ ([sameTime] false) leaves the time out.
     */
    fun largeLines(d: WidgetData, prefix: String, t: Texts, groupPrefix: (WidgetData.Group) -> String = { prefix }): List<Line> {
        val slot = d.slot ?: return emptyList()
        if (slot.items.isEmpty() || d.groups.isEmpty()) return emptyList()
        val shared = if (sameTime(d.groups)) prefix else ""
        if (d.hideNames) {
            return if (d.groups.size <= MAX_LINES) d.groups.map { Line(it.label, (if (shared.isEmpty() && prefix.isNotEmpty()) groupPrefix(it) else prefix) + t.count(it.items.size)) }
            else listOf(Line(labels(d.groups), shared + t.count(slot.items.size)))
        }
        val lines = mutableListOf<Line>()
        if (prefix.isNotEmpty()) lines += Line(labels(d.groups), shared + t.count(slot.items.size), secondary = true)
        lines += itemLines(d.groups, MAX_LINES, t)
        return lines
    }

    /**
     * The Take state (one person): [first] = "label · 8:00 · N medicines" next to the button; [below] = up to
     * [MAX_TAKE_LINES] "label · medicine" lines (names shown only), 3+ medicines → one name + "label · +N more".
     */
    data class TakeLines(val first: Line, val below: List<Line>)

    fun takeLines(d: WidgetData, prefix: String, t: Texts): TakeLines? {
        val slot = d.slot ?: return null
        val group = d.groups.singleOrNull() ?: return null
        val first = Line(group.label, prefix + t.count(slot.items.size), secondary = true)
        return TakeLines(first, if (d.hideNames) emptyList() else itemLines(d.groups, MAX_TAKE_LINES, t))
    }

    /** At most [max] lines: every item when they fit, else [max] − 1 items and a "+N more" line labelled with whose they are. */
    private fun itemLines(groups: List<WidgetData.Group>, max: Int, t: Texts): List<Line> {
        val all = groups.flatMap { g -> g.items.map { g.label to it } }
        if (all.size <= max) return all.map { (label, item) -> Line(label, t.item(item)) }
        val shown = all.take(max - 1)
        val restLabels = all.drop(max - 1).map { it.first }.distinct().joinToString(", ")
        return shown.map { (label, item) -> Line(label, t.item(item)) } + Line(restLabels, t.more(all.size - shown.size), secondary = true)
    }

    /** The earliest moment the widget must redraw by itself (offer expiry, status lines ending); null = none. */
    fun nextRefreshAt(d: WidgetData): Long? = listOfNotNull(
        d.offer?.validUntil,
        d.loggedAtMs?.plus(LOGGED_SHOW_MS),
        d.refusedAtMs?.plus(REFUSED_SHOW_MS),
    ).filter { it > d.nowMs }.minOrNull()
}

/**
 * The parameters of the widget's "open the app" action: [MainActivity] gets the boolean extra
 * [MainActivity.EXTRA_FROM_REMINDER] (Glance puts action parameters into the intent's extras by key name), so a view
 * filter never hides the dose the widget showed (plan §6).
 */
internal object OpenParams {
    val FROM_REMINDER = ActionParameters.Key<Boolean>(MainActivity.EXTRA_FROM_REMINDER)

    fun of(): ActionParameters = actionParametersOf(FROM_REMINDER to true)
}

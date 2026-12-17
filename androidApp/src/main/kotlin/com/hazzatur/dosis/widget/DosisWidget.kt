package com.hazzatur.dosis.widget

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.components.FilledButton
import androidx.glance.layout.Row
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProviders
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hazzatur.dosis.MainActivity
import com.hazzatur.dosis.R
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.shared.summary.NextSlot
import com.hazzatur.dosis.ui.common.amountText
import com.hazzatur.dosis.ui.common.formatTime
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import kotlinx.datetime.TimeZone
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle as DayStyle

/**
 * Home-screen widget: the next slot (or "Due now"), its medicines (only how many by default) and how many earlier
 * doses still need logging. Tapping anywhere opens the app.
 *
 * Optional Take button (v0.6, off by default, large size only): shown only when [WidgetData.offer] says the plain
 * case holds (see `WidgetTake.offer`). Phones that throttle widget updates (HyperOS) can show a stale button, so the
 * tap ([TakeCallback]) re-reads everything and writes only the exact rendered slot; a refused tap says
 * "Not logged. Open Dosis.". There is no Undo on the widget: undo is in Today.
 *
 * v0.7 (plan §5.3, DECIDED 2/6/8): only the people this device rings for; every dose line starts with the person's
 * label (never ellipsized); Take only for one person's slot (a mixed slot says "Open Dosis to log"); with sync on and
 * nobody ringing here it says "This device won't ring for anyone.". Opening carries `EXTRA_FROM_REMINDER`.
 */
class DosisWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = WidgetData.load(context)
        provideContent {
            val data by remember { WidgetData.updates(context) }.collectAsState(initial)
            // v0.8: tells a waiting REFRESH (WidgetRefreshAlarm) that data read after it asked is now drawn.
            SideEffect { WidgetRedraw.drawn(data.nowMs) }
            GlanceTheme(colors = if (Build.VERSION.SDK_INT >= 31) GlanceTheme.colors else FallbackColors) {
                WidgetContent(data)
            }
        }
    }

    companion object {
        /** 2×1 */
        val SMALL = DpSize(110.dp, 40.dp)
        /** 4×2 */
        val LARGE = DpSize(250.dp, 110.dp)

        /** Before Android 12 there are no wallpaper colors: use the app's default teal scheme (light and dark). */
        private val FallbackColors: ColorProviders by lazy {
            val seed = Color(AppSettings.DEFAULT_ACCENT.toInt())
            ColorProviders(
                light = dynamicColorScheme(seedColor = seed, isDark = false, isAmoled = false, style = PaletteStyle.TonalSpot),
                dark = dynamicColorScheme(seedColor = seed, isDark = true, isAmoled = false, style = PaletteStyle.TonalSpot),
            )
        }

        @Composable
        private fun WidgetContent(d: WidgetData) {
            val context = LocalContext.current
            val size = LocalSize.current
            val model = WidgetLayout.pick(size.width.value, size.height.value, d)
            val large = model.large
            val take = model.take
            val colors = GlanceTheme.colors
            val slot = d.slot
            val texts = ResTexts(context)

            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .appWidgetBackground()
                    .cornerRadius(16.dp)
                    .background(colors.widgetBackground)
                    .padding(horizontal = 14.dp, vertical = if (take != null) 10.dp else if (large) 12.dp else 6.dp)
                    // Opening from the widget resets the view filter to Everyone (plan §6).
                    .clickable(actionStartActivity<MainActivity>(OpenParams.of())),
                verticalAlignment = if (large) Alignment.Top else Alignment.CenterVertically,
            ) {
                when (model.header) {
                    null -> Unit
                    WidgetLayout.Header.APP_NAME -> HeaderLine(context.getString(R.string.app_name), small(colors.onSurfaceVariant))
                    WidgetLayout.Header.REFUSED -> HeaderLine(context.getString(R.string.widget_take_refused), small(colors.error))
                    WidgetLayout.Header.OPEN_TO_LOG -> HeaderLine(context.getString(R.string.widget_open_to_log), small(colors.onSurfaceVariant))
                    WidgetLayout.Header.LOGGED_AT -> HeaderLine(
                        context.getString(R.string.widget_logged_at, formatTime(context, d.loggedAtMs ?: d.nowMs)),
                        small(colors.primary),
                    )
                }
                val title = when (slot?.state) {
                    null -> context.getString(R.string.widget_open)
                    NextSlot.State.NONE -> context.getString(R.string.widget_nothing)
                    NextSlot.State.DUE_NOW -> context.getString(R.string.widget_due_now)
                    NextSlot.State.UPCOMING -> context.getString(R.string.widget_next, whenText(context, slot.atMs!!, d.nowMs))
                }
                val titleStyle = TextStyle(
                    color = if (slot?.state == NextSlot.State.DUE_NOW) colors.primary else colors.onSurface,
                    fontSize = if (large) 20.sp else 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                val takeLines = if (take != null) WidgetLayout.takeLines(d, takePrefix(context, d, take), texts) else null

                if (d.nobody) {
                    // DECIDED 8 + redteam H8: never look fine while this device rings for nobody. Tap = open Dosis.
                    Text(
                        context.getString(R.string.widget_ring_nobody),
                        style = TextStyle(color = colors.error, fontSize = if (large) 16.sp else 12.sp, fontWeight = FontWeight.Bold),
                        maxLines = 2,
                    )
                    if (large) {
                        Spacer(GlanceModifier.height(4.dp))
                        Text(context.getString(R.string.widget_open), style = body(colors.primary, true), maxLines = 1)
                    }
                } else if (take != null && takeLines != null) {
                    // Take state (large, one person): Row { title + "Uno · 8:00 · 2 medicines" | Take }, then ≤ 2 name lines.
                    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = GlanceModifier.defaultWeight()) {
                            Text(title, style = titleStyle, maxLines = 1)
                            LabelLine(takeLines.first, colors, true)
                        }
                        Spacer(GlanceModifier.width(8.dp))
                        TakeButton(context, take, takeLines.first.label)
                    }
                    takeLines.below.forEach { LabelLine(it, colors, true) }
                } else {
                    Text(title, style = titleStyle, maxLines = 1)
                    // Due now: say since when, so a slot from hours ago is not mistaken for a new one.
                    val dueNow = slot?.state == NextSlot.State.DUE_NOW
                    fun since(atMs: Long) = whenText(context, atMs, d.nowMs).replaceFirstChar { it.titlecase() } + " · "
                    val prefix = if (dueNow) since(slot!!.atMs!!) else ""
                    if (large) {
                        // v0.8: each person's line gets their own time when the people of a due-now slot differ.
                        val groupPrefix = { g: WidgetData.Group -> if (dueNow && g.atMs != null) since(g.atMs) else prefix }
                        WidgetLayout.largeLines(d, prefix, texts, groupPrefix).forEach { LabelLine(it, colors, true) }
                    } else {
                        WidgetLayout.smallLine(d, prefix, texts)?.let { LabelLine(it, colors, false) }
                    }

                    if (slot != null && slot.needsAttentionCount > 0) {
                        if (large) Spacer(GlanceModifier.height(4.dp))
                        Text(
                            context.resources.getQuantityString(R.plurals.widget_not_logged, slot.needsAttentionCount, slot.needsAttentionCount),
                            style = TextStyle(color = colors.error, fontSize = if (large) 14.sp else 12.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        /** "8:00 · " (or "Yesterday 8:00 · ") for the Take row: the slot's time, always. */
        private fun takePrefix(context: Context, d: WidgetData, take: WidgetLayout.Take): String =
            whenText(context, d.slot?.atMs ?: take.plannedAt, d.nowMs).replaceFirstChar { it.titlecase() } + " · "

        @Composable
        private fun HeaderLine(text: String, style: TextStyle) {
            Text(text, style = style, maxLines = 1)
            Spacer(GlanceModifier.height(2.dp))
        }

        /**
         * "Uno · Testamol 75 mg · 1 tablet": the label is its own unweighted Text, measured before the weighted rest,
         * so only the medicine text is ever ellipsized (labels are ≤ 12 characters).
         */
        @Composable
        private fun LabelLine(line: WidgetLayout.Line, colors: ColorProviders, large: Boolean) {
            val color = if (line.secondary) colors.onSurfaceVariant else colors.onSurface
            val size = if (large) 14.sp else 13.sp
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(line.label + " · ", style = TextStyle(color = color, fontSize = size, fontWeight = FontWeight.Bold), maxLines = 1)
                Text(line.text, style = TextStyle(color = color, fontSize = size), maxLines = 1, modifier = GlanceModifier.defaultWeight())
            }
        }

        /** The widget's texts from resources (current language). */
        private class ResTexts(private val context: Context) : WidgetLayout.Texts {
            override fun count(n: Int): String = context.resources.getQuantityString(R.plurals.widget_med_count, n, n)
            override fun more(n: Int): String = context.resources.getQuantityString(R.plurals.widget_more, n, n)
            override fun item(item: NextSlot.Item): String =
                listOf(item.name, item.strength).filter { it.isNotBlank() }.joinToString(" ") + " · " + amountText(item.amount, item.unit)
        }

        /**
         * "Take" / "Take all", 48 dp tall. Its description says whose, how many and when, never medicine names (they
         * may be hidden). The tap goes to [TakeCallback] with the rendered slot and ids, which re-checks everything.
         */
        @Composable
        private fun TakeButton(context: Context, take: WidgetLayout.Take, label: String) {
            val text = context.getString(if (take.all) R.string.widget_take_all else R.string.widget_take)
            val description = context.resources.getQuantityString(
                R.plurals.widget_take_desc_person, take.count, *WidgetLayout.takeDescriptionArgs(take, formatTime(context, take.plannedAt), label),
            )
            FilledButton(
                text = text,
                onClick = actionRunCallback<TakeCallback>(TakeParams.of(take.plannedAt, take.ids)),
                modifier = GlanceModifier.height(48.dp).semantics { contentDescription = description },
                maxLines = 1,
            )
        }

        private fun small(color: ColorProvider) = TextStyle(color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        private fun body(color: ColorProvider, large: Boolean) = TextStyle(color = color, fontSize = if (large) 14.sp else 13.sp)

        /** "20:00" / "8:00 PM" (system 12/24 h setting), with "Tomorrow" or the weekday when it is not today. */
        private fun whenText(context: Context, atMs: Long, nowMs: Long): String {
            val time = formatTime(context, atMs)
            return when (NextSlot.daysFromToday(atMs, nowMs, TimeZone.currentSystemDefault())) {
                0 -> time
                1 -> context.getString(R.string.widget_tomorrow_at, time)
                -1 -> context.getString(R.string.widget_yesterday_at, time)
                else -> {
                    val day = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault()).dayOfWeek
                        .getDisplayName(DayStyle.SHORT, context.resources.configuration.locales[0])
                    context.getString(R.string.widget_day_at, day, time)
                }
            }
        }
    }
}

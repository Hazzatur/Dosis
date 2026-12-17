package com.hazzatur.dosis.ui.text

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import com.hazzatur.dosis.ui.common.formatTime
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlinx.datetime.toJavaMonth
import kotlinx.datetime.toKotlinDayOfWeek
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale

// Owner: lead. Golden-tested against the v0.4 expressions in androidApp/src/test/.../ui/text/AndroidDateTimeTextTest.kt.

@Composable
actual fun rememberPlatformDateTimeText(): DateTimeText {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    // v0.4's calendar read week start and weekday/short month names from the composition's locale.
    val uiLocale = LocalLocale.current.platformLocale
    return remember(context, configuration, uiLocale) { AndroidDateTimeText(context, uiLocale) }
}

/**
 * Android [DateTimeText]: each member is the exact v0.4 expression it replaces (see the inventory in the v0.5 notes).
 * The Context-bound parts are injected so the JVM unit tests can run everything else without Robolectric.
 */
class AndroidDateTimeText(
    private val timeOf: (Long) -> String,
    private val is24: () -> Boolean,
    private val bestPattern: (Locale, String) -> String,
    private val relative: (Long, Long) -> String,
    /** The composition's locale (v0.4: LocalLocale.current.platformLocale). */
    private val uiLocale: () -> Locale = Locale::getDefault,
) : DateTimeText {
    constructor(context: Context, uiLocale: Locale) : this(
        timeOf = { formatTime(context, it) },
        is24 = { android.text.format.DateFormat.is24HourFormat(context) },
        bestPattern = { l, skeleton -> android.text.format.DateFormat.getBestDateTimePattern(l, skeleton) },
        relative = { at, now -> DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString() },
        uiLocale = { uiLocale },
    )

    override val language: String get() = Locale.getDefault().language
    override val region: String get() = Locale.getDefault().country
    override val is24Hour: Boolean get() = is24()

    override fun time(epochMs: Long): String = timeOf(epochMs)

    // v0.4 EditorCommon.timeLabel: formatTime(context, msOf(LocalDate.now(), t)).
    override fun time(t: LocalTime): String = timeOf(
        java.time.LocalDate.now().atTime(t.toJavaLocalTime()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    )

    override fun dateFull(d: LocalDate): String = d.toJavaLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))

    override fun dateMedium(d: LocalDate): String = d.toJavaLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

    // v0.4 EditorCommon.shortDayFormatter.
    override fun shortDay(d: LocalDate): String =
        d.toJavaLocalDate().format(DateTimeFormatter.ofPattern(bestPattern(Locale.getDefault(), "EEEdMMM")))

    // v0.4 DataExtras.formatDateTime.
    override fun dateTimeMedium(epochMs: Long): String =
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(Date(epochMs))

    // v0.4 CalendarScreen month title: Locale.getDefault().
    override fun monthFull(m: Month): String = m.toJavaMonth().getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())

    // v0.4 CalendarScreen YearView / WeekView / MonthView: the composition's locale.
    override fun monthShort(m: Month): String = m.toJavaMonth().getDisplayName(TextStyle.SHORT_STANDALONE, uiLocale())
    override fun weekdayShort(d: DayOfWeek): String = d.toJavaDayOfWeek().getDisplayName(TextStyle.SHORT, uiLocale())
    override fun weekdayNarrow(d: DayOfWeek): String = d.toJavaDayOfWeek().getDisplayName(TextStyle.NARROW, uiLocale())

    // v0.4 CalendarViewModel.setLocale(LocalLocale.current.platformLocale).
    override val firstDayOfWeek: DayOfWeek get() = WeekFields.of(uiLocale()).firstDayOfWeek.toKotlinDayOfWeek()

    // v0.4 SyncSection.relative.
    override fun relativeTime(epochMs: Long, nowMs: Long): String = relative(epochMs, nowMs)

    // v0.4 EditorModel.hoursText.
    override fun decimal1(x: Double): String = String.format(Locale.getDefault(), "%.1f", x)
}

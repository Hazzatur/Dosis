package com.hazzatur.dosis.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlinx.datetime.toJavaMonth
import kotlinx.datetime.toKotlinDayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

// Owner: lead (desktop tweaks: D). java.time with the JVM's default locale (LANG) and zone.

@Composable
actual fun rememberPlatformDateTimeText(): DateTimeText = remember { JvmDateTimeText() }

class JvmDateTimeText(
    private val locale: () -> Locale = Locale::getDefault,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : DateTimeText {
    override val language: String get() = locale().language
    override val region: String get() = locale().country

    private fun shortTime(): DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale())

    override val is24Hour: Boolean
        get() = runCatching {
            java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                null, FormatStyle.SHORT, java.time.chrono.IsoChronology.INSTANCE, locale(),
            ).let { p -> 'H' in p || 'k' in p }
        }.getOrDefault(true)

    override fun time(epochMs: Long): String = ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone()).format(shortTime())
    override fun time(t: LocalTime): String = t.toJavaLocalTime().format(shortTime())
    override fun dateFull(d: LocalDate): String = d.toJavaLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale()))
    override fun dateMedium(d: LocalDate): String = d.toJavaLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale()))

    override fun shortDay(d: LocalDate): String {
        // No getBestDateTimePattern on the JVM: the two skeletons Dosis needs, by language.
        val pattern = if (locale().language == "en") "EEE, MMM d" else "EEE d MMM"
        return d.toJavaLocalDate().format(DateTimeFormatter.ofPattern(pattern, locale()))
    }

    override fun dateTimeMedium(epochMs: Long): String =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale()))

    override fun monthFull(m: Month): String = m.toJavaMonth().getDisplayName(TextStyle.FULL_STANDALONE, locale())
    override fun monthShort(m: Month): String = m.toJavaMonth().getDisplayName(TextStyle.SHORT_STANDALONE, locale())
    override fun weekdayShort(d: DayOfWeek): String = d.toJavaDayOfWeek().getDisplayName(TextStyle.SHORT, locale())
    override fun weekdayNarrow(d: DayOfWeek): String = d.toJavaDayOfWeek().getDisplayName(TextStyle.NARROW, locale())
    override val firstDayOfWeek: DayOfWeek get() = WeekFields.of(locale()).firstDayOfWeek.toKotlinDayOfWeek()

    /** The JDK has no relative-time formatter: today → the time, otherwise date and time. */
    override fun relativeTime(epochMs: Long, nowMs: Long): String {
        val z = zone()
        val day = Instant.ofEpochMilli(epochMs).atZone(z).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(z).toLocalDate()
        return if (day == today) time(epochMs) else dateTimeMedium(epochMs)
    }

    override fun decimal1(x: Double): String = String.format(locale(), "%.1f", x)
}

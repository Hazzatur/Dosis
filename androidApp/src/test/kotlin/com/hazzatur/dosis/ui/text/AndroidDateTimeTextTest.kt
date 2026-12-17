package com.hazzatur.dosis.ui.text

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.toJavaLocalDate
import org.junit.After
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import kotlin.test.assertEquals

/**
 * Golden tests: AndroidDateTimeText must give exactly what the v0.4 call sites computed (the expressions are copied
 * from v0.4 TodayScreen, CalendarScreen/ViewModel, EditorCommon, EditorModel, DataExtras, SyncSection), for
 * en-US, es-MX and es-ES. The Context-bound calls (DateFormat, DateUtils) are injected and checked for delegation.
 */
class AndroidDateTimeTextTest {
    private val saved = Locale.getDefault()

    @After fun restore() = Locale.setDefault(saved)

    private val dates = listOf(LocalDate(2026, 12, 14), LocalDate(2027, 1, 3), LocalDate(2024, 2, 29), LocalDate(2026, 5, 1))
    private val bestPatterns = mapOf("en" to "EEE, MMM d", "es" to "EEE, d MMM")

    private fun text(ui: Locale, timeOf: (Long) -> String = { "t$it" }) = AndroidDateTimeText(
        timeOf = timeOf,
        is24 = { false },
        bestPattern = { l, skeleton -> assertEquals("EEEdMMM", skeleton); bestPatterns.getValue(l.language) },
        relative = { at, now -> "rel:$at:$now" },
        uiLocale = { ui },
    )

    @Test fun matchesV04Expressions() {
        for (tag in listOf("en-US", "es-MX", "es-ES")) {
            val loc = Locale.forLanguageTag(tag)
            Locale.setDefault(loc)
            val t = text(loc)
            for (d in dates) {
                val j = d.toJavaLocalDate()
                assertEquals(j.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)), t.dateFull(d), "$tag full $d")
                assertEquals(j.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)), t.dateMedium(d), "$tag medium $d")
                assertEquals(j.format(DateTimeFormatter.ofPattern(bestPatterns.getValue(loc.language))), t.shortDay(d), "$tag shortDay $d")
            }
            for (m in Month.entries) {
                val jm = java.time.Month.of(m.ordinal + 1)
                assertEquals(jm.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()), t.monthFull(m))
                assertEquals(jm.getDisplayName(TextStyle.SHORT_STANDALONE, loc), t.monthShort(m))
            }
            for (w in DayOfWeek.entries) {
                val jw = java.time.DayOfWeek.of(w.ordinal + 1)
                assertEquals(jw.getDisplayName(TextStyle.SHORT, loc), t.weekdayShort(w))
                assertEquals(jw.getDisplayName(TextStyle.NARROW, loc), t.weekdayNarrow(w))
            }
            assertEquals(WeekFields.of(loc).firstDayOfWeek.value, t.firstDayOfWeek.ordinal + 1, tag)
            val ms = 1_797_260_820_000L
            assertEquals(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(Date(ms)), t.dateTimeMedium(ms))
            for (x in listOf(1.5, 2.25, 0.1, 10.0 / 3)) assertEquals(String.format(Locale.getDefault(), "%.1f", x), t.decimal1(x))
            assertEquals(loc.language, t.language)
            assertEquals(loc.country, t.region)
        }
    }

    @Test fun literalGoldens() {
        Locale.setDefault(Locale.US)
        val t = text(Locale.US)
        assertEquals("Dec 14, 2026", t.dateMedium(LocalDate(2026, 12, 14)))
        assertEquals("Monday, December 14, 2026", t.dateFull(LocalDate(2026, 12, 14)))
        assertEquals(DayOfWeek.SUNDAY, t.firstDayOfWeek)
        assertEquals(DayOfWeek.MONDAY, text(Locale.forLanguageTag("es-ES")).firstDayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, text(Locale.forLanguageTag("es-MX")).firstDayOfWeek)
    }

    @Test fun contextBoundPartsDelegate() {
        val t = text(Locale.US)
        assertEquals("t42", t.time(42L))
        assertEquals("rel:1:2", t.relativeTime(1L, 2L))
        // v0.4 EditorCommon.timeLabel: formatTime(context, msOf(LocalDate.now(), t)).
        var seen = 0L
        val t2 = text(Locale.US) { seen = it; "" }
        t2.time(LocalTime(8, 30))
        val expected = java.time.LocalDate.now().atTime(8, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, seen)
    }
}

package com.hazzatur.dosis.ui.text

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DateTimeTextTest {
    @Test fun fmt1MatchesJavaFormatRoot() {
        val fixed = listOf(0.0, -0.0, 0.05, 0.15, 0.25, 0.95, 9.95, 99.95, 36.65, 37.75, 1.0 / 3, 2.0 / 3, 100.0, 1e-5, 1e7 + 0.05,
            -0.04, -1.25, 38.5, 101.3, 0.45, 1234567.89)
        val rnd = Random(42)
        val values = fixed + List(5000) { (rnd.nextDouble() - 0.3) * 200 } + List(2000) { rnd.nextInt(-5000, 5000) / 100.0 }
        for (x in values) assertEquals(String.format(Locale.ROOT, "%.1f", x), fmt1(x), "x=$x")
    }

    @Test fun pad2AndIsoMinute() {
        assertEquals("05", pad2(5))
        assertEquals("12", pad2(12))
        assertEquals("00", pad2(0))
        // 2026-12-14T15:07Z is 09:07 in Mexico City (UTC-6, no DST).
        assertEquals("2026-12-14T09:07", isoMinute(1_797_260_820_000L, TimeZone.of("America/Mexico_City")))
    }

    private fun jvm(tag: String) = JvmDateTimeText(locale = { Locale.forLanguageTag(tag) }, zone = { java.time.ZoneId.of("UTC") })

    @Test fun jvmEnglish() {
        val t = jvm("en-US")
        val d = LocalDate(2026, 12, 14)
        assertEquals("Dec 14, 2026", t.dateMedium(d))
        assertEquals("Monday, December 14, 2026", t.dateFull(d))
        assertEquals("Mon, Dec 14", t.shortDay(d))
        assertEquals("December", t.monthFull(Month.DECEMBER))
        assertEquals("Mon", t.weekdayShort(DayOfWeek.MONDAY))
        assertEquals(DayOfWeek.SUNDAY, t.firstDayOfWeek)
        assertFalse(t.is24Hour)
        assertEquals("1.5", t.decimal1(1.5))
        assertEquals("en", t.language)
        assertEquals("US", t.region)
        assertTrue(t.time(LocalTime(21, 5)).startsWith("9:05"))
    }

    @Test fun jvmSpanish() {
        val mx = jvm("es-MX")
        assertEquals("diciembre", mx.monthFull(Month.DECEMBER))
        assertEquals(DayOfWeek.SUNDAY, mx.firstDayOfWeek)
        assertEquals(DayOfWeek.MONDAY, jvm("es-ES").firstDayOfWeek)
        assertEquals("1,5", jvm("es-ES").decimal1(1.5))
        assertTrue(jvm("es-ES").is24Hour)
        assertEquals("21:05", jvm("es-ES").time(LocalTime(21, 5)))
    }
}

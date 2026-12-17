package com.hazzatur.dosis.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.isoDayNumber

// Owner: lead (web tweaks: W). Intl with the browser's language; times in the browser's zone.

@Composable
actual fun rememberPlatformDateTimeText(): DateTimeText = remember { WasmDateTimeText() }

class WasmDateTimeText : DateTimeText {
    private val tag: String get() = browserLanguage()
    override val language: String get() = tag.substringBefore('-').lowercase()
    override val region: String get() = tag.substringAfter('-', "").uppercase().takeIf { it.length == 2 } ?: ""
    override val is24Hour: Boolean get() = intlIs24Hour()

    override fun time(epochMs: Long): String = intlFormat(epochMs.toDouble(), """{"hour":"numeric","minute":"2-digit"}""", false)
    override fun time(t: LocalTime): String =
        intlFormat(utcMs(LocalDate(2000, 1, 1)) + t.toSecondOfDay() * 1000.0, """{"hour":"numeric","minute":"2-digit"}""", true)

    override fun dateFull(d: LocalDate): String = intlFormat(utcMs(d), """{"dateStyle":"full"}""", true)
    override fun dateMedium(d: LocalDate): String = intlFormat(utcMs(d), """{"dateStyle":"medium"}""", true)
    override fun shortDay(d: LocalDate): String = intlFormat(utcMs(d), """{"weekday":"short","day":"numeric","month":"short"}""", true)
    override fun dateTimeMedium(epochMs: Long): String = intlFormat(epochMs.toDouble(), """{"dateStyle":"medium","timeStyle":"short"}""", false)

    // 2023-01-01 is a Sunday; months from 2023-<m>-15.
    override fun monthFull(m: Month): String = intlFormat(utcMs(LocalDate(2023, m, 15)), """{"month":"long"}""", true)
    override fun monthShort(m: Month): String = intlFormat(utcMs(LocalDate(2023, m, 15)), """{"month":"short"}""", true)
    override fun weekdayShort(d: DayOfWeek): String = intlFormat(utcMs(LocalDate(2023, 1, 1 + d.isoDayNumber % 7)), """{"weekday":"short"}""", true)
    override fun weekdayNarrow(d: DayOfWeek): String = intlFormat(utcMs(LocalDate(2023, 1, 1 + d.isoDayNumber % 7)), """{"weekday":"narrow"}""", true)

    override val firstDayOfWeek: DayOfWeek
        get() {
            val n = intlFirstDay() // 1 = Monday … 7 = Sunday, 0 = unknown
            if (n in 1..7) return DayOfWeek(n)
            return if (region in SUNDAY_FIRST) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
        }

    override fun relativeTime(epochMs: Long, nowMs: Long): String = intlRelative(epochMs.toDouble(), nowMs.toDouble())
    override fun decimal1(x: Double): String = intlDecimal1(x)

    private fun utcMs(d: LocalDate): Double = d.toEpochDays().toDouble() * 86_400_000.0

    private companion object {
        /** CLDR regions whose week starts on Sunday (used when Intl.Locale.getWeekInfo is missing, e.g. Firefox). */
        val SUNDAY_FIRST = setOf(
            "US", "CA", "MX", "BR", "JP", "KR", "CN", "TW", "HK", "IL", "IN", "PH", "ZA", "SA", "AR", "CO", "PE", "VE",
            "GT", "HN", "SV", "NI", "PA", "DO", "PR", "BZ", "BO", "EC", "PY",
        )
    }
}

private fun browserLanguage(): String = js("(navigator.language || 'en')")

private fun intlIs24Hour(): Boolean =
    js("(function(){ var c = new Intl.DateTimeFormat(undefined, {hour: 'numeric'}).resolvedOptions().hourCycle; return c === 'h23' || c === 'h24'; })()")

private fun intlFormat(ms: Double, optionsJson: String, utc: Boolean): String =
    js("(function(){ var o = JSON.parse(optionsJson); if (utc) o.timeZone = 'UTC'; return new Intl.DateTimeFormat(undefined, o).format(new Date(ms)); })()")

private fun intlFirstDay(): Int =
    js("(function(){ try { var l = new Intl.Locale(navigator.language || 'en'); var w = l.getWeekInfo ? l.getWeekInfo() : l.weekInfo; return (w && w.firstDay) || 0; } catch (e) { return 0; } })()")

private fun intlRelative(at: Double, now: Double): String =
    js("(function(){ var f = new Intl.RelativeTimeFormat(undefined, {numeric: 'auto'}); var m = Math.round((at - now) / 60000); if (Math.abs(m) < 60) return f.format(m, 'minute'); var h = Math.round(m / 60); if (Math.abs(h) < 24) return f.format(h, 'hour'); return f.format(Math.round(h / 24), 'day'); })()")

private fun intlDecimal1(x: Double): String =
    js("x.toLocaleString(undefined, {minimumFractionDigits: 1, maximumFractionDigits: 1, useGrouping: false})")

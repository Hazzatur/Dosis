package com.hazzatur.dosis.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Instant

/**
 * Every locale-dependent date, time and number text the shared UI shows. One implementation per platform:
 * Android = exactly v0.4's calls (android.text.format.DateFormat for the system 12/24 h setting, java.time
 * localized formats, DateUtils), desktop = java.time, web = Intl. Read it in composition with [dateTimeText];
 * pass it on to non-composable code (ViewModels get dates as values, not text).
 *
 * Times use the device's current time zone. Dates ([LocalDate]) are calendar dates: no zone involved.
 * Callers keep their own capitalization (v0.4 capitalizes the first letter of [dateFull] and [monthFull]).
 */
interface DateTimeText {
    /** UI language, ISO 639 ("en", "es"). */
    val language: String

    /** Region, ISO 3166 ("MX", "US"), or "" when unknown. */
    val region: String

    /** Whether the user's clock is 24-hour (system setting on Android; locale elsewhere). For time pickers. */
    val is24Hour: Boolean

    /** "9:05 PM" / "21:05", following the system 12/24 h setting. Same text as ui.common.formatTime(context, ms). */
    fun time(epochMs: Long): String

    /** A wall-clock time today, same format as [time] (editor time chips, "8:00 AM"). */
    fun time(t: LocalTime): String

    /** FormatStyle.FULL: "Monday, December 14, 2026" / "lunes, 14 de diciembre de 2026". */
    fun dateFull(d: LocalDate): String

    /** FormatStyle.MEDIUM: "Dec 14, 2026" / "14 dic 2026". */
    fun dateMedium(d: LocalDate): String

    /** Short day with weekday, no year (best pattern "EEEdMMM"): "Mon, Dec 14" / "lun, 14 dic". */
    fun shortDay(d: LocalDate): String

    /** Date MEDIUM + time SHORT in one, as java.text.DateFormat.getDateTimeInstance(MEDIUM, SHORT). */
    fun dateTimeMedium(epochMs: Long): String

    /** Month name standing alone (TextStyle.FULL_STANDALONE): "December" / "diciembre". */
    fun monthFull(m: Month): String

    /** Short month name standing alone (TextStyle.SHORT_STANDALONE): "Dec" / "dic". */
    fun monthShort(m: Month): String

    /** TextStyle.SHORT: "Mon" / "lun". */
    fun weekdayShort(d: DayOfWeek): String

    /** TextStyle.NARROW: "M" / "L". */
    fun weekdayNarrow(d: DayOfWeek): String

    /** First day of the week for the UI locale (Sunday in en-US and es-MX, Monday in es-ES). */
    val firstDayOfWeek: DayOfWeek

    /** "5 minutes ago" / "hace 5 minutos" (minute resolution), as DateUtils.getRelativeTimeSpanString. */
    fun relativeTime(epochMs: Long, nowMs: Long): String

    /** One decimal in the UI locale ("1.5" / "1,5"), as String.format(Locale.getDefault(), "%.1f", x). */
    fun decimal1(x: Double): String
}

/** Overrides the platform's [DateTimeText] (tests, previews). */
val LocalDateTimeText = staticCompositionLocalOf<DateTimeText?> { null }

/** The [DateTimeText] for this composition: the provided one, else the platform's (follows locale changes). */
val dateTimeText: DateTimeText
    @Composable get() = LocalDateTimeText.current ?: rememberPlatformDateTimeText()

/** The platform's [DateTimeText] for the current configuration (Android: activity context + UI locale). */
@Composable
expect fun rememberPlatformDateTimeText(): DateTimeText

// ---- Locale-free helpers (replacements for String.format with Locale.ROOT and fixed patterns) ----

/** Two digits, zero-padded: String.format("%02d", n) for 0 <= n. */
fun pad2(n: Int): String = if (n in 0..9) "0$n" else n.toString()

/**
 * One decimal with a dot, HALF_UP on the shortest decimal form, like String.format(Locale.ROOT, "%.1f", x)
 * on the JVM (0.05 → "0.1", 0.15 → "0.2", -0.04 → "-0.0", 36.65 → "36.7").
 */
fun fmt1(x: Double): String {
    if (x.isNaN()) return "NaN"
    if (x.isInfinite()) return if (x > 0) "Infinity" else "-Infinity"
    val negative = x < 0 || (x == 0.0 && 1.0 / x < 0)
    val plain = plainDecimal(abs(x))
    val dot = plain.indexOf('.')
    var intPart = if (dot < 0) plain else plain.substring(0, dot)
    val frac = if (dot < 0) "" else plain.substring(dot + 1)
    var first = frac.getOrElse(0) { '0' } - '0'
    if (frac.length > 1 && frac[1] >= '5') {
        first += 1
        if (first == 10) {
            first = 0
            intPart = incrementDecimal(intPart)
        }
    }
    return (if (negative) "-" else "") + intPart + "." + first
}

/** "yyyy-MM-dd'T'HH:mm" in [zone] (CSV exports, ISO-like file stamps). */
fun isoMinute(epochMs: Long, zone: TimeZone): String {
    val t = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
    return t.year.toString().padStart(4, '0') + "-" + pad2(t.month.ordinal + 1) + "-" + pad2(t.day) +
        "T" + pad2(t.hour) + ":" + pad2(t.minute)
}

/** Shortest decimal form without exponent ("1.0E-5" → "0.00001"). */
private fun plainDecimal(x: Double): String {
    val s = x.toString()
    val e = s.indexOfFirst { it == 'E' || it == 'e' }
    if (e < 0) return s
    val mantissa = s.substring(0, e)
    val exp = s.substring(e + 1).toInt()
    val dot = mantissa.indexOf('.')
    val digits = mantissa.replace(".", "")
    val pointAt = (if (dot < 0) mantissa.length else dot) + exp
    return when {
        pointAt <= 0 -> "0." + "0".repeat(-pointAt) + digits
        pointAt >= digits.length -> digits + "0".repeat(pointAt - digits.length) + ".0"
        else -> digits.substring(0, pointAt) + "." + digits.substring(pointAt)
    }
}

private fun incrementDecimal(s: String): String {
    val c = s.toCharArray()
    var i = c.size - 1
    while (i >= 0) {
        if (c[i] == '9') { c[i] = '0'; i-- } else { c[i] = c[i] + 1; return c.concatToString() }
    }
    return "1" + c.concatToString()
}

/*
 * Call-site inventory (v0.4 → v0.5), every locale/time formatting call in the files wave 1 moves. Plain date math
 * (LocalDate.now, atStartOfDay, Instant↔date, ChronoUnit.DAYS.between, LocalDate.parse, System.currentTimeMillis)
 * becomes kotlinx-datetime + AppServices.clock / AppServices.zone (`clock.todayIn(zone)`, `atStartOfDayIn(zone)`,
 * `daysUntil`, `LocalDate.parse`), no DateTimeText needed.
 *
 * today/TodayScreen:247-249   ofLocalizedDate(FULL) + capitalize          → dateFull(d).replaceFirstChar { it.uppercase() }
 * today/TodayScreen:258,271,296,377  ofLocalizedDate(MEDIUM)              → dateMedium(d)
 * today/TodayScreen:302,337,381,451,458  timeText(ms)                     → ui.common.timeText (unchanged)
 * today/TodayScreen:404       DateFormat.is24HourFormat(context)          → is24Hour
 * today/TodayScreen:451       durationText(context, ms)                   → ui.meds.durationText(ms) (done in L0)
 * today/TodayScreen:476       formatTime(context, ms)                     → time(ms)
 * calendar/CalendarScreen:122 ofLocalizedDate(FULL) + capitalize          → dateFull(d).replaceFirstChar { it.uppercase() }
 * calendar/CalendarScreen:124-125 ofLocalizedDate(MEDIUM)                 → dateMedium(d)
 * calendar/CalendarScreen:127 month FULL_STANDALONE (Locale.getDefault)   → monthFull(m).replaceFirstChar { it.uppercase() }
 * calendar/CalendarScreen:234 dayOfWeek SHORT (LocalLocale)               → weekdayShort(dow)
 * calendar/CalendarScreen:273 dayOfWeek NARROW (LocalLocale)              → weekdayNarrow(dow)
 * calendar/CalendarScreen:344 month SHORT_STANDALONE (LocalLocale) + cap. → monthShort(m).replaceFirstChar { it.uppercase() }
 * calendar/CalendarScreen:83-84 + CalendarViewModel:73-75 WeekFields(locale).firstDayOfWeek
 *                                                                         → firstDayOfWeek (LaunchedEffect(dateTimeText) { vm.setWeekStart(it) })
 * calendar/CalendarScreen:165,188 timeText(ms)                            → unchanged
 * meds/EditorCommon:58  dateLabel: ofLocalizedDate(MEDIUM)                → dateMedium(d)
 * meds/EditorCommon:61-62 shortDayFormatter: getBestDateTimePattern("EEEdMMM") → shortDay(d)
 * meds/EditorCommon:64,67 timeLabel(context/LocalTime): formatTime(msOf(today, t)) → time(t: LocalTime)
 * meds/EditorCommon:71  shortDay + " " + formatTime(context, ms)          → shortDay(date) + " " + time(ms)
 * meds/EditorCommon:119 is24HourFormat                                    → is24Hour
 * meds/EditorModel:210  String.format(Locale.getDefault(), "%.1f", h)     → decimal1(h) (pass it in; ViewModel-free)
 * meds/MedicationEditor:799 formatTime(context, at)                       → time(at)
 * meds/MedsScreen:236   durationText(context, …)                          → durationText(…) (done in L0)
 * meds/MedsScreen:268   dateLabel(dateOf(next)) + timeText(next)          → dateMedium(…) + timeText(next)
 * meds/MedsScreen:285   timeLabel(context, LocalTime)                     → time(t: LocalTime)
 * meds/PrnSheet:55-63   durationText(context, ms)                         → durationText(ms) / durationTextOf(ms) (done in L0)
 * meds/PrnSheet:67-74   whenText: formatTime + "yesterday" + dateLabel    → time(ms), Res.string.yesterday, dateMedium(d)
 * meds/PrnSheet:118     snackbar formatTime(context, atMs)                → time(atMs) (capture dateTimeText in composition)
 * meds/CarePlanScreen   LocalDate/LocalTime.parse/of/now only           → kotlinx-datetime
 * vitals/VitalsScreen:161 ofLocalizedDate(MEDIUM) + timeText              → dateMedium(d) + " · " + timeText(ms)
 * vitals/VitalsScreen:78 fmt(d) = ((d*10).roundToInt()/10.0).toString()   → unchanged (pure Kotlin)
 * report/ReportScreen:192 Locale.getDefault().country (PageSize)          → region
 * report/ReportScreen:114,126 LocalLocale → ReportLanguage.of(locale)     → language
 * report/ReportScreen:236-237 ofLocalizedDate(MEDIUM)                     → dateMedium(d)
 * report/ReportScreen:337-338 "yyyy-MM-dd'T'HH:mm" ROOT                   → isoMinute(ms, zone)
 * report/ReportContent:41-52 fixed patterns in the REPORT language ("dd/MM/yyyy", "MMM d, yyyy", "HH:mm")
 *                                                                         → ReportText (A1) + pad2; English short months are fixed
 * report/ReportContent:55-56 String.format(ROOT, "%.1f °C")               → fmt1(c) + " °C"
 * report/ReportContent:279 String.format(ROOT, "%02d:%02d")               → pad2(h) + ":" + pad2(m)
 * settings/SettingsScreen:279-280 formatTime(context, nextAt) + " · " + LocalDate (ISO toString)
 *                                                                         → time(nextAt) + " · " + date.toString() (kotlinx ISO, same text)
 * settings/DataExtras:492,669 DateFormat.getDateTimeInstance(MEDIUM, SHORT) → dateTimeMedium(ms)
 * settings/DataExtras:698-701 isoLocal "yyyy-MM-dd'T'HH:mm"               → isoMinute(ms, zone)
 * settings/DataExtras:470 LocalDate.now() (file name)                     → clock.todayIn(zone).toString()
 * sync/SyncSection:176 DateUtils.getRelativeTimeSpanString(at, now, MINUTE) → relativeTime(at, now)
 * MainActivity:224     "dosis-backup-${java.time.LocalDate.now()}.json"  → clock.todayIn(zone) (A6)
 * ui/common/Common:41-45,97 formatTime / timeText / amountText            → frozen formatTime (androidMain), timeText, amountText (L0)
 */

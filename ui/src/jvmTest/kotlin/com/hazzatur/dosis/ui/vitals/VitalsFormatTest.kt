package com.hazzatur.dosis.ui.vitals

import com.hazzatur.dosis.data.TempUnit
import com.hazzatur.dosis.shared.db.VitalEntity
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Temperature, SpO₂ and blood-pressure text must stay exactly v0.4's (dot decimals in every language). */
class VitalsFormatTest {
    private val saved = Locale.getDefault()

    @AfterTest fun restore() = Locale.setDefault(saved)

    /** v0.4's Temp.display + VitalRow parts, verbatim (JVM Double.toString). */
    private object V04 {
        fun display(v: VitalEntity, unit: TempUnit): String? {
            val c = v.temperatureC ?: return null
            if (v.temperatureEntered != null && v.temperatureUnit == unit.name) return fmt(v.temperatureEntered!!) + label(unit)
            return fmt(if (unit == TempUnit.C) c else c * 9.0 / 5.0 + 32.0) + label(unit)
        }
        fun label(u: TempUnit) = if (u == TempUnit.C) " °C" else " °F"
        fun fmt(d: Double) = ((d * 10).roundToInt() / 10.0).toString()
        fun parts(v: VitalEntity, bp: String, pulse: String, after: String) = buildList {
            if (v.systolic != null || v.diastolic != null) add("$bp ${v.systolic ?: "?"}/${v.diastolic ?: "?"}")
            v.pulse?.let { add("$pulse $it") }
            v.spo2?.let { add("SpO₂ $it%") }
            if (v.afterAntipyretic) add(after)
        }
    }

    private fun vital(c: Double?, entered: Double? = null, unit: String? = null) =
        VitalEntity(id = "v", takenAt = 0, temperatureC = c, temperatureEntered = entered, temperatureUnit = unit, updatedAt = 0, updatedBy = "t")

    @Test fun knownTexts() {
        for (tag in listOf("en-US", "es-MX", "es-ES", "de-DE")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            assertEquals("38.4 °C", Temp.display(vital(38.4, 38.4, "C"), TempUnit.C))
            assertEquals("38.0 °C", Temp.display(vital(38.0, 38.0, "C"), TempUnit.C))
            assertEquals("101.1 °F", Temp.display(vital(38.4, 38.4, "C"), TempUnit.F))
            // Entered in °F and shown in °F: exactly what was typed, no drift.
            assertEquals("100.4 °F", Temp.display(vital(Temp.fToC(100.4), 100.4, "F"), TempUnit.F))
            assertEquals("38.0 °C", Temp.display(vital(Temp.fToC(100.4), 100.4, "F"), TempUnit.C))
            assertEquals("37.0 °C", Temp.display(vital(37.0), TempUnit.C))
            assertEquals(null, Temp.display(vital(null), TempUnit.C))
            assertEquals(
                listOf("BP 120/80", "Pulse 72", "SpO₂ 97%", "after fever reducer"),
                vitalParts(
                    vital(null).copy(systolic = 120, diastolic = 80, pulse = 72, spo2 = 97, afterAntipyretic = true),
                    "BP", "Pulse", "after fever reducer",
                ),
            )
            assertEquals(listOf("TA 120/?"), vitalParts(vital(null).copy(systolic = 120), "TA", "Pulso", "x"))
            assertEquals(listOf("TA ?/75"), vitalParts(vital(null).copy(diastolic = 75), "TA", "Pulso", "x"))
            assertEquals(listOf("SpO₂ 100%"), vitalParts(vital(null).copy(spo2 = 100), "TA", "Pulso", "x"))
            assertEquals(38.4, Temp.parse(" 38,4 "))
            assertEquals(38.4, Temp.parse("38.4"))
        }
    }

    @Test fun temperatureTextEqualsV04Everywhere() {
        Locale.setDefault(Locale.forLanguageTag("es-MX"))
        val rnd = Random(4)
        val values = (0..9_000).map { 30.0 + it * 0.01 } + (0..9_000).map { 86.0 + it * 0.003 } + List(20_000) { 25.0 + rnd.nextDouble() * 95.0 }
        for (d in values) {
            for (u in listOf("C", "F", null)) for (shown in TempUnit.entries) {
                val c = if (u == "F") Temp.fToC(d) else d
                val v = vital(c, if (u == null) null else d, u)
                assertEquals(V04.display(v, shown), Temp.display(v, shown), "d=$d entered=$u shown=$shown")
            }
        }
    }

    @Test fun partsEqualV04() {
        val ints = listOf(null, 0, 7, 72, 120, 250)
        for (s in ints) for (d in ints) for (p in ints) for (o in listOf(null, 88, 97, 100)) for (a in listOf(false, true)) {
            val v = vital(null).copy(systolic = s, diastolic = d, pulse = p, spo2 = o, afterAntipyretic = a)
            assertEquals(V04.parts(v, "BP", "Pulse", "after"), vitalParts(v, "BP", "Pulse", "after"))
        }
    }
}

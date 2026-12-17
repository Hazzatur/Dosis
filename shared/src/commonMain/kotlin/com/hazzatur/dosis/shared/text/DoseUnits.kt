package com.hazzatur.dosis.shared.text

/**
 * Display-time wording of a dose amount: "2 tablets", "1 tableta", "½ tablet" → "0.5 tablet".
 *
 * Units are stored exactly as typed (or as the English default, e.g. "tablet"). A known unit, in English or Spanish,
 * singular or plural, is shown in [language] with the right number; anything else is shown as stored. Pure, and never
 * throws: on any problem it falls back to "<amount> <unit as stored>".
 */
object DoseUnits {
    private class Unit(val enOne: String, val enOther: String, val esOne: String, val esOther: String)

    private val UNITS = listOf(
        Unit("tablet", "tablets", "tableta", "tabletas"),
        Unit("pill", "pills", "pastilla", "pastillas"),
        Unit("capsule", "capsules", "cápsula", "cápsulas"),
        Unit("drop", "drops", "gota", "gotas"),
        Unit("puff", "puffs", "disparo", "disparos"),
        Unit("sachet", "sachets", "sobre", "sobres"),
        Unit("application", "applications", "aplicación", "aplicaciones"),
        Unit("unit", "units", "unidad", "unidades"),
        Unit("dose", "doses", "dosis", "dosis"),
        Unit("patch", "patches", "parche", "parches"),
        Unit("suppository", "suppositories", "supositorio", "supositorios"),
        Unit("ampoule", "ampoules", "ampolleta", "ampolletas"),
        Unit("spray", "sprays", "atomización", "atomizaciones"),
        Unit("teaspoon", "teaspoons", "cucharadita", "cucharaditas"),
        Unit("tablespoon", "tablespoons", "cucharada", "cucharadas"),
    )

    private val BY_FORM: Map<String, Unit> = buildMap {
        for (u in UNITS) for (f in listOf(u.enOne, u.enOther, u.esOne, u.esOther)) getOrPut(f.lowercase()) { u }
        // Common spellings without accents.
        put("capsula", UNITS[2]); put("capsulas", UNITS[2])
        put("aplicacion", UNITS[6]); put("atomizacion", UNITS[12])
    }

    /** "2" for 2.0, "0.5" for 0.5; never scientific notation for normal doses. */
    fun number(amount: Double): String =
        if (amount % 1.0 == 0.0 && kotlin.math.abs(amount) < 1e15) amount.toLong().toString() else amount.toString()

    /** The unit word for [amount] in [language] ("en", "es"; anything else counts as English). */
    fun unit(amount: Double, unit: String, language: String): String = try {
        val u = BY_FORM[unit.trim().lowercase()]
        if (u == null) unit.trim() else {
            val plural = amount > 1.0 || amount == 0.0
            val es = language.lowercase().startsWith("es")
            val word = when {
                es && plural -> u.esOther
                es -> u.esOne
                plural -> u.enOther
                else -> u.enOne
            }
            if (unit.trim().firstOrNull()?.isUpperCase() == true) word.replaceFirstChar { it.uppercase() } else word
        }
    } catch (_: Throwable) {
        unit
    }

    /** "2 tablets"; just the number when the unit is blank. */
    fun format(amount: Double, unit: String, language: String): String = try {
        val n = number(amount)
        val w = unit(amount, unit, language)
        if (w.isBlank()) n else "$n $w"
    } catch (_: Throwable) {
        "$amount $unit".trim()
    }
}

package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.text.DoseUnits
import kotlin.test.Test
import kotlin.test.assertEquals

class DoseUnitsTest {
    @Test fun englishPluralAboveOne() {
        assertEquals("1 tablet", DoseUnits.format(1.0, "tablet", "en"))
        assertEquals("2 tablets", DoseUnits.format(2.0, "tablet", "en"))
        assertEquals("2 tablets", DoseUnits.format(2.0, "tablets", "en"))
        assertEquals("1 drop", DoseUnits.format(1.0, "drops", "en"))
    }

    @Test fun fractionsAtOrBelowOneAreSingular() {
        assertEquals("0.5 tablet", DoseUnits.format(0.5, "tablet", "en"))
        assertEquals("1.5 tablets", DoseUnits.format(1.5, "tablet", "en"))
    }

    @Test fun knownUnitsAreShownInTheAppLanguage() {
        assertEquals("2 tabletas", DoseUnits.format(2.0, "tablet", "es"))
        assertEquals("1 tableta", DoseUnits.format(1.0, "tabletas", "es"))
        assertEquals("3 capsules", DoseUnits.format(3.0, "cápsula", "en"))
        assertEquals("2 cápsulas", DoseUnits.format(2.0, "capsula", "es-MX"))
        assertEquals("2 dosis", DoseUnits.format(2.0, "dose", "es"))
    }

    @Test fun measuredAndUnknownUnitsStayAsTyped() {
        assertEquals("10 mL", DoseUnits.format(10.0, "mL", "es"))
        assertEquals("2 scoops of powder", DoseUnits.format(2.0, "scoops of powder", "en"))
        assertEquals("5", DoseUnits.format(5.0, "  ", "en"))
    }

    @Test fun capitalisationIsKept() {
        assertEquals("2 Tablets", DoseUnits.format(2.0, "Tablet", "en"))
    }

    @Test fun otherLanguagesFallBackToEnglishWords() {
        assertEquals("2 tablets", DoseUnits.format(2.0, "tableta", "fr"))
    }
}

package com.hazzatur.dosis.ui.report

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The v0.5 report writers (ReportText, kotlinx-datetime, common code) give exactly v0.4's output. The golden files in
 * resources/report-golden/ were written by v0.4's ReportContent.kt run on the JVM with v0.4's strings_report.xml and
 * Android's Resources behaviour (String.format in the report locale, CLDR plurals): see commit eb1af06
 * (ui/src/jvmTest/.../report/v04/, removed afterwards). Sections: plain-text summary, PDF document model, PDF
 * footer/page strings, CSV.
 */
class ReportGoldenTest {
    private fun golden(name: String): String =
        javaClass.getResourceAsStream("/report-golden/$name")?.use { it.readBytes().decodeToString() } ?: error("missing golden $name")

    private fun render(c: ReportFixture.Case, lang: ReportLanguage): String {
        val m = c.model
        val L = ReportLocale(lang, ReportFixture.zone)
        return buildString {
            appendLine("=== text")
            appendLine(buildTextSummary(m, L, c.patient))
            appendLine("=== doc")
            buildDocument(m, L, c.patient).forEach { appendLine(it.toString()) }
            appendLine("=== pdf")
            appendLine(L.s("report_footer", L.dateTime(m.generatedAtMs)))
            appendLine(L.s("report_page", 1, 3))
            appendLine("=== csv")
            append(buildDosesCsv(c.input, m, ReportFixture.zone))
        }
    }

    @Test fun everyCaseMatchesV04InEnglishAndSpanish() {
        var n = 0
        for (c in ReportFixture.cases()) for (lang in ReportLanguage.entries) {
            assertEquals(golden("${c.name}.${lang.name.lowercase()}.txt"), render(c, lang), "${c.name} ${lang.name}")
            n++
        }
        assertEquals(12, n)
    }

    @Test fun plainTextAloneMatchesV04() {
        // The acceptance check in its narrowest form: the text summary of the full fixture, en and es.
        val c = ReportFixture.cases().first { it.name == "full-notes" }
        for (lang in ReportLanguage.entries) {
            val g = golden("full-notes.${lang.name.lowercase()}.txt").substringAfter("=== text\n").substringBefore("\n=== doc")
            assertEquals(g, buildTextSummary(c.model, ReportLocale(lang, ReportFixture.zone), c.patient))
        }
    }

    @Test fun languageFollowsTheUiLanguage() {
        assertEquals(ReportLanguage.ES, ReportLanguage.of("es"))
        assertEquals(ReportLanguage.EN, ReportLanguage.of("en"))
        assertEquals(ReportLanguage.EN, ReportLanguage.of("fr"))
        assertEquals("es", ReportLanguage.ES.code)
        assertEquals(PageSize.LETTER, PageSize.forRegion("mx"))
        assertEquals(PageSize.A4, PageSize.forRegion("ES"))
        assertEquals(PageSize.A4, PageSize.forRegion(""))
    }
}

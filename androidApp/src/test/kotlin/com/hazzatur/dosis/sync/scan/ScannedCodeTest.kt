package com.hazzatur.dosis.sync.scan

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The scanner's gate (redteam H3): only `dosis1:http(s)://…#token`, ≤ 1024 chars, printable ASCII. Synthetic tokens. */
class ScannedCodeTest {
    @Test fun acceptsADosisCode() {
        val code = "dosis1:https://sync.example.org/dosis#dsk_Synthetic-Token_123"
        assertEquals(code, ScannedCode.accept(code))
    }

    @Test fun acceptsPlainHttpInsideTheDosisPrefix() {
        // The scanner only fills the fields: Next applies the normal URL rules (cleartext only in debug, local hosts).
        val code = "dosis1:http://10.0.2.2:18080#dsk_synthetic"
        assertEquals(code, ScannedCode.accept(code))
    }

    @Test fun rejectsOtherSchemesAndForms() {
        listOf(
            "https://sync.example.org#dsk_synthetic", // a bare URL + token: phone cameras would open it in a browser
            "http://sync.example.org#dsk_synthetic",
            "dosis://connect?url=https%3A%2F%2Fsync.example.org&token=dsk_synthetic",
            "DOSIS1:https://sync.example.org#dsk_synthetic",
            "dosis1:ftp://sync.example.org#dsk_synthetic",
            "dosis1:javascript:alert(1)#x",
            "dosis1:https://sync.example.org", // no token
            "dosis1:https://sync.example.org#",
            "dosis1:",
            "WIFI:S:home;T:WPA;P:secret;;",
            "",
        ).forEach { assertNull(ScannedCode.accept(it), it) }
        assertNull(ScannedCode.accept(null))
    }

    @Test fun lengthLimitIs1024() {
        val head = "dosis1:https://sync.example.org#"
        val atLimit = head + "a".repeat(ScannedCode.MAX_LENGTH - head.length)
        assertEquals(atLimit, ScannedCode.accept(atLimit))
        assertNull(ScannedCode.accept(atLimit + "a"))
    }

    @Test fun rejectsNonAsciiSpacesAndControls() {
        listOf(
            "dosis1:https://sync.example.org/café#dsk_synthetic",
            "dosis1:https://sync‮gro.elpmaxe#dsk_synthetic", // RLO: visually spoofed address
            "dosis1:https://sync.example.org#dsk_synth​etic", // zero-width space
            "dosis1:https://sync.example.org #dsk_synthetic",
            "dosis1:https://sync.example.org#dsk_synthetic\n",
            "dosis1:https://sync.example.org#dsk_synthetic\u0000",
            "dosis1:https://sync.example.org#dsk_synthetic\u007F",
            "dosis1:https://ѕync.example.org#dsk_synthetic", // Cyrillic dze
        ).forEach { assertNull(ScannedCode.accept(it), it.map { c -> "%04x".format(c.code) }.joinToString(" ")) }
    }
}

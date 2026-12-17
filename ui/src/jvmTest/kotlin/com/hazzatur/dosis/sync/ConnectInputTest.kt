package com.hazzatur.dosis.sync

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectInputTest {
    private val codes = listOf(
        "https://dosis.example.com#dsk_abc123",
        "dosis1:https://h.example.com/p#dsk_x9",
        "dosis://connect?url=https%3A%2F%2Fdosis.example.com&token=dsk_abc",
        "http://10.0.2.2:8080#dsk_t",
    )

    @Test fun connectCodeTypedCharByCharIsNotSplitEarly() {
        for (code in codes) {
            for (i in 1..code.length) {
                val old = code.substring(0, i - 1)
                val new = code.substring(0, i)
                assertNull(ConnectInput.pastedCode(old, new), "typing '$new' must not split")
            }
        }
        // Editing in the middle (one character) never splits either.
        assertNull(ConnectInput.pastedCode("https://dosis.example.com#dsk_abc", "https://dosis.example.com#dsk_abXc"))
        // Deleting never splits.
        assertNull(ConnectInput.pastedCode("https://dosis.example.com#dsk_abcd", "https://dosis.example.com#dsk_abc"))
    }

    @Test fun pastedConnectCodeIsAbsorbed() {
        assertEquals("https://dosis.example.com" to "dsk_abc123", ConnectInput.pastedCode("", "https://dosis.example.com#dsk_abc123"))
        assertEquals("https://dosis.example.com" to "dsk_abc", ConnectInput.pastedCode("", codes[2]))
        // Pasted after a typed scheme: the whole field is the code.
        assertEquals("https://h.example.com" to "dsk_x", ConnectInput.pastedCode("https://", "https://h.example.com#dsk_x"))
        // Pasted over a selection (old text replaced by a shorter code).
        assertEquals("https://a.example.com" to "dsk_1", ConnectInput.pastedCode("https://very-long-old-host.example.com", "https://a.example.com#dsk_1"))
        // A pasted plain address (no token) is just text.
        assertNull(ConnectInput.pastedCode("", "https://dosis.example.com"))
    }

    @Test fun insertedCountCountsOnlyTheNewPart() {
        assertEquals(1, ConnectInput.insertedCount("ab", "abb"))
        assertEquals(1, ConnectInput.insertedCount("ac", "abc"))
        assertEquals(0, ConnectInput.insertedCount("abc", "ab"))
        assertEquals(5, ConnectInput.insertedCount("", "hello"))
        assertEquals(3, ConnectInput.insertedCount("a__z", "aXYZ_z"))
    }

    @Test fun resolveTakesCodeFromUrlFieldOnNext() {
        // Typed char by char, so the code is still whole in the address field: Next splits it.
        assertEquals("https://dosis.example.com" to "dsk_abc", ConnectInput.resolve("https://dosis.example.com#dsk_abc", ""))
        assertEquals("https://dosis.example.com" to "dsk_abc", ConnectInput.resolve("https://dosis.example.com#dsk_abc", "dsk_other"))
        // A code typed into the token field also works.
        assertEquals("https://dosis.example.com" to "dsk_abc", ConnectInput.resolve("", "https://dosis.example.com#dsk_abc"))
        // Plain fields are only trimmed.
        assertEquals("https://dosis.example.com" to "dsk_abc", ConnectInput.resolve(" https://dosis.example.com ", " dsk_abc "))
        // An address ending in '#' is not a code: it stays as typed and normalize() reports it on Next.
        assertEquals("https://dosis.example.com#" to "dsk_abc", ConnectInput.resolve("https://dosis.example.com#", "dsk_abc"))
    }

    /** v0.8: Show connect code shows the token in groups of 4; any whitespace typed into it is dropped (advice-ux 1, RT H4). */
    @Test fun resolveDropsEveryWhitespaceFromTheToken() {
        val token = "dsk_TEST0000aaaaBBBBcccc-_9z"
        val grouped = token.chunked(4).joinToString(" ")
        assertEquals("https://dosis.example.invalid" to token, ConnectInput.resolve("https://dosis.example.invalid", grouped))
        assertEquals("https://dosis.example.invalid" to token, ConnectInput.resolve(" https://dosis.example.invalid ", " ${token.chunked(4).joinToString("\t")}\n"))
        assertEquals("https://dosis.example.invalid" to token, ConnectInput.resolve("https://dosis.example.invalid", token.chunked(4).joinToString("  \u00A0")))
        // The whole code typed with spaces in its token part, in either field.
        assertEquals("https://dosis.example.invalid" to token, ConnectInput.resolve("dosis1:https://dosis.example.invalid#$grouped", ""))
        assertEquals("https://dosis.example.invalid" to token, ConnectInput.resolve("", "https://dosis.example.invalid# $grouped"))
        assertTrue(ConnectInput.canProceed("dosis1:https://dosis.example.invalid#$grouped", ""))
        assertEquals(token, ConnectInput.cleanToken(grouped))
        // Spaces alone are no token.
        assertFalse(ConnectInput.canProceed("https://dosis.example.invalid#   ", ""))
        assertEquals("https://dosis.example.invalid" to "", ConnectInput.resolve("https://dosis.example.invalid", "   "))
    }

    @Test fun nextNeedsBothFieldsOrACode() {
        assertFalse(ConnectInput.canProceed("", ""))
        assertFalse(ConnectInput.canProceed("https://dosis.example.com", ""))
        assertFalse(ConnectInput.canProceed("", "dsk_abc"))
        assertFalse(ConnectInput.canProceed("https://dosis.example.com#", ""))
        assertTrue(ConnectInput.canProceed("https://dosis.example.com", "dsk_abc"))
        assertTrue(ConnectInput.canProceed("https://dosis.example.com#dsk_abc", ""))
    }
}

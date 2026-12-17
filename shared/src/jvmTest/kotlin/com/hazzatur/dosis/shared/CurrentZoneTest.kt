package com.hazzatur.dosis.shared

import com.hazzatur.dosis.shared.time.currentZone
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CurrentZoneTest {
    @Test
    fun currentZoneIsAPersistableIanaId() {
        val z = currentZone()
        assertNotEquals("SYSTEM", z.id)
        assertTrue(z.id.isNotBlank())
        TimeZone.of(z.id) // a phone must be able to parse whatever we persist
    }
}

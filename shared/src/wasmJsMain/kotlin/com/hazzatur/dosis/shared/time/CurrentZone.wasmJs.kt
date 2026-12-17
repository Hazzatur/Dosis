@file:OptIn(ExperimentalWasmJsInterop::class)

package com.hazzatur.dosis.shared.time

import kotlinx.datetime.TimeZone

/** IANA database for kotlinx-datetime on wasmJs (pinned 2.22.0 in shared/build.gradle.kts). */
@JsModule("@js-joda/timezone")
private external object JsJodaTimeZoneModule

private val jsJodaTz = JsJodaTimeZoneModule

private fun intlZone(): String? = js("(() => { try { return Intl.DateTimeFormat().resolvedOptions().timeZone || null; } catch (e) { return null; } })()")

/** Loads the zone database; call once at startup before any `TimeZone.of`. Idempotent. */
fun initTimeZones() {
    jsJodaTz
}

actual fun currentZone(): CurrentZone {
    initTimeZones()
    val id = intlZone()
    if (id.isNullOrBlank() || id == "SYSTEM") return CurrentZone("UTC", true)
    // Only accept ids the bundled database (and therefore phones) can resolve.
    return if (runCatching { TimeZone.of(id) }.isSuccess) CurrentZone(id, false) else CurrentZone("UTC", true)
}

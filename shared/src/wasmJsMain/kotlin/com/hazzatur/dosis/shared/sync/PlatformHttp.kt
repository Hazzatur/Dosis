package com.hazzatur.dosis.shared.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js

/**
 * Browser fetch engine. `followRedirects = false` (from [syncClientDefaults]) becomes fetch `redirect: "manual"`,
 * so a 3xx arrives as an opaque redirect with status 0; [HttpSyncBackend] maps 0 to [HttpSyncBackend.REDIRECT].
 */
internal actual fun defaultSyncHttpClient(): HttpClient = HttpClient(Js) {
    syncClientDefaults()
}

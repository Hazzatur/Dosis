package com.hazzatur.dosis.shared.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

/** OkHttp engine; redirects off at both layers (Ktor and OkHttp), see [syncClientDefaults]. */
internal actual fun defaultSyncHttpClient(): HttpClient = HttpClient(OkHttp) {
    syncClientDefaults()
    engine {
        config {
            followRedirects(false)
            followSslRedirects(false)
        }
    }
}

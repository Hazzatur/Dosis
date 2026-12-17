package com.hazzatur.dosis.sync

/**
 * fetch() hides why a request failed (TLS, mixed content, CORS, offline all look the same), so the web build can only
 * say "unavailable". Same-origin sync over https makes tls/cleartext problems the page's own problem anyway.
 */
actual fun classifyError(t: Throwable): String = "unavailable"

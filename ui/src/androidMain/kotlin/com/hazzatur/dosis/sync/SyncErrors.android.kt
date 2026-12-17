package com.hazzatur.dosis.sync

import java.net.UnknownServiceException
import java.security.cert.CertPathValidatorException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Same rule as Android's SyncPolicy.networkCause: walks the cause chain by TYPE (for cleartext, OkHttp's fixed
 * "CLEARTEXT" marker). Never logs, never returns a message.
 */
actual fun classifyError(t: Throwable): String {
    var c: Throwable? = t
    val seen = HashSet<Throwable>()
    while (c != null && seen.add(c) && seen.size <= 16) {
        when {
            c is SSLHandshakeException || c is SSLPeerUnverifiedException || c is CertPathValidatorException -> return "tls"
            c is UnknownServiceException && c.message?.contains("CLEARTEXT", ignoreCase = true) == true -> return "cleartext"
        }
        c = c.cause
    }
    return "unavailable"
}

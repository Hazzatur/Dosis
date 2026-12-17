package com.hazzatur.dosis.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.window.ComposeViewport
import com.hazzatur.dosis.platform.WebFileEvents
import com.hazzatur.dosis.shared.time.initTimeZones
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.await
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import kotlin.js.Promise

/** Entry point (dosis.js). index.html + boot.js already checked that this browser can run it. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    initTimeZones()
    WebAlarmOutput.install()
    WebFileEvents.onDownloaded = { name, mime ->
        if (mime == "application/json" && name.startsWith("dosis-backup")) WebPrefs.lastBackupAt = nowMs().toLong()
    }
    val scope = MainScope()
    scope.launch {
        val fonts = loadFonts()
        hideStaticPage()
        // No font CDN: CMP would fetch fallback fonts from fonts.gstatic.com; we bundle a Noto Sans subset instead.
        ComposeViewport(document.body!!, configure = { fontFallbackUrl = null }) { WebApp(fonts) }
        Boot.start(scope)
    }
}

/** The bundled font (fonts/DosisSans-*.ttf, same origin). Null when it can't be loaded: CMP's default font then. */
private suspend fun loadFonts(): FontFamily? = runCatching {
    val scope = MainScope()
    val weights = listOf("Regular" to FontWeight.Normal, "Medium" to FontWeight.Medium, "Bold" to FontWeight.Bold)
    val fonts = weights.map { (name, weight) ->
        scope.async { Font("DosisSans-$name", fetchBytes("fonts/DosisSans-$name.ttf").await<Int8Array>().toByteArray(), weight) }
    }.awaitAll()
    FontFamily(fonts)
}.onFailure { logError("font_load_failed", it) }.getOrNull()

private fun Int8Array.toByteArray(): ByteArray = ByteArray(length) { this[it] }

private fun fetchBytes(url: String): Promise<Int8Array> =
    js("fetch(url).then((r) => { if (!r.ok) throw new Error('HTTP ' + r.status); return r.arrayBuffer(); }).then((b) => new Int8Array(b))")

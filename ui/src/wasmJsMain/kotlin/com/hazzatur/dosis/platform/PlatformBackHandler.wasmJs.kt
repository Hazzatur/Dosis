@file:OptIn(ExperimentalWasmJsInterop::class)

package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

// Owner: W. The browser has no system back for a single-page canvas app (browser Back would leave Dosis), so
// "back" is the Escape key: it goes to the innermost enabled handler (the last one composed), like Android's
// BackHandler. Escape with no enabled handler does nothing here (dialogs handle their own dismiss).

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val current by rememberUpdatedState(onBack)
    val entry = remember { WebBack.Entry { current() } }
    SideEffect { entry.enabled = enabled }
    DisposableEffect(entry) {
        WebBack.add(entry)
        onDispose { WebBack.remove(entry) }
    }
}

internal object WebBack {
    class Entry(val onBack: () -> Unit) {
        var enabled: Boolean = true
    }

    private val entries = mutableListOf<Entry>()
    private var installed = false

    fun add(e: Entry) {
        if (!installed) {
            installed = true
            jsOnEscape { handle() }
        }
        entries += e
    }

    fun remove(e: Entry) {
        entries -= e
    }

    /** True when a handler took the key. */
    private fun handle(): Boolean {
        val e = entries.lastOrNull { it.enabled } ?: return false
        runCatching { e.onBack() }
        return true
    }
}

private fun jsOnEscape(handler: () -> Boolean): Unit = js(
    "document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !e.defaultPrevented && handler()) { e.preventDefault(); e.stopPropagation(); } }, {capture: true})"
)

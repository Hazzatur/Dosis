@file:OptIn(ExperimentalWasmJsInterop::class)

package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.await
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.js.Promise

// Owner: W. Open: a hidden <input type=file> (the browser's own picker; nothing is uploaded anywhere).
// Save: a download of a blob: URL (revoked right after). The File System Access API is not used: Firefox and
// Safari lack it, and a download behaves the same everywhere.

/** Downloads seen by the web host (the backup nudge counts a backup export). Set by webApp; never throws. */
object WebFileEvents {
    var onDownloaded: (name: String, mimeType: String) -> Unit = { _, _ -> }
}

@Composable
actual fun rememberOpenFile(mimeTypes: List<String>, onPicked: (PickedFile?) -> Unit): OpenFileLauncher {
    val callback by rememberUpdatedState(onPicked)
    val accept = remember(mimeTypes) { acceptOf(mimeTypes) }
    return remember(accept) {
        OpenFileLauncher {
            jsPickFile(accept) { file -> callback(file?.let(::BrowserPickedFile)) }
        }
    }
}

@Composable
actual fun rememberSaveFile(mimeType: String, onTarget: (SaveTarget?) -> Unit): SaveFileLauncher {
    val callback by rememberUpdatedState(onTarget)
    return remember(mimeType) { SaveFileLauncher { name -> callback(DownloadTarget(name, mimeType)) } }
}

/** The input accept filter: MIME types plus their extensions; any wildcard type means no filter. */
private fun acceptOf(mimeTypes: List<String>): String {
    if (mimeTypes.isEmpty() || mimeTypes.any { it == "*/*" }) return ""
    val ext = mimeTypes.mapNotNull {
        when (it) {
            "application/json" -> ".json"
            "text/plain" -> ".txt"
            "text/csv" -> ".csv"
            else -> null
        }
    }
    return (mimeTypes + ext).joinToString(",")
}

private class BrowserPickedFile(private val file: JsAny) : PickedFile {
    override val name: String? get() = jsFileName(file)

    override suspend fun read(maxBytes: Long): ByteArray {
        if (jsFileSize(file) > maxBytes.toDouble()) throw FileTooLarge()
        val bytes = jsReadFile(file).await<Uint8Array>()
        return ByteArray(bytes.length) { bytes[it] }
    }
}

private class DownloadTarget(private val name: String, private val mimeType: String) : SaveTarget {
    override suspend fun write(bytes: ByteArray) {
        val data = Int8Array(bytes.size)
        for (i in bytes.indices) data[i] = bytes[i]
        jsDownload(data, name, mimeType)
        runCatching { WebFileEvents.onDownloaded(name, mimeType) }
    }
}

/** Opens the picker; [onResult] gets the File, or null when the user cancelled. */
private fun jsPickFile(accept: String, onResult: (JsAny?) -> Unit): Unit = js(
    """(() => {
        const input = document.createElement('input');
        input.type = 'file';
        if (accept) input.accept = accept;
        input.style.display = 'none';
        let done = false;
        const finish = (f) => { if (done) return; done = true; input.remove(); onResult(f); };
        input.addEventListener('change', () => finish(input.files && input.files.length ? input.files[0] : null));
        input.addEventListener('cancel', () => finish(null));
        document.body.appendChild(input);
        input.click();
    })()"""
)

private fun jsFileName(file: JsAny): String? = js("file.name || null")

private fun jsFileSize(file: JsAny): Double = js("file.size")

private fun jsReadFile(file: JsAny): Promise<Uint8Array> = js("file.arrayBuffer().then((b) => new Uint8Array(b))")

private fun jsDownload(data: Int8Array, name: String, mimeType: String): Unit = js(
    """(() => {
        const url = URL.createObjectURL(new Blob([data], {type: mimeType}));
        const a = document.createElement('a');
        a.href = url;
        a.download = name;
        a.style.display = 'none';
        document.body.appendChild(a);
        a.click();
        a.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    })()"""
)

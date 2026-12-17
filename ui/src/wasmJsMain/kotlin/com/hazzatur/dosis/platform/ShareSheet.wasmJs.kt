package com.hazzatur.dosis.platform

import androidx.compose.runtime.Composable
import kotlinx.browser.document
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.set
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag

// Owner: R. No share sheet in the browser: "share" downloads the file (a blob: link, revoked right after).

@Composable
actual fun rememberShareSheet(): ShareSheet = BrowserDownloadSheet

object BrowserDownloadSheet : ShareSheet {
    override val canShare: Boolean get() = false

    override fun shareText(text: String, chooserTitle: String) =
        shareFile("dosis.txt", "text/plain", text.encodeToByteArray(), chooserTitle)

    override fun shareFile(name: String, mimeType: String, bytes: ByteArray, chooserTitle: String) {
        val data = Uint8Array(bytes.size)
        for (i in bytes.indices) data[i] = bytes[i]
        val blob = Blob(arrayOf<JsAny?>(data).toJsArray(), BlobPropertyBag(type = mimeType))
        val url = URL.createObjectURL(blob)
        val a = document.createElement("a") as HTMLAnchorElement
        a.href = url
        a.download = name
        a.style.display = "none"
        document.body?.appendChild(a)
        a.click()
        a.remove()
        URL.revokeObjectURL(url)
    }
}

package com.hazzatur.dosis.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.hazzatur.dosis.data.AppSettings
import com.hazzatur.dosis.data.ThemeMode
import com.hazzatur.dosis.ui.theme.DosisTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic, fake-looking connect codes only (advice-platform 16). */
internal object FakeCodes {
    const val URL = "https://dosis.example.invalid"
    const val HOST = "dosis.example.invalid"
    /** Same shape as a server token (dsk_ + 43 base64url characters), obviously fake. */
    val TOKEN = "dsk_TEST" + "0123456789abcdefABCDEF-_".repeat(2).take(39)
    /** The longest token the apps accept (512 characters). */
    val LONG_TOKEN = "dsk_TEST" + "fakeToken-_0123456789".repeat(30).take(504)
    val CODE = ConnectQr.connectString(URL, TOKEN)
    val LONG_CODE = ConnectQr.connectString(URL, LONG_TOKEN)
}

/** Decodes a QR in [pixels] (ARGB) with zxing; [inverted] also tries light-on-dark. Null when nothing is found. */
internal fun decodeQr(pixels: IntArray, width: Int, height: Int, inverted: Boolean = false): String? = try {
    val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.ALSO_INVERTED to inverted,
    )
    MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels))), hints).text
} catch (_: com.google.zxing.NotFoundException) {
    null
}

internal fun ImageBitmap.argb(): IntArray = IntArray(width * height).also { readPixels(it) }

/**
 * The node's pixels only (the desktop test's captureToImage returns the whole window here), ARGB. Debug: set
 * -Ddosis.qrDump=<dir> to write the crops as PNG files (synthetic codes only).
 */
internal fun androidx.compose.ui.test.SemanticsNodeInteraction.capturePixels(): Triple<IntArray, Int, Int> {
    val img = captureToImage()
    val b = fetchSemanticsNode().boundsInRoot
    val left = b.left.toInt().coerceIn(0, img.width)
    val top = b.top.toInt().coerceIn(0, img.height)
    val w = if (img.width == b.width.toInt()) img.width else b.width.toInt().coerceAtMost(img.width - left)
    val h = if (img.height == b.height.toInt()) img.height else b.height.toInt().coerceAtMost(img.height - top)
    val all = img.argb()
    val out = if (w == img.width && h == img.height) all else IntArray(w * h) { i -> all[(top + i / w) * img.width + left + i % w] }
    System.getProperty("dosis.qrDump")?.let { dir ->
        val bi = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        bi.setRGB(0, 0, w, h, out, 0, w)
        javax.imageio.ImageIO.write(bi, "png", java.io.File(dir, "qr-${System.nanoTime()}.png"))
    }
    return Triple(out, w, h)
}

@OptIn(ExperimentalTestApi::class)
class ConnectQrTest {
    private val desc = "QR connect code for ${FakeCodes.HOST}"

    @Test fun codeHasTheServerFormat() {
        // Same as the server's TerminalQr.connectString, and the app's parser reads it back.
        assertEquals("dosis1:https://dosis.example.invalid#${FakeCodes.TOKEN}", FakeCodes.CODE)
        assertEquals(47, FakeCodes.TOKEN.length)
        assertEquals(512, FakeCodes.LONG_TOKEN.length)
        assertTrue(ConnectQr.scannable(FakeCodes.LONG_CODE))
        assertTrue(!ConnectQr.scannable("dosis1:" + "a".repeat(1100)))
        assertTrue(!ConnectQr.scannable("dosis1:https://h.example.invalid#has space"))
    }

    @Test fun matrixHasAFourModuleQuietZone() {
        for (code in listOf(FakeCodes.CODE, FakeCodes.LONG_CODE)) {
            val m = assertNotNull(ConnectQr.modules(code))
            val n = m.size
            assertTrue(m.all { it.size == n }, "square")
            for (i in 0 until n) for (q in 0 until ConnectQr.QUIET_ZONE) {
                assertTrue(!m[q][i] && !m[n - 1 - q][i] && !m[i][q] && !m[i][n - 1 - q], "quiet zone is light")
            }
            // Finder pattern corner: dark at (4,4).
            assertTrue(m[ConnectQr.QUIET_ZONE][ConnectQr.QUIET_ZONE])
            // The matrix alone decodes (2 px per module).
            val scale = 4
            val px = IntArray(n * scale * n * scale) { i ->
                val x = (i % (n * scale)) / scale
                val y = (i / (n * scale)) / scale
                if (m[y][x]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
            assertEquals(code, decodeQr(px, n * scale, n * scale))
        }
    }

    @Test fun tooLongForAnyQrIsNullNotAnException() {
        assertNull(ConnectQr.modules("dosis1:" + "x".repeat(5000)))
    }

    private fun ComposeUiTest.render(code: String, theme: ThemeMode, density: Float = 1f): Triple<IntArray, Int, Int> {
        val modules = assertNotNull(ConnectQr.modules(code))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                DosisTheme(AppSettings(themeMode = theme)) { Qr(modules) }
            }
        }
        return onNodeWithContentDescription(desc, useUnmergedTree = true).capturePixels()
    }

    @Composable
    private fun Qr(modules: Array<BooleanArray>) = ConnectQrImage(modules, desc)

    @Test fun renderedQrDecodesToTheExactCode() = runComposeUiTest {
        val (px, w, h) = render(FakeCodes.CODE, ThemeMode.LIGHT)
        assertTrue(w >= 240 && w == h, "square, at least 240 dp (density 1): ${w}x$h")
        assertEquals(FakeCodes.CODE, decodeQr(px, w, h))
    }

    @Test fun renderedQrOfA512CharacterTokenDecodes() = runComposeUiTest {
        val (px, w, h) = render(FakeCodes.LONG_CODE, ThemeMode.DARK)
        assertEquals(FakeCodes.LONG_CODE, decodeQr(px, w, h))
    }

    /** advice-ux 15 / 45: black on white even in the OLED theme; an inverted picture (colour inversion) also reads. */
    @Test fun oledThemeStillBlackOnWhiteAndInvertedDecodes() = runComposeUiTest {
        val (px, w, h) = render(FakeCodes.LONG_CODE, ThemeMode.OLED, density = 2f)
        // Only pure black and pure white pixels: no theme colour, alpha or tint reached the drawing.
        assertTrue(px.all { it == 0xFF000000.toInt() || it == 0xFFFFFFFF.toInt() }, "black and white only")
        // The corners are white (quiet zone inside the white surface).
        assertEquals(0xFFFFFFFF.toInt(), px[0])
        assertEquals(0xFFFFFFFF.toInt(), px[px.size - 1])
        assertEquals(FakeCodes.LONG_CODE, decodeQr(px, w, h))
        val inverted = IntArray(px.size) { px[it] xor 0x00FFFFFF }
        assertEquals(FakeCodes.LONG_CODE, decodeQr(inverted, w, h, inverted = true))
    }

    @Test fun neverSmallerThan240dpWhenThereIsRoomAndAtMost320() = runComposeUiTest {
        val (_, w, h) = render(FakeCodes.CODE, ThemeMode.LIGHT, density = 2f)
        assertTrue(w in (240 * 2)..(320 * 2) && w == h, "${w}x$h")
    }
}

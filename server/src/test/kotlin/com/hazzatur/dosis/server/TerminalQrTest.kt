package com.hazzatur.dosis.server

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Test-only entry point: `gen-token` as if stdin and stderr were a terminal, on the real stderr. */
object ForcedTtyGenToken {
    @JvmStatic
    fun main(args: Array<String>) {
        // Proves the JVM's own System.err is ASCII here: this marker turns into '?'.
        System.err.println("marker:▀")
        System.err.flush()
        exitProcess(genTokenCommand(args.toList(), interactive = { true }))
    }
}

class TerminalQrTest {
    // Throwaway tokens only, made fresh per test.
    private fun throwawayToken() = TokenRegistry.generate()

    private val tokenLine = Regex("dsk_[A-Za-z0-9_-]{43}\n")

    /** Reads the half-block QR in [terminal] back into modules and decodes it with zxing. Returns (text, ECL). */
    private fun decode(terminal: String): Pair<String, String> {
        val lines = terminal.lines().filter { it.startsWith(TerminalQr.ANSI_ON) }
        assertTrue(lines.isNotEmpty(), "no QR lines found")
        val rows = lines.map { line ->
            assertTrue(line.endsWith(TerminalQr.ANSI_OFF), "QR line without colour reset")
            line.removePrefix(TerminalQr.ANSI_ON).removeSuffix(TerminalQr.ANSI_OFF)
        }
        val width = rows.first().length
        assertTrue(rows.all { it.length == width }, "ragged QR lines")
        val modules = ArrayList<BooleanArray>()
        for (row in rows) {
            val top = BooleanArray(width)
            val bottom = BooleanArray(width)
            row.forEachIndexed { x, c ->
                when (c) {
                    '█' -> { top[x] = true; bottom[x] = true }
                    '▀' -> top[x] = true
                    '▄' -> bottom[x] = true
                    ' ' -> Unit
                    else -> error("unexpected character U+%04X in QR".format(c.code))
                }
            }
            modules += top
            modules += bottom
        }
        val scale = 4
        val h = modules.size
        val px = IntArray(width * scale * h * scale) { i ->
            val x = (i % (width * scale)) / scale
            val y = (i / (width * scale)) / scale
            if (modules[y][x]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val source = RGBLuminanceSource(width * scale, h * scale, px)
        val result = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(source)),
            mapOf(DecodeHintType.PURE_BARCODE to true),
        )
        return result.text to result.resultMetadata[ResultMetadataType.ERROR_CORRECTION_LEVEL].toString()
    }

    private class Run(val code: Int, val out: String, val err: String, val tokenMade: Boolean)

    private fun run(vararg args: String, interactive: Boolean = true, token: String = throwawayToken()): Run {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        var made = false
        val code = genTokenCommand(
            args.toList(),
            out = PrintStream(out, true, Charsets.UTF_8),
            err = PrintStream(err, true, Charsets.UTF_8),
            interactive = { interactive },
            newToken = { made = true; token },
        )
        return Run(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8), made)
    }

    @Test
    fun renderDecodesBackToTheExactCode() {
        for (url in listOf("https://sync.example.org", "https://sync.example.org:8443/dosis", "http://10.0.2.2:8080")) {
            val code = TerminalQr.connectString(url, throwawayToken())
            val (text, ecl) = decode(TerminalQr.render(code))
            assertEquals(code, text)
            assertEquals("M", ecl)
        }
    }

    @Test
    fun quietZoneIsFourModules() {
        val m = TerminalQr.modules(TerminalQr.connectString("https://sync.example.org", throwawayToken()))
        val n = m.size
        for (i in 0 until n) for (q in 0 until TerminalQr.QUIET_ZONE) {
            assertFalse(m[q][i] || m[n - 1 - q][i] || m[i][q] || m[i][n - 1 - q], "dark module in quiet zone")
        }
        // The finder pattern's corner starts right after the quiet zone.
        assertTrue(m[TerminalQr.QUIET_ZONE][TerminalQr.QUIET_ZONE])
    }

    @Test
    fun qrGoesToStderrAndStdoutIsTheTokenOnly() {
        val token = throwawayToken()
        val r = run("--qr", "https://Sync.Example.org/dosis/", "alice", token = token)
        assertEquals(0, r.code)
        assertEquals("$token\n", r.out)
        assertEquals("dosis1:https://sync.example.org/dosis#$token", decode(r.err).first)
        assertTrue(r.err.trimEnd().endsWith(TerminalQr.SCAN_TEXT))
        assertTrue(r.err.contains("alice:sha256:${TokenRegistry.hex(TokenRegistry.sha256(token))}"))
        assertFalse(r.err.contains(TerminalQr.HTTP_NOTE))

        // USER first, --qr=URL form.
        val r2 = run("bob", "--qr=sync.example.org:8443")
        assertEquals(0, r2.code)
        assertTrue(tokenLine.matches(r2.out))
        assertEquals("dosis1:https://sync.example.org:8443#${r2.out.trim()}", decode(r2.err).first)
    }

    @Test
    fun plainHttpOnlyForDebugHostsWithANote() {
        for (url in listOf("http://localhost:8080", "http://127.0.0.1:8080/x", "http://10.0.2.2:8080")) {
            val r = run("--qr", url)
            assertEquals(0, r.code, url)
            assertTrue(r.err.contains(TerminalQr.HTTP_NOTE), url)
            assertEquals("dosis1:$url#${r.out.trim()}", decode(r.err).first)
        }
    }

    @Test
    fun badUrlsExit2WithTheExactErrorAndNoToken() {
        val bad = listOf(
            "http://sync.example.org", "http://192.168.1.5:8080", "ftp://sync.example.org", "mailto:x",
            "https://user:pw@sync.example.org", "https://sync.example.org/?a=1", "https://sync.example.org/#x",
            "https://sync.example.org:0", "https://sync.example.org:99999", "https://sync.example.org/a/../b",
            "https://bad host", "https://sync.example.org/dü", "https://sync.example.org/" + "a".repeat(1000), "",
        )
        for (url in bad) {
            val r = run("--qr", url)
            assertEquals(2, r.code, url)
            assertEquals(TerminalQr.URL_ERROR + "\n", r.err, url)
            assertEquals("", r.out, url)
            assertFalse(r.tokenMade, url)
        }
        val missing = run("--qr")
        assertEquals(2, missing.code)
        assertEquals(TerminalQr.URL_ERROR + "\n", missing.err)
    }

    @Test
    fun noTerminalRefusesWithTheExactError() {
        val r = run("--qr", "https://sync.example.org", "alice", interactive = false)
        assertEquals(2, r.code)
        assertEquals(TerminalQr.NO_TTY_ERROR + "\n", r.err)
        assertEquals("", r.out)
        assertFalse(r.tokenMade)
    }

    @Test
    fun withoutQrNothingChanges() {
        val r = run(interactive = false)
        assertEquals(0, r.code)
        assertTrue(tokenLine.matches(r.out))
        assertEquals("", r.err)
        val u = run("alice", interactive = false)
        assertEquals(0, u.code)
        assertTrue(tokenLine.matches(u.out))
        assertTrue(u.err.startsWith("# Tokens-file line (plaintext):\nalice:"))
        assertFalse(u.err.contains(TerminalQr.ANSI_ON))
        assertEquals(2, run("alice", "bob").code)
        assertEquals(2, run("bad/name").code)
    }

    @Test
    fun normalizeMatchesTheAppRules() {
        assertEquals("https://sync.example.org/dosis", TerminalQr.normalizeUrl(" Sync.Example.org/dosis/ ")?.url)
        assertEquals("https://[fd00::1]:8443", TerminalQr.normalizeUrl("https://[FD00::1]:8443")?.url)
        assertEquals(false, TerminalQr.normalizeUrl("HTTP://LOCALHOST:8080")?.https)
        assertNull(TerminalQr.normalizeUrl("http://[::1]:8080"))
        assertNotNull(TerminalQr.normalizeUrl("sync.example.org:8443"))
    }

    // ---- Forked JVMs: the real stderr file descriptor, pipes instead of a terminal. ----

    private class Proc(val code: Int, val out: ByteArray, val err: ByteArray)

    private fun fork(mainClass: String, vararg args: String, jvmArgs: List<String> = emptyList()): Proc {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val cmd = listOf(java) + jvmArgs + listOf("-cp", System.getProperty("java.class.path"), mainClass) + args
        val outFile = File.createTempFile("dosis-qr-out", ".bin")
        val errFile = File.createTempFile("dosis-qr-err", ".bin")
        try {
            val p = ProcessBuilder(cmd)
                .redirectInput(ProcessBuilder.Redirect.PIPE)
                .redirectOutput(outFile)
                .redirectError(errFile)
                .start()
            p.outputStream.close()
            assertTrue(p.waitFor(60, TimeUnit.SECONDS), "forked JVM timed out")
            return Proc(p.exitValue(), outFile.readBytes(), errFile.readBytes())
        } finally {
            outFile.delete()
            errFile.delete()
        }
    }

    @Test
    fun forkedMainWithoutTerminalRefuses() {
        val p = fork("com.hazzatur.dosis.server.MainKt", "gen-token", "--qr", "https://sync.example.org")
        assertEquals(2, p.code)
        assertEquals(0, p.out.size)
        assertEquals(TerminalQr.NO_TTY_ERROR + "\n", p.err.toString(Charsets.UTF_8))

        val bad = fork("com.hazzatur.dosis.server.MainKt", "gen-token", "--qr", "http://sync.example.org")
        assertEquals(2, bad.code)
        assertEquals(0, bad.out.size)
        assertEquals(TerminalQr.URL_ERROR + "\n", bad.err.toString(Charsets.UTF_8))

        val plain = fork("com.hazzatur.dosis.server.MainKt", "gen-token")
        assertEquals(0, plain.code)
        assertTrue(tokenLine.matches(plain.out.toString(Charsets.UTF_8)))
        assertEquals(0, plain.err.size)
    }

    @Test
    fun decodesEvenWhenTheJvmStderrIsAscii() {
        val ascii = listOf("-Dstderr.encoding=US-ASCII", "-Dsun.stderr.encoding=US-ASCII", "-Dfile.encoding=US-ASCII")
        val p = fork(ForcedTtyGenToken::class.java.name, "--qr", "https://sync.example.org/dosis", jvmArgs = ascii)
        assertEquals(0, p.code)
        val out = p.out.toString(Charsets.UTF_8)
        assertTrue(tokenLine.matches(out))
        val err = p.err.toString(Charsets.UTF_8)
        assertTrue(err.startsWith("marker:?\n"), "System.err was not ASCII in the forked JVM")
        assertEquals("dosis1:https://sync.example.org/dosis#${out.trim()}", decode(err).first)
        assertTrue(err.trimEnd().endsWith(TerminalQr.SCAN_TEXT))
    }
}

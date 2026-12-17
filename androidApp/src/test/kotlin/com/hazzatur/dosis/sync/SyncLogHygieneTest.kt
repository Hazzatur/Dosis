package com.hazzatur.dosis.sync

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * Health data, URLs and tokens must never reach logcat, stderr (the desktop journal) or the browser console: sync
 * code logs class names and codes only. Scans Android's sync and widget packages (the widget Take logs doses, v0.6),
 * every `sync` package of the shared UI, and the desktop and web apps once they exist.
 */
class SyncLogHygieneTest {
    private fun root(): File = listOf(File("."), File("..")).map { it.canonicalFile }.first { File(it, "settings.gradle.kts").isFile }

    private fun files(): List<File> {
        val r = root()
        val androidSync = File(r, "androidApp/src/main/kotlin/com/hazzatur/dosis/sync").walk() +
            File(r, "androidApp/src/main/kotlin/com/hazzatur/dosis/widget").walk()
        val uiSync = File(r, "ui/src").walk().filter { f -> f.path.split(File.separatorChar).contains("sync") }
        val apps = listOf("desktopApp/src", "webApp/src").map { File(r, it) }.filter { it.isDirectory }.flatMap { it.walk().toList() }
        // v0.8 Show connect code (advice-platform 14): the platform files that touch the code or its dialog.
        val showCode = listOf(
            File(r, "androidApp/src/main/kotlin/com/hazzatur/dosis/platform/AndroidSyncUi.kt"),
            File(r, "androidApp/src/main/kotlin/com/hazzatur/dosis/platform/ConfirmOwner.kt"),
        ) + File(r, "ui/src").walk().filter { it.name.startsWith("SecretDialog") }
        return (androidSync + uiSync + apps + showCode).filter { it.isFile && it.extension == "kt" && !it.path.contains("${File.separator}test") && !it.path.contains("Test${File.separator}") }.toList()
    }

    @Test fun syncLogsCarryOnlyClassNamesAndCodes() {
        val fs = files()
        for (name in listOf("ShowCode.kt", "ConnectQr.kt", "AndroidSyncUi.kt", "ConfirmOwner.kt", "SecretDialog.kt", "SecretDialog.android.kt")) {
            assertTrue(fs.any { it.name == name }, "v0.8 show-code source $name is scanned")
        }
        assertTrue(fs.any { it.path.contains("androidApp") }, "no Android sync sources found")
        assertTrue(fs.any { it.path.contains("${File.separator}widget${File.separator}") }, "no Android widget sources found")
        assertTrue(fs.any { it.path.contains("${File.separator}ui${File.separator}") }, "no shared-UI sync sources found")
        val logCall = Regex("""\bLog\.[a-z]\(|\bprintln\(|\bSystem\.(out|err)\.print|console\.(log|warn|error|info)\(""")
        val allowed = Regex("""\$\{(e::class\.simpleName|f\.code)}""")
        val offenders = fs.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> logCall.containsMatchIn(l) }.filter { (_, l) ->
                val interpolations = Regex("""\$\{[^}]*}|\$[a-zA-Z_]\w*""").findAll(l).map { it.value }.toList()
                interpolations.any { !allowed.matches(it) } || Regex("""Log\.[a-z]\([^)]*,\s*e\)""").containsMatchIn(l)
            }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }
        assertTrue(offenders.isEmpty(), "log lines that may leak data:\n" + offenders.joinToString("\n"))
    }

    /**
     * v0.7 (plan §7, RT L3): people's names and labels are user data. Log calls pass only literal text or a code (a variable
     * could hold a name, a label or a token), and exception messages thrown by sync code never interpolate anything but
     * class names and codes.
     */
    @Test fun syncLogsAndExceptionsNeverCarryPeopleOrTokens() {
        val fs = files()
        assertTrue(fs.any { it.name == "RingSection.kt" } && fs.any { it.name == "ConnectPeople.kt" }, "v0.7 people sources are scanned")
        val logCall = Regex("""\bLog\.[a-z]\(\s*TAG\s*,\s*([^)]*)""")
        val throwMsg = Regex("""throw\s+\w*Exception\(\s*"([^"]*)"""")
        val allowed = Regex("""\$\{(e::class\.simpleName|f\.code)}""")
        val offenders = fs.flatMap { f ->
            f.readLines().withIndex().mapNotNull { (i, l) ->
                val log = logCall.find(l)?.groupValues?.get(1)?.trim()
                val bad = when {
                    // A literal, or a machine code (`outcome.code`), never another variable.
                    log != null && !log.startsWith("\"") && !Regex("""[\w.]*\bcode""").matches(log) -> "log message is not a literal"
                    else -> throwMsg.find(l)?.groupValues?.get(1)?.let { msg ->
                        val vars = Regex("""\$\{[^}]*}|\$[a-zA-Z_]\w*""").findAll(msg).map { it.value }.filterNot { allowed.matches(it) }.toList()
                        if (vars.isNotEmpty()) "exception message interpolates ${vars.joinToString()}" else null
                    }
                }
                bad?.let { "${f.name}:${i + 1}: $it: ${l.trim()}" }
            }
        }
        assertTrue(offenders.isEmpty(), "sync code that may leak people or tokens:\n" + offenders.joinToString("\n"))
    }

    /**
     * v0.8 Show connect code (plan-final item 2, advice-platform 15/17, redteam M3): the code never reaches the clipboard,
     * a text selection or saved instance state, and the QR is drawn from the encoder's matrix only (qrcode-kotlin's
     * renderers use java.awt on the jvm).
     */
    @Test fun showCodeNeverCopiesSelectsSavesOrRendersWithTheLibrary() {
        val fs = files().filter { it.name in setOf("ShowCode.kt", "ConnectQr.kt") || it.name.startsWith("SecretDialog") || it.name == "ConfirmOwner.kt" }
        assertTrue(fs.size >= 6, "show-code sources found: ${fs.map { it.name }}")
        val banned = Regex("""SelectionContainer|Clipboard|rememberSaveable|\.render\(|renderShaded|QRCode\.of|QRCodeBuilder|java\.awt|println|Log\.""")
        val offenders = fs.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> !l.trimStart().startsWith("*") && !l.trimStart().startsWith("//") && banned.containsMatchIn(l) }
                .map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }
        assertTrue(offenders.isEmpty(), "show-code sources that may copy, keep or render the code:\n" + offenders.joinToString("\n"))
    }
}

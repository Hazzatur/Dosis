package com.hazzatur.dosis.server

import io.ktor.server.application.ApplicationStopped
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import org.slf4j.LoggerFactory
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

private const val USAGE = """Dosis sync server $SERVER_VERSION (protocol $PROTOCOL_VERSION)

Usage:
  dosis-server [serve] [--db PATH] [--host HOST] [--port N] [--tokens-file PATH] [--trust-proxy]
  dosis-server gen-token [--qr URL] [USER]
  dosis-server --version | --help

Environment (flags win):
  DOSIS_DB           database file (default ./dosis.db)
  DOSIS_HOST         bind address (default 0.0.0.0)
  DOSIS_PORT         port (default 8080)
  DOSIS_TOKENS       comma-separated user:token pairs
  DOSIS_TOKENS_FILE  file with one user:token or user:sha256:<hex> per line (# comments)
  DOSIS_TRUST_PROXY  true = take the client IP from X-Forwarded-For (only behind your own proxy)

gen-token prints a new random token (dsk_ + 32 random bytes, base64url). With USER it also
prints the two lines you can put in a tokens file (plaintext or hashed). With --qr URL it also
shows, on stderr, a QR code that the Android app scans to fill in the server address and the token
(needs an interactive terminal; URL is https://host[:port][/path]). stdout is always the token alone.
"""

fun main(args: Array<String>) {
    val cmd = args.firstOrNull()
    when {
        cmd == null || cmd == "serve" -> serve(args.drop(1))
        cmd.startsWith("--") && cmd !in setOf("--help", "--version") -> serve(args.toList())
        cmd == "gen-token" -> genTokenCommand(args.drop(1)).let { if (it != 0) exitProcess(it) }
        cmd == "--version" || cmd == "version" -> println(SERVER_VERSION)
        cmd == "--help" || cmd == "-h" || cmd == "help" -> print(USAGE)
        else -> {
            System.err.print("unknown command: $cmd\n\n$USAGE")
            exitProcess(2)
        }
    }
}

/**
 * `gen-token [--qr URL] [USER]`. stdout carries the token alone (scripts capture it); everything else
 * goes to [err]. Returns the exit code. Checks run before a token is made, so a refusal prints none.
 */
internal fun genTokenCommand(
    args: List<String>,
    out: PrintStream = System.out,
    err: PrintStream = TerminalQr.utf8Stderr(),
    interactive: () -> Boolean = TerminalQr::isInteractiveTerminal,
    newToken: () -> String = { TokenRegistry.generate() },
): Int {
    var qrUrl: String? = null
    var qr = false
    var user: String? = null
    var i = 0
    while (i < args.size) {
        val a = args[i]
        when {
            a == "--qr" -> {
                qr = true
                qrUrl = args.getOrNull(i + 1)
                i++
            }
            a.startsWith("--qr=") -> {
                qr = true
                qrUrl = a.substringAfter('=')
            }
            user == null && !a.startsWith("--") -> user = a
            else -> {
                err.println("error: usage: dosis-server gen-token [--qr URL] [USER]")
                return 2
            }
        }
        i++
    }
    val server = if (qr) {
        val s = qrUrl?.let(TerminalQr::normalizeUrl)
        if (s == null) {
            err.println(TerminalQr.URL_ERROR)
            return 2
        }
        s
    } else {
        null
    }
    if (user != null) {
        try {
            TokenRegistry.parse(listOf("user" to "$user:x")) // same user-name rule as the server
        } catch (e: IllegalArgumentException) {
            err.println("error: invalid user name (allowed: letters, digits, . _ -; max 64)")
            return 2
        }
    }
    if (server != null) {
        // Tokens are printable ASCII, so this only fails for a URL path the scanner can't take.
        if (!TerminalQr.scannable(TerminalQr.connectString(server.url, "dsk_" + "A".repeat(43)))) {
            err.println(TerminalQr.URL_ERROR)
            return 2
        }
        if (!interactive()) {
            err.println(TerminalQr.NO_TTY_ERROR)
            return 2
        }
    }

    val token = newToken()
    out.println(token)
    out.flush()
    if (user != null) {
        err.println(
            """
            |# Tokens-file line (plaintext):
            |$user:$token
            |# Tokens-file line (hashed; the file then holds no secret):
            |$user:sha256:${TokenRegistry.hex(TokenRegistry.sha256(token))}
            |# Enter the token in the app. It is shown only once.
            """.trimMargin(),
        )
    }
    if (server != null) {
        if (!server.https) err.println(TerminalQr.HTTP_NOTE)
        err.println()
        err.print(TerminalQr.render(TerminalQr.connectString(server.url, token)))
        err.println()
        err.println(TerminalQr.SCAN_TEXT)
    }
    err.flush()
    return 0
}

private fun serve(args: List<String>) {
    val log = LoggerFactory.getLogger("com.hazzatur.dosis.server")
    val (config, tokens) = try {
        val c = ServerConfig.from(System.getenv(), args)
        c to TokenRegistry.load(System.getenv("DOSIS_TOKENS"), c.tokensFile?.let { Path.of(it) })
    } catch (e: IllegalArgumentException) {
        System.err.println("error: ${e.message}")
        exitProcess(2)
    }
    if (tokens.tokenCount == 0) {
        System.err.println("error: no tokens configured. Set DOSIS_TOKENS=user:token or use --tokens-file (see --help).")
        exitProcess(2)
    }
    val store = SyncStore(config.dbPath)
    log.info(
        "Dosis sync server {} on {}:{} (db {}, {} user(s), {} token(s), trustProxy={})",
        SERVER_VERSION, config.host, config.port, config.dbPath, tokens.userCount, tokens.tokenCount, config.trustProxy,
    )
    val server = embeddedServer(CIO, host = config.host, port = config.port) {
        dosisModule(config, tokens, store)
    }
    server.monitor.subscribe(ApplicationStopped) { store.close() }
    server.start(wait = true)
}

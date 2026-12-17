package com.hazzatur.dosis.server

/** Hard limits. Defaults are the protocol v1 limits; tests shrink some of them. */
data class Limits(
    val maxBodyBytes: Long = 1L shl 20,
    val maxChanges: Int = 1000,
    val maxDataBytes: Int = 64 * 1024,
    val maxIdLength: Int = 200,
    val maxDeviceIdLength: Int = 200,
    val pageSize: Int = 500,
    /** Records stamped further than this into the future are rejected with future_timestamp. */
    val maxFutureMs: Long = 24L * 60 * 60 * 1000,
    /** Authenticated requests per token per minute. */
    val requestsPerMinute: Int = 60,
    /** Failed authentication attempts per client IP per minute. */
    val failedAuthPerMinute: Int = 20,
)

data class ServerConfig(
    val dbPath: String = "./dosis.db",
    val host: String = "0.0.0.0",
    val port: Int = 8080,
    /** Use the right-most X-Forwarded-For entry as client IP (only behind a reverse proxy you run). */
    val trustProxy: Boolean = false,
    val tokensFile: String? = null,
    val limits: Limits = Limits(),
) {
    companion object {
        /**
         * Env: DOSIS_DB, DOSIS_HOST, DOSIS_PORT, DOSIS_TRUST_PROXY, DOSIS_TOKENS_FILE.
         * Flags (override env): --db, --host, --port, --tokens-file, --trust-proxy.
         */
        fun from(env: Map<String, String>, args: List<String>): ServerConfig {
            var c = ServerConfig(
                dbPath = env["DOSIS_DB"]?.takeIf { it.isNotBlank() } ?: "./dosis.db",
                host = env["DOSIS_HOST"]?.takeIf { it.isNotBlank() } ?: "0.0.0.0",
                port = env["DOSIS_PORT"]?.takeIf { it.isNotBlank() }?.let(::parsePort) ?: 8080,
                trustProxy = env["DOSIS_TRUST_PROXY"]?.trim()?.lowercase() in setOf("true", "1", "yes"),
                tokensFile = env["DOSIS_TOKENS_FILE"]?.takeIf { it.isNotBlank() },
            )
            var i = 0
            fun value(flag: String): String =
                args.getOrNull(++i) ?: throw IllegalArgumentException("$flag needs a value")
            while (i < args.size) {
                val a = args[i]
                val (flag, inline) = a.split("=", limit = 2).let { it[0] to it.getOrNull(1) }
                fun v() = inline ?: value(flag)
                c = when (flag) {
                    "--db" -> c.copy(dbPath = v())
                    "--host" -> c.copy(host = v())
                    "--port" -> c.copy(port = parsePort(v()))
                    "--tokens-file" -> c.copy(tokensFile = v())
                    "--trust-proxy" -> c.copy(trustProxy = true)
                    else -> throw IllegalArgumentException("unknown option: $flag")
                }
                i++
            }
            return c
        }

        private fun parsePort(s: String): Int =
            s.trim().toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw IllegalArgumentException("invalid port: $s")
    }
}

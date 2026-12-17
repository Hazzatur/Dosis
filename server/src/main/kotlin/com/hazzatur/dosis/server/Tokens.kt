package com.hazzatur.dosis.server

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The authenticated caller. [tokenId] is a short, non-secret hash prefix used as rate-limit key. */
data class Caller(val user: String, val tokenId: String)

/**
 * Accepted bearer tokens. Only SHA-256 hashes are kept in memory; lookups compare every
 * entry with [MessageDigest.isEqual] so timing does not depend on which entry matches.
 *
 * Line format (env entries are comma-separated, files have one per line, `#` starts a comment):
 * - `user:token` — plaintext token.
 * - `user:sha256:<64 hex chars>` — the SHA-256 of the token, so the file holds no secret.
 * A user may have several tokens (one per device).
 */
class TokenRegistry private constructor(private val entries: List<Entry>) {
    private class Entry(val user: String, val hash: ByteArray)

    val tokenCount: Int get() = entries.size
    val userCount: Int get() = entries.map { it.user }.toSet().size

    fun authenticate(token: String): Caller? {
        val h = sha256(token)
        var found: Entry? = null
        for (e in entries) if (MessageDigest.isEqual(e.hash, h)) found = e
        return found?.let { Caller(it.user, hex(it.hash).take(16)) }
    }

    companion object {
        private val USER = Regex("[A-Za-z0-9._-]{1,64}")
        private val HEX64 = Regex("[0-9a-fA-F]{64}")

        /** Builds the registry from `DOSIS_TOKENS` and/or a tokens file. Errors never echo token text. */
        fun load(envValue: String?, file: Path?): TokenRegistry {
            val lines = mutableListOf<Pair<String, String>>() // (source description, line)
            envValue?.split(',')?.forEachIndexed { i, s -> lines += "DOSIS_TOKENS entry ${i + 1}" to s }
            if (file != null) {
                require(Files.isRegularFile(file)) { "tokens file not found: $file" }
                Files.readAllLines(file).forEachIndexed { i, s -> lines += "$file line ${i + 1}" to s }
            }
            return parse(lines)
        }

        fun parse(lines: List<Pair<String, String>>): TokenRegistry {
            val entries = mutableListOf<Entry>()
            for ((where, raw) in lines) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val user = line.substringBefore(':', "").trim()
                val secret = line.substringAfter(':', "").trim()
                require(USER.matches(user)) { "$where: expected user:token with user matching [A-Za-z0-9._-]{1,64}" }
                require(secret.isNotEmpty()) { "$where: empty token" }
                val hash = if (secret.startsWith("sha256:") && HEX64.matches(secret.removePrefix("sha256:"))) {
                    unhex(secret.removePrefix("sha256:"))
                } else {
                    sha256(secret)
                }
                val dup = entries.firstOrNull { MessageDigest.isEqual(it.hash, hash) }
                require(dup == null) { "$where: the same token is listed twice" }
                entries += Entry(user, hash)
            }
            return TokenRegistry(entries)
        }

        fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))

        /** `dsk_` + base64url(32 random bytes). */
        fun generate(random: SecureRandom = SecureRandom()): String {
            val bytes = ByteArray(32).also(random::nextBytes)
            return "dsk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

        private fun unhex(s: String): ByteArray =
            ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}

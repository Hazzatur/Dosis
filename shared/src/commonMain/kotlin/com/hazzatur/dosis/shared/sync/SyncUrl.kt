package com.hazzatur.dosis.shared.sync

/**
 * Sync server address handling (pure, no platform URL classes).
 *
 * [normalize] turns what the user typed into the base URL given to [HttpSyncBackend]:
 *  - trims, adds `https://` when there is no scheme, lower-cases scheme and host, drops trailing `/`;
 *  - keeps a sub-path (`https://host/dosis`), but rejects a query (`?`), a fragment (`#`) and
 *    `user:pass@` (credentials in a URL end up in logs and history);
 *  - requires https. Plain http is accepted only for localhost / 127.0.0.1 / 10.0.2.2 (emulator host)
 *    and only when [allowDebugCleartext] is true (debug builds; the debug network-security config
 *    allows exactly those hosts).
 */
object SyncUrl {
    enum class Problem { EMPTY, BAD_SCHEME, HAS_USERINFO, HAS_QUERY_OR_FRAGMENT, BAD_HOST, BAD_PORT, BAD_PATH, CLEARTEXT_NOT_ALLOWED }

    sealed interface Result {
        data class Ok(val url: String, val host: String, val https: Boolean) : Result
        data class Invalid(val problem: Problem) : Result
    }

    /** Hosts a debug build may reach over plain http. */
    val DEBUG_CLEARTEXT_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

    fun normalize(input: String, allowDebugCleartext: Boolean): Result {
        val s = input.trim()
        if (s.isEmpty()) return Result.Invalid(Problem.EMPTY)
        if (s.any { it.isWhitespace() || it.code < 0x20 }) return Result.Invalid(Problem.BAD_PATH)
        val schemeEnd = s.indexOf("://")
        val scheme: String
        val rest: String
        if (schemeEnd >= 0) {
            scheme = s.substring(0, schemeEnd).lowercase()
            rest = s.substring(schemeEnd + 3)
        } else {
            // "host:port" has no scheme; "mailto:x" or "ftp:/x" style input is not a server address.
            val colon = s.indexOf(':')
            val slash = s.indexOf('/')
            if (colon > 0 && (slash < 0 || colon < slash) && !s.substring(colon + 1).takeWhile { it != '/' }.all { it.isDigit() }) {
                return Result.Invalid(Problem.BAD_SCHEME)
            }
            scheme = "https"
            rest = s
        }
        if (scheme != "https" && scheme != "http") return Result.Invalid(Problem.BAD_SCHEME)
        if ('?' in rest || '#' in rest) return Result.Invalid(Problem.HAS_QUERY_OR_FRAGMENT)

        val authorityEnd = rest.indexOf('/').let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        var path = rest.substring(authorityEnd)
        if ('@' in authority) return Result.Invalid(Problem.HAS_USERINFO)
        if (authority.isEmpty()) return Result.Invalid(Problem.BAD_HOST)

        val host: String
        val portText: String?
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return Result.Invalid(Problem.BAD_HOST)
            host = authority.substring(0, close + 1).lowercase()
            val after = authority.substring(close + 1)
            portText = when {
                after.isEmpty() -> null
                after.startsWith(":") -> after.substring(1)
                else -> return Result.Invalid(Problem.BAD_HOST)
            }
            val inner = host.substring(1, host.length - 1)
            if (inner.isEmpty() || !inner.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) return Result.Invalid(Problem.BAD_HOST)
        } else {
            val colon = authority.indexOf(':')
            host = (if (colon < 0) authority else authority.substring(0, colon)).lowercase().trimEnd('.')
            portText = if (colon < 0) null else authority.substring(colon + 1)
            if (!validHostname(host)) return Result.Invalid(Problem.BAD_HOST)
        }
        val portSuffix = when (portText) {
            null -> ""
            else -> {
                val p = portText.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isDigit) }?.toInt()
                if (p == null || p !in 1..65535) return Result.Invalid(Problem.BAD_PORT)
                ":$p"
            }
        }

        path = path.trimEnd('/')
        if (path.contains("//") || path.split('/').any { it == ".." || it == "." }) return Result.Invalid(Problem.BAD_PATH)

        val https = scheme == "https"
        if (!https && !(allowDebugCleartext && host in DEBUG_CLEARTEXT_HOSTS)) return Result.Invalid(Problem.CLEARTEXT_NOT_ALLOWED)
        return Result.Ok(url = "$scheme://$host$portSuffix$path", host = host, https = https)
    }

    private fun validHostname(h: String): Boolean {
        if (h.isEmpty() || h.length > 253) return false
        return h.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 && !label.startsWith('-') && !label.endsWith('-') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
        }
    }

    /** The host part of an already normalized URL ("" if none). IPv6 hosts keep their brackets. */
    fun hostOf(url: String): String {
        val rest = url.substringAfter("://", url)
        val authority = rest.substringBefore('/')
        return if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    }

    /**
     * True for hosts on the local network as Android 17's ACCESS_LOCAL_NETWORK understands it: private
     * IPv4 (10/8, 172.16/12, 192.168/16, 100.64/10 CGNAT / Tailscale), link-local (169.254/16, fe80::/10), unique-local IPv6
     * (fc00::/7) and mDNS / home names (`.local`, `.lan`, `.home.arpa`). Loopback is not "local network".
     * Hostnames that merely resolve to a private address are not detected here.
     */
    fun isLocalNetworkHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.startsWith("[")) {
            val v6 = h.trim('[', ']')
            return v6.startsWith("fc") || v6.startsWith("fd") || v6.startsWith("fe8") || v6.startsWith("fe9") ||
                v6.startsWith("fea") || v6.startsWith("feb")
        }
        val ip = parseIpv4(h)
        if (ip != null) return isPrivateIpv4(ip)
        return h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".internal")
    }

    fun parseIpv4(h: String): IntArray? {
        val parts = h.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || !p.all(Char::isDigit)) return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }

    fun isPrivateIpv4(ip: IntArray): Boolean = when {
        ip[0] == 10 -> true
        ip[0] == 172 && ip[1] in 16..31 -> true
        ip[0] == 192 && ip[1] == 168 -> true
        ip[0] == 169 && ip[1] == 254 -> true
        ip[0] == 100 && ip[1] in 64..127 -> true // 100.64.0.0/10 (CGNAT, Tailscale)
        else -> false
    }

    /**
     * Splits a pasted "connect string" into (url, token), or null when [input] is not one:
     *  - `dosis://connect?url=<percent-encoded url>&token=<token>`
     *  - `dosis1:https://host[/path]#<token>`
     *  - `https://host[/path]#<token>` (URL, then `#`, then the token)
     * The URL is returned as written; run it through [normalize] afterwards.
     */
    fun parseConnectString(input: String): Pair<String, String>? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("dosis://", ignoreCase = true)) {
            val query = s.substringAfter('?', "").substringBefore('#')
            if (query.isEmpty()) return null
            val params = query.split('&').mapNotNull { kv ->
                val i = kv.indexOf('=')
                if (i <= 0) null else kv.substring(0, i) to percentDecode(kv.substring(i + 1))
            }.toMap()
            val url = params["url"]?.trim().orEmpty()
            val token = params["token"]?.trim().orEmpty()
            return if (url.isNotEmpty() && token.isNotEmpty()) url to token else null
        }
        val body = if (s.startsWith("dosis1:", ignoreCase = true)) s.substring(7) else s
        val hash = body.indexOf('#')
        if (hash <= 0) return null
        val url = body.substring(0, hash).trim()
        val token = body.substring(hash + 1).trim()
        if (url.isEmpty() || token.isEmpty() || token.any { it.isWhitespace() }) return null
        if (!url.contains("://") && !url.contains('.') && !url.contains(':')) return null
        return url to token
    }

    private fun percentDecode(s: String): String {
        val bytes = ArrayList<Byte>(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                // '+' stays '+': tokens are base64url, and a URL never needs a space.
                c == '%' && i + 2 < s.length -> {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v == null) { bytes += c.code.toByte(); i++ } else { bytes += v.toByte(); i += 3 }
                }
                else -> { c.toString().encodeToByteArray().forEach { bytes += it }; i++ }
            }
        }
        return bytes.toByteArray().decodeToString()
    }
}

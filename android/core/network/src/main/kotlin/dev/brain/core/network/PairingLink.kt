package dev.brain.core.network

import java.net.URI
import java.net.URLDecoder

/**
 * The web app's pairing QR holds `brain://pair?url=<server origin>&code=<6 digits>`.
 * This also accepts a typed address and code.
 */
data class PairingLink(val serverUrl: String, val code: String) {
    companion object {
        fun parse(raw: String): PairingLink? {
            val text = raw.trim()
            if (!text.startsWith("brain://pair", ignoreCase = true)) return null
            val query = text.substringAfter('?', "")
            val params = query.split('&').filter { it.contains('=') }.associate {
                val (k, v) = it.split('=', limit = 2)
                k to URLDecoder.decode(v, "UTF-8")
            }
            val url = normalizeServerUrl(params["url"] ?: return null) ?: return null
            val code = cleanCode(params["code"] ?: return null) ?: return null
            return PairingLink(url, code)
        }

        /** Six digits, ignoring spaces and dashes. */
        fun cleanCode(raw: String): String? = raw.filter { it.isDigit() }.takeIf { it.length == 6 }

        /**
         * Turns what the user typed into an origin like `https://brain.tailnet.ts.net`.
         * The server listens on localhost and is reached through Tailscale Serve, which
         * gives it an https address, so plain http is allowed only for local testing
         * (localhost, and 10.0.2.2, which is the computer as seen from the Android emulator).
         */
        fun normalizeServerUrl(raw: String): String? {
            var t = raw.trim().trimEnd('/')
            if (t.isEmpty()) return null
            if (!t.contains("://")) t = "https://$t"
            val uri = runCatching { URI(t) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            if (scheme == "http" && !isPrivateHost(host)) return null
            val port = if (uri.port == -1) "" else ":${uri.port}"
            return "$scheme://$host$port"
        }

        fun isPrivateHost(host: String): Boolean =
            host == "localhost" || host == "10.0.2.2" || host.startsWith("127.")
    }
}

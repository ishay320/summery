package com.ishay.summery.summarize

import com.ishay.summery.domain.ProviderConfig
import com.ishay.summery.domain.ProviderType
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val OPENAI_DEFAULT_BASE = "https://api.openai.com/v1"
internal const val OPENAI_HOST = "api.openai.com"

/** Hosts where plain http is acceptable: loopback, RFC1918, link-local, CGNAT (Tailscale), ULA, mDNS/LAN names. */
internal fun isPrivateHost(host: String): Boolean {
    val h = host.lowercase().trim('[', ']')
    if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") ||
        h.endsWith(".home.arpa") || h.endsWith(".ts.net")
    ) return true

    if (h.contains(':')) {
        return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80")
    }

    val octets = h.split('.')
    if (octets.size == 4 && octets.all { o -> o.toIntOrNull()?.let { it in 0..255 } == true }) {
        val a = octets[0].toInt()
        val b = octets[1].toInt()
        return a == 10 || a == 127 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 169 && b == 254) ||
            (a == 100 && b in 64..127)
    }
    // single-label hostname ("mybox") can only resolve on the local network
    return !h.contains('.')
}

/**
 * Parses the user-entered OpenAI-compatible base URL. Blank = OpenAI. Missing scheme: http for private hosts,
 * https otherwise. Returns null when it cannot be parsed.
 */
internal fun normalizeBaseUrl(raw: String): HttpUrl? {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return OPENAI_DEFAULT_BASE.toHttpUrlOrNull()
    if (trimmed.contains("://")) return trimmed.toHttpUrlOrNull()
    val probe = "http://$trimmed".toHttpUrlOrNull() ?: return null
    return (if (isPrivateHost(probe.host)) "http://$trimmed" else "https://$trimmed").toHttpUrlOrNull()
}

/** A key is mandatory for every hosted provider; only custom OpenAI-compatible endpoints (Ollama, LM Studio...) may go without. */
internal fun requiresApiKey(config: ProviderConfig): Boolean {
    if (config.type != ProviderType.OPENAI_COMPATIBLE) return true
    val host = normalizeBaseUrl(config.baseUrl)?.host ?: return true
    return host == OPENAI_HOST
}

/** Used only when a server (typically a local one) omits the usage block. */
internal fun estimateTokens(chars: Int): Long = (chars * 2L + 4) / 5

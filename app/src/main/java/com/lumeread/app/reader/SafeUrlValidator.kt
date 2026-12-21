package com.lumeread.app.reader

import java.net.URI
import java.util.Locale

/**
 * Shared URL allowlist validator for both PDF clickable links and Markdown/WebView external links.
 * Strictly blocks dangerous schemes (javascript:, file:, intent:, content:, data:, vbscript:).
 */
object SafeUrlValidator {

    private val ALLOWED_SCHEMES = setOf("http", "https", "mailto")

    fun sanitizeExternalUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        // Reject control characters / embedded newlines (header/URI injection guard)
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) return null

        val colon = trimmed.indexOf(':')
        if (colon <= 0) return null
        val scheme = trimmed.substring(0, colon).lowercase(Locale.ROOT)
        if (scheme !in ALLOWED_SCHEMES) return null

        return if (scheme == "mailto") {
            val addr = trimmed.substring(colon + 1)
            if (addr.isBlank() || !addr.contains('@')) null else trimmed
        } else {
            val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val host = parsed.host
            if (host.isNullOrBlank()) null else trimmed
        }
    }

    fun isInternalAnchor(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return raw.trim().startsWith("#")
    }
}

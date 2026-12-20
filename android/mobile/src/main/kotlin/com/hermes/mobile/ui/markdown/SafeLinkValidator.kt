package com.hermes.mobile.ui.markdown

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URI

/**
 * Validates and opens external web links, restricting navigation to http and https URLs.
 */
internal object SafeLinkValidator {
    private val ALLOWED_SCHEMES = setOf("http", "https")

    fun isAllowedWebUrl(raw: String?): Boolean {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return false
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_SCHEMES) return false
        val host = parsed.host
        return !host.isNullOrBlank()
    }

    fun openExternalUrl(context: Context, raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return false
        if (!isAllowedWebUrl(trimmed)) return false
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_SCHEMES) return false
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

package com.hermes.mobile.config

import android.content.Intent

data class SharedDraft(
    val text: String,
    val wasTruncated: Boolean,
)

/**
 * Validates and normalizes incoming ACTION_SEND text/plain intents into bounded chat drafts.
 */
internal object ShareIntentParser {
    const val MAX_SHARED_TEXT_LENGTH = 8_000

    fun parse(intent: Intent?): SharedDraft? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val mimeType = intent.type?.substringBefore(';')?.trim()?.lowercase()
        if (mimeType != "text/plain") return null

        val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val extraSubject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
        val raw = extraText?.takeIf { it.isNotBlank() } ?: extraSubject?.takeIf { it.isNotBlank() } ?: return null

        return sanitize(raw)
    }

    internal fun sanitize(raw: String, maxLength: Int = MAX_SHARED_TEXT_LENGTH): SharedDraft? {
        val normalized = buildString(raw.length) {
            var i = 0
            while (i < raw.length) {
                val ch = raw[i]
                when {
                    ch == '\r' -> {
                        append('\n')
                        if (i + 1 < raw.length && raw[i + 1] == '\n') i++
                    }
                    ch == '\n' || ch == '\t' -> append(ch)
                    ch.isISOControl() -> Unit
                    else -> append(ch)
                }
                i++
            }
        }.trim()

        if (normalized.isEmpty()) return null
        if (normalized.length <= maxLength) {
            return SharedDraft(text = normalized, wasTruncated = false)
        }
        val end = if (maxLength > 0 && normalized[maxLength - 1].isHighSurrogate()) {
            maxLength - 1
        } else {
            maxLength
        }
        val truncated = normalized.take(end).trimEnd()
        if (truncated.isEmpty()) return null
        return SharedDraft(text = truncated, wasTruncated = true)
    }
}

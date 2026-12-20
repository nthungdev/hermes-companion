package com.hermes.mobile.ui.markdown

/**
 * Converts Markdown replies into clean plain text for notifications and text-to-speech.
 */
internal object MarkdownPlainText {
    private val FENCE_START = Regex("""^\s*(`{3,}|~{3,})([^\n]*)$""")
    private val FENCE_END = Regex("""^\s*(`{3,}|~{3,})\s*$""")
    private val HEADING_PREFIX = Regex("""^\s{0,3}#{1,6}\s+""")
    private val HEADING_SUFFIX = Regex("""\s+#+\s*$""")
    private val BLOCKQUOTE_PREFIX = Regex("""^(\s{0,3}>\s?)+""")
    private val LIST_MARKER = Regex("""^\s{0,3}(?:[-*+]|\d{1,3}[.)])\s+(?:\[[ xX]\]\s+)?""")
    private val HORIZONTAL_RULE = Regex("""^\s{0,3}(?:[-*_]\s*){3,}$""")
    private val TABLE_SEPARATOR = Regex("""^\s*\|?(?:\s*:?-+:?\s*\|)+\s*:?-+:?\s*\|?\s*$""")
    private val IMAGE = Regex("""!\[([^\]]*)\]\([^)]*\)""")
    private val LINK = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val REFERENCE_LINK = Regex("""\[([^\]]+)]\[[^\]]*]""")
    private val INLINE_CODE = Regex("""`([^`]+)`""")
    private val BOLD_ASTERISK = Regex("""\*\*([^*]+)\*\*""")
    private val BOLD_UNDERSCORE = Regex("""__([^_]+)__""")
    private val ITALIC_ASTERISK = Regex("""(?<!\*)\*([^*]+)\*(?!\*)""")
    private val ITALIC_UNDERSCORE = Regex("""(?<!\w)_([^_]+)_(?!\w)""")
    private val STRIKETHROUGH = Regex("""~~([^~]+)~~""")
    private val HIGHLIGHT = Regex("""==([^=]+)==""")
    private val MULTI_BLANK_LINES = Regex("""\n{3,}""")

    // Bounds regex work on pathological input; longer replies are spoken or previewed truncated.
    private const val MAX_INPUT_CHARS = 100_000

    fun strip(rawMarkdown: String): String {
        if (rawMarkdown.isBlank()) return ""
        val markdown = rawMarkdown.take(MAX_INPUT_CHARS)
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<String>(lines.size)
        var inFence = false
        var fenceChar = ' '
        var fenceLength = 0

        for (rawLine in lines) {
            val fenceMatch = if (!inFence) FENCE_START.matchEntire(rawLine) else null
            if (fenceMatch != null) {
                val marker = fenceMatch.groupValues[1]
                inFence = true
                fenceChar = marker.first()
                fenceLength = marker.length
                continue
            }
            if (inFence) {
                val endMatch = FENCE_END.matchEntire(rawLine)
                if (endMatch != null) {
                    val marker = endMatch.groupValues[1]
                    if (marker.first() == fenceChar && marker.length >= fenceLength) {
                        inFence = false
                        continue
                    }
                }
                out += rawLine.trimEnd()
                continue
            }

            if (HORIZONTAL_RULE.matches(rawLine) || TABLE_SEPARATOR.matches(rawLine)) {
                continue
            }

            var line = rawLine
                .replace(BLOCKQUOTE_PREFIX, "")
                .replace(HEADING_PREFIX, "")
                .replace(HEADING_SUFFIX, "")
                .replace(LIST_MARKER, "")

            if (isTableRow(line)) {
                line = line.trim().trim('|').split('|')
                    .joinToString(", ") { cleanInline(it.trim()) }
            } else {
                line = cleanInline(line)
            }
            out += line.trimEnd()
        }

        return out.joinToString("\n")
            .replace(MULTI_BLANK_LINES, "\n\n")
            .trim()
    }

    private fun isTableRow(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.contains('|') && (trimmed.startsWith('|') || trimmed.endsWith('|') || trimmed.count { it == '|' } >= 2)
    }

    private fun cleanInline(text: String): String {
        var result = text
        result = result.replace(IMAGE) { it.groupValues[1].ifBlank { "image" } }
        result = result.replace(LINK) { it.groupValues[1] }
        result = result.replace(REFERENCE_LINK) { it.groupValues[1] }
        result = result.replace(INLINE_CODE) { it.groupValues[1] }
        result = result.replace(BOLD_ASTERISK) { it.groupValues[1] }
        result = result.replace(BOLD_UNDERSCORE) { it.groupValues[1] }
        result = result.replace(ITALIC_ASTERISK) { it.groupValues[1] }
        result = result.replace(ITALIC_UNDERSCORE) { it.groupValues[1] }
        result = result.replace(STRIKETHROUGH) { it.groupValues[1] }
        result = result.replace(HIGHLIGHT) { it.groupValues[1] }
        return result.replace(Regex("""\\([\\`*_{}\[\]()#+\-.!|])"""), "$1")
    }
}

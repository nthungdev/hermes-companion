package com.hermes.mobile.shortcuts

import com.hermes.mobile.data.normalizeQuickPrompts

internal data class PromptShortcut(
    val id: String,
    val shortLabel: String,
    val longLabel: String,
    val prompt: String,
    val rank: Int,
)

/** Builds the dynamic shortcut list from saved quick prompts. */
internal object ShortcutPlanner {
    const val MAX_PROMPT_SHORTCUTS = 3
    const val STATIC_SHORTCUTS = 1
    const val ID_PREFIX = "quick_prompt_"
    private const val SHORT_LABEL_LENGTH = 12
    private const val LONG_LABEL_LENGTH = 40

    /** [capacity] is the room left for dynamic shortcuts after the static ones. */
    fun plan(prompts: List<String>, capacity: Int = MAX_PROMPT_SHORTCUTS): List<PromptShortcut> =
        normalizeQuickPrompts(prompts)
            .take(capacity.coerceIn(0, MAX_PROMPT_SHORTCUTS))
            .mapIndexed { index, prompt ->
                PromptShortcut(
                    id = ID_PREFIX + index,
                    shortLabel = label(prompt, SHORT_LABEL_LENGTH),
                    longLabel = label(prompt, LONG_LABEL_LENGTH),
                    prompt = prompt,
                    rank = index,
                )
            }

    private fun label(prompt: String, max: Int): String {
        val single = prompt.replace(Regex("\\s+"), " ")
        if (single.length <= max) return single
        val end = if (single[max - 2].isHighSurrogate()) max - 2 else max - 1
        return single.take(end).trimEnd() + "…"
    }
}

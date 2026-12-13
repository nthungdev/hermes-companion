package com.hermes.mobile.shortcuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPlannerTest {
    @Test
    fun usesTheTopThreePromptsInOrder() {
        val planned = ShortcutPlanner.plan(listOf("One", "Two", "Three", "Four"))
        assertEquals(listOf("One", "Two", "Three"), planned.map { it.prompt })
        assertEquals(listOf(0, 1, 2), planned.map { it.rank })
        assertEquals(listOf("quick_prompt_0", "quick_prompt_1", "quick_prompt_2"), planned.map { it.id })
    }

    @Test
    fun skipsBlankDuplicateAndControlCharacterPrompts() {
        val planned = ShortcutPlanner.plan(listOf("  ", "Status", "Status", "bad\u0000", "Inbox"))
        assertEquals(listOf("Status", "Inbox"), planned.map { it.prompt })
    }

    @Test
    fun returnsNothingWithoutPrompts() {
        assertTrue(ShortcutPlanner.plan(emptyList()).isEmpty())
    }

    @Test
    fun respectsTheCapacityLeftAfterStaticShortcuts() {
        assertEquals(2, ShortcutPlanner.plan(listOf("a", "b", "c"), capacity = 2).size)
        assertTrue(ShortcutPlanner.plan(listOf("a", "b", "c"), capacity = 0).isEmpty())
        assertTrue(ShortcutPlanner.plan(listOf("a"), capacity = -1).isEmpty())
        assertEquals(3, ShortcutPlanner.plan(listOf("a", "b", "c", "d"), capacity = 99).size)
    }

    @Test
    fun shortensLabelsButKeepsThePromptWhole() {
        val long = "Summarize everything that happened in my inbox this week"
        val planned = ShortcutPlanner.plan(listOf(long)).single()
        assertEquals(long, planned.prompt)
        assertTrue(planned.shortLabel.length <= 12)
        assertTrue(planned.longLabel.length <= 40)
        assertTrue(planned.shortLabel.endsWith("…"))
    }

    @Test
    fun collapsesRepeatedSpacesInLabels() {
        assertEquals("Check disk", ShortcutPlanner.plan(listOf("Check    disk")).single().shortLabel)
    }

    @Test
    fun doesNotSplitASurrogatePairWhenShortening() {
        val prompt = "a".repeat(10) + "😀😀"
        val label = ShortcutPlanner.plan(listOf(prompt)).single().shortLabel
        assertTrue(label.none { it.isHighSurrogate() && label.indexOf(it) == label.lastIndex })
    }
}

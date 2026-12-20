package com.hermes.watch.ui.prompts

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickPromptsKeysTest {
    @Test
    fun insertingOrDeletingAtFrontKeepsRemainingKeysStable() {
        val base = listOf("Status", "Logs", "Restart")
        val baseKeys = promptItemKeys(base)

        val inserted = listOf("Check CPU") + base
        val insertedKeys = promptItemKeys(inserted)
        assertEquals(baseKeys, insertedKeys.drop(1))

        val deleted = base.drop(1)
        val deletedKeys = promptItemKeys(deleted)
        assertEquals(baseKeys.drop(1), deletedKeys)
    }

    @Test
    fun duplicatePromptsReceiveDistinctKeys() {
        val keys = promptItemKeys(listOf("Status", "Logs", "Status"))
        assertEquals(listOf("Status#0", "Logs#0", "Status#1"), keys)
    }
}

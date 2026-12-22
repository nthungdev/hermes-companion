package com.hermes.mobile.ui.chat

import androidx.compose.ui.text.TextRange
import com.hermes.mobile.ui.DraftKey
import com.hermes.watch.protocol.ToolStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatLocalUiStateTest {
    @Test
    fun resolveChatStorageKeyPrefersExplicitDraftKey() {
        val key = DraftKey.forNewDraft(profileId = "work", draftId = "d-42", projectId = "proj-1")
        assertEquals(
            key.storageKey,
            resolveChatStorageKey(draftKey = key, activeProfileId = "other", isDemoMode = false, sessionId = "s-1"),
        )
    }

    @Test
    fun resolveChatStorageKeyIsolatesProfilesAndDemoMode() {
        val p1 = resolveChatStorageKey(null, "profile-a", isDemoMode = false, sessionId = "s-1")
        val p2 = resolveChatStorageKey(null, "profile-b", isDemoMode = false, sessionId = "s-1")
        val demo = resolveChatStorageKey(null, "profile-a", isDemoMode = true, sessionId = "s-1")
        assertEquals("session:profile-a:s-1", p1)
        assertEquals("session:profile-b:s-1", p2)
        assertEquals("session:demo:s-1", demo)
    }

    @Test
    fun storePersistsScrollSelectionAndDraftPerKeyAndClearsProfile() {
        val store = ChatLocalUiStore()
        val keyA = "session:p1:a"
        val keyB = "session:p1:b"
        val keyOther = "session:p2:a"

        store.saveScroll(keyA, index = 4, offset = 120)
        store.saveSelection(keyA, TextRange(2, 7))
        store.saveDraft(keyA, "Unsent in A")
        store.saveDraft(keyB, "Unsent in B")
        store.saveDraft(keyOther, "Unsent in P2")

        assertEquals(4, store.get(keyA)?.scrollIndex)
        assertEquals(120, store.get(keyA)?.scrollOffset)
        assertEquals(TextRange(2, 7), store.get(keyA)?.selectionFor("Unsent in A"))
        assertEquals(TextRange(2, 3), store.get(keyA)?.selectionFor("abc"))
        assertEquals("Unsent in B", store.get(keyB)?.draftText)

        store.clearDraft(keyA)
        assertEquals("", store.get(keyA)?.draftText)
        assertEquals(4, store.get(keyA)?.scrollIndex)

        store.clearForProfile("p1")
        assertNull(store.get(keyA))
        assertNull(store.get(keyB))
        assertEquals("Unsent in P2", store.get(keyOther)?.draftText)
    }

    @Test
    fun reconcileTurnToolsMatchesByCallIdAndPreservesDistinctCalls() {
        val tools = listOf(
            ToolStatus(callId = "call-1", toolName = "read_file", summary = "reconnect.log", state = ToolStatus.State.RUNNING),
            ToolStatus(callId = "call-2", toolName = "read_file", summary = "config.yaml", state = ToolStatus.State.RUNNING),
            ToolStatus(callId = "call-1", toolName = "read_file", summary = "Last event 48", state = ToolStatus.State.SUCCEEDED),
            ToolStatus(callId = "call-1", toolName = "read_file", summary = "stale running", state = ToolStatus.State.RUNNING),
            ToolStatus(callId = "call-2", toolName = "read_file", summary = "missing file", state = ToolStatus.State.FAILED),
        )

        val steps = reconcileTurnTools(tools)
        assertEquals(2, steps.size)
        assertEquals("call-1", steps[0].callId)
        assertEquals(ToolStatus.State.SUCCEEDED, steps[0].state)
        assertEquals("stale running", steps[0].summary)
        assertEquals("call-2", steps[1].callId)
        assertEquals(ToolStatus.State.FAILED, steps[1].state)
        assertEquals("1 passed · 1 failed", buildToolTraceSummary(steps))
    }

    @Test
    fun reconcileTurnToolsKeepsBlankCallIdsWithoutDropping() {
        val tools = listOf(
            ToolStatus(callId = "", toolName = "check_a", summary = "ok", state = ToolStatus.State.SUCCEEDED),
            ToolStatus(callId = " ", toolName = "check_b", summary = "ok", state = ToolStatus.State.SUCCEEDED),
        )
        val steps = reconcileTurnTools(tools)
        assertEquals(2, steps.size)
        assertEquals("2 checks passed", buildToolTraceSummary(steps))
    }

    @Test
    fun resolveBriefPresentationRequiresVerifiedOrigin() {
        val unverified = BriefMetadata(
            dateLabel = "Monday",
            greetingName = "Hung",
            summaryTitle = "Morning brief",
            summaryLead = "Review schedule",
            originVerified = false,
        )
        assertNull(resolveBriefPresentation(unverified))
        assertNull(resolveBriefPresentation(null))

        val verified = unverified.copy(originVerified = true)
        assertNotNull(resolveBriefPresentation(verified))
    }

    @Test
    fun formatAttachmentSizeHandlesUnitsAndInvalidCounts() {
        assertNull(formatAttachmentSize(null))
        assertNull(formatAttachmentSize(-1))
        assertEquals("512 B", formatAttachmentSize(512))
        assertEquals("2.0 KB", formatAttachmentSize(2048))
        assertEquals("1.5 MB", formatAttachmentSize((1.5 * 1024 * 1024).toLong()))
    }
}

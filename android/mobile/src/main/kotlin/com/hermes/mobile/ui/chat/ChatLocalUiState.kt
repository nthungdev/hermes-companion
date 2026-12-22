package com.hermes.mobile.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import com.hermes.mobile.ui.DraftKey

/**
 * Local UI state persisted per (profile, session/draft) key across Settings round trips
 * and chat switches, without keeping `ChatScreen` composed behind Settings.
 */
internal data class SavedChatUiEntry(
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val hasSelection: Boolean = false,
    val draftText: String = "",
    val lastChatOpenCount: Int = -1,
    val lastMessageCount: Int = -1,
    val lastPendingApprovalId: String? = null,
) {
    fun selectionFor(text: String): TextRange =
        if (hasSelection) {
            TextRange(
                start = selectionStart.coerceIn(0, text.length),
                end = selectionEnd.coerceIn(0, text.length),
            )
        } else {
            TextRange(text.length)
        }
}

/** In-memory cache keyed by profile and session/draft key. */
internal class ChatLocalUiStore {
    private val entries = mutableMapOf<String, SavedChatUiEntry>()

    fun get(key: String): SavedChatUiEntry? = entries[key]

    fun update(key: String, transform: (SavedChatUiEntry) -> SavedChatUiEntry): SavedChatUiEntry {
        val next = transform(entries[key] ?: SavedChatUiEntry())
        entries[key] = next
        return next
    }

    fun saveScroll(key: String, index: Int, offset: Int) {
        update(key) { it.copy(scrollIndex = index.coerceAtLeast(0), scrollOffset = offset.coerceAtLeast(0)) }
    }

    fun saveSelection(key: String, selection: TextRange) {
        update(key) {
            it.copy(
                selectionStart = selection.start.coerceAtLeast(0),
                selectionEnd = selection.end.coerceAtLeast(0),
                hasSelection = true,
            )
        }
    }

    fun saveDraft(key: String, text: String) {
        update(key) { it.copy(draftText = text) }
    }

    fun clearDraft(key: String) {
        update(key) { it.copy(draftText = "") }
    }

    fun recordAutoScrollSnapshot(
        key: String,
        chatOpenCount: Int,
        messageCount: Int,
        pendingApprovalId: String?,
    ) {
        update(key) {
            it.copy(
                lastChatOpenCount = chatOpenCount,
                lastMessageCount = messageCount,
                lastPendingApprovalId = pendingApprovalId,
            )
        }
    }

    fun clearForProfile(profileId: String) {
        val prefix = "profile:$profileId:"
        val draftPrefix = "draft:$profileId:"
        val sessionPrefix = "session:$profileId:"
        entries.keys.removeAll {
            it.startsWith(prefix) || it.startsWith(draftPrefix) || it.startsWith(sessionPrefix)
        }
    }

    fun entryCount(): Int = entries.size
}

/**
 * Activity-scoped holder for [ChatLocalUiStore] so scroll position, composer cursor/selection,
 * and per-key unsent drafts survive both conditional disposal (Settings open) and rotation.
 */
internal class ChatLocalUiViewModel : ViewModel() {
    val store: ChatLocalUiStore = ChatLocalUiStore()
}

/** Resolves a stable profile-scoped storage key for [ChatLocalUiStore]. */
internal fun resolveChatStorageKey(
    draftKey: DraftKey?,
    activeProfileId: String?,
    isDemoMode: Boolean,
    sessionId: String?,
): String {
    if (draftKey != null) return draftKey.storageKey
    val profileId = when {
        isDemoMode -> "demo"
        !activeProfileId.isNullOrBlank() -> activeProfileId
        else -> "default"
    }
    return if (!sessionId.isNullOrBlank()) {
        "session:$profileId:$sessionId"
    } else {
        "draft:$profileId:new"
    }
}

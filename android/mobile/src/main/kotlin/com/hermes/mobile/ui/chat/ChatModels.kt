package com.hermes.mobile.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.watch.protocol.ToolStatus
import java.util.Locale

/** Display artwork preference for verified morning brief messages. Local device preference only. */
enum class BriefArtwork(val label: String) {
    SUNRISE("Sunrise"),
    MOONLIGHT("Moonlight"),
    NONE("No artwork"),
}

/**
 * Presentation metadata for a routine brief. Render brief chrome only when [originVerified] is true.
 * Never infer a routine origin from a session title or message text.
 */
@Immutable
data class BriefMetadata(
    val dateLabel: String? = null,
    val greetingName: String? = null,
    val summaryTitle: String? = null,
    val summaryLead: String? = null,
    val linkedRequestKey: RequestKey? = null,
    val linkedActionLabel: String = "Review proposed change",
    val originVerified: Boolean = false,
)

/** Returns [metadata] only when its routine origin is verified; otherwise returns null so an ordinary message renders. */
fun resolveBriefPresentation(metadata: BriefMetadata?): BriefMetadata? =
    metadata?.takeIf { it.originVerified }

/**
 * Read-only project context displayed in the conversation header (supplied by F through B when available).
 * Keeping this slot separate avoids coupling E to project fetching or creation APIs.
 */
@Immutable
data class ChatProjectContext(
    val label: String,
    val timestampLabel: String? = null,
    val isDefault: Boolean = false,
    val onClick: (() -> Unit)? = null,
)

/** Inline file or artifact rendered beside the message that produced it. */
@Immutable
data class ChatAttachment(
    val id: String,
    val name: String,
    val mimeType: String? = null,
    val previewText: String? = null,
    val byteSize: Long? = null,
    val isImage: Boolean = false,
    /** The `@file:` line a sent prompt carries for this file. The card stands in for it on screen. */
    val promptReference: String? = null,
    /** Staged chips only: true until the gateway acknowledged the upload. */
    val uploading: Boolean = false,
)

/** Extension-point item for Assignment J's Add-to-chat menu. Only caller-verified options are shown. */
@Immutable
data class AddToChatOption(
    val id: String,
    val label: String,
    val supportingText: String? = null,
    val enabled: Boolean = true,
    val icon: ImageVector? = null,
    val onSelect: () -> Unit,
)

/** Reconciled tool check step within a single turn, matched by [callId]. */
@Immutable
data class ToolActivityStep(
    val callId: String,
    val toolName: String,
    val summary: String?,
    val state: ToolStatus.State,
)

/**
 * Matches tool start and completion records by `callId` within the turn, preserving first-seen order.
 * Distinct `callId`s stay separate even when they share a [ToolStatus.toolName]. Blank `callId`s are
 * kept by position so no record is silently dropped.
 */
fun reconcileTurnTools(tools: List<ToolStatus>): List<ToolActivityStep> {
    if (tools.isEmpty()) return emptyList()
    val result = mutableListOf<ToolActivityStep>()
    val indexByCallId = mutableMapOf<String, Int>()
    tools.forEachIndexed { index, status ->
        val rawId = status.callId
        val key = rawId.takeIf { it.isNotBlank() }
        val existingIdx = key?.let { indexByCallId[it] }
        if (existingIdx != null) {
            val prev = result[existingIdx]
            result[existingIdx] = prev.copy(
                toolName = status.toolName.ifBlank { prev.toolName },
                summary = status.summary?.takeIf { it.isNotBlank() } ?: prev.summary,
                state = mergeToolState(prev.state, status.state),
            )
        } else {
            val step = ToolActivityStep(
                callId = key ?: "idx-$index",
                toolName = status.toolName,
                summary = status.summary?.takeIf { it.isNotBlank() },
                state = status.state,
            )
            if (key != null) indexByCallId[key] = result.size
            result += step
        }
    }
    return result
}

private fun mergeToolState(existing: ToolStatus.State, incoming: ToolStatus.State): ToolStatus.State =
    when {
        // Once a tool reports a terminal result, a stale RUNNING update must not revert it.
        existing != ToolStatus.State.RUNNING && incoming == ToolStatus.State.RUNNING -> existing
        else -> incoming
    }

/** Formats a byte count for inline attachment metadata. */
internal fun formatAttachmentSize(byteSize: Long?): String? {
    if (byteSize == null || byteSize < 0L) return null
    return when {
        byteSize < 1_024L -> "$byteSize B"
        byteSize < 1_024L * 1_024L -> String.format(Locale.US, "%.1f KB", byteSize / 1_024.0)
        else -> String.format(Locale.US, "%.1f MB", byteSize / (1_024.0 * 1_024.0))
    }
}

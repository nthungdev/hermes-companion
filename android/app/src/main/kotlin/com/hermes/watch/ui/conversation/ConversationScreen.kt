package com.hermes.watch.ui.conversation

import com.hermes.watch.ui.common.widened
import androidx.wear.compose.material3.CardDefaults
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.Waveform

object ConversationTags {
    const val STATUS = "conversation_status"
    const val SUMMARY = "conversation_summary"
    const val EDGE = "conversation_edge"
    const val RESUME = "conversation_resume"
    const val MUTE = "conversation_mute"
    const val STATUS_LINE = "conversation_status_line"
    const val PROMPT = "conversation_prompt"
    const val CONTINUE_ON_PHONE = "conversation_continue_on_phone"
    const val HANDOFF_STATUS = "conversation_handoff_status"

    /** Prefix; the full tag is this plus the chunk index. */
    const val REPLY_CHUNK = "conversation_reply_"
}

/** Splits a long reply into items of a few sentences each. */
object ReplyChunks {
    private const val MAX_CHARS = 140
    private val sentenceEnd = Regex("(?<=[.!?])\\s+")
    private val paragraphBreak = Regex("\\n\\s*\\n")

    fun split(text: String): List<String> = text.trim().split(paragraphBreak).flatMap { paragraph ->
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (sentence in paragraph.trim().split(sentenceEnd).flatMap(::splitLongSentence)) {
            if (current.isNotEmpty() && current.length + 1 + sentence.length > MAX_CHARS) {
                chunks += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(sentence)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        chunks
    }.filter { it.isNotBlank() }

    private fun splitLongSentence(sentence: String): List<String> = buildList {
        var start = 0
        while (sentence.length - start > MAX_CHARS) {
            val end = start + MAX_CHARS
            val wordBreak = sentence.lastIndexOf(' ', end).takeIf { it > start }
            val cut = wordBreak ?: if (sentence[end].isLowSurrogate()) end - 1 else end
            add(sentence.substring(start, cut))
            start = if (wordBreak != null) cut + 1 else cut
        }
        add(sentence.substring(start))
    }
}

data class ConversationActions(
    val onTalk: () -> Unit = {},
    val onFinishListening: () -> Unit = {},
    val onCancelTurn: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onContinueOnPhone: () -> Unit = {},
)

fun ConversationPhase.label(toolName: String?): String = when (this) {
    ConversationPhase.IDLE -> "Ready"
    ConversationPhase.LISTENING -> "Listening"
    ConversationPhase.SUBMITTING -> "Sending"
    ConversationPhase.THINKING -> "Thinking"
    ConversationPhase.RUNNING_TOOL -> "Running ${toolName ?: "tool"}"
    ConversationPhase.AWAITING_APPROVAL -> "Needs approval"
    ConversationPhase.RESPONDING -> "Responding"
    ConversationPhase.DONE -> "Done"
    ConversationPhase.ERROR -> "Error"
}

@Composable
fun ConversationScreen(state: ConversationUiState, actions: ConversationActions) {
    val transcript = state.transcript
    if (state.phase == ConversationPhase.IDLE && transcript != null) {
        TranscriptScreen(
            state = transcript,
            statusLine = state.statusLine,
            canContinueOnPhone = state.sessionId != null,
            continuingOnPhone = state.continuingOnPhone,
            handoffStatus = state.handoffStatus,
            handoffSucceeded = state.handoffSucceeded,
            onTalk = actions.onTalk,
            onContinueOnPhone = actions.onContinueOnPhone,
        )
        return
    }
    val busy = state.phase in setOf(
        ConversationPhase.SUBMITTING,
        ConversationPhase.THINKING,
        ConversationPhase.RUNNING_TOOL,
        ConversationPhase.RESPONDING,
    )
    ScreenList(
        edgeButton = {
            val (label, onClick) = when {
                state.phase == ConversationPhase.LISTENING -> "Send" to actions.onFinishListening
                state.isSpeaking -> "Stop" to actions.onStopSpeaking
                busy -> "Cancel" to actions.onCancelTurn
                else -> "Talk" to actions.onTalk
            }
            EdgeButton(
                onClick = onClick,
                buttonSize = EdgeButtonSize.Medium,
                modifier = Modifier.testTag(ConversationTags.EDGE),
            ) {
                if (label == "Talk") {
                    Icon(painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                }
                Text(label)
            }
        },
    ) { spec ->
        item {
            StatusPill(
                state.phase.label(state.toolName),
                active = busy || state.phase == ConversationPhase.LISTENING,
                modifier = Modifier.roundSafeItem(this, spec),
            )
        }
        when (state.phase) {
            ConversationPhase.LISTENING -> {
                // Kept short so the "Send" edge button stays fully visible; swipe back cancels.
                item { Waveform(state.levels, MaterialTheme.colorScheme.primary, Modifier.padding(horizontal = 24.dp)) }
                item {
                    Text(
                        state.partialTranscript.ifEmpty { "Speak now" },
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.roundSafeItem(this, spec),
                    )
                }
            }
            ConversationPhase.ERROR -> {
                item {
                    Text(
                        state.errorMessage ?: "Something went wrong",
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.roundSafeItem(this, spec),
                    )
                }
                if (state.userText.isNotEmpty()) {
                    item {
                        Button(
                            onClick = actions.onRetry,
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                            transformation = SurfaceTransformation(spec),
                            label = { Text("Try again") },
                        )
                    }
                }
                if (state.sessionId != null) {
                    continueOnPhoneItems(
                        spec = spec,
                        continuingOnPhone = state.continuingOnPhone,
                        handoffStatus = state.handoffStatus,
                        handoffSucceeded = state.handoffSucceeded,
                        onContinueOnPhone = actions.onContinueOnPhone,
                    )
                }
            }
            else -> {
                state.statusLine?.takeIf { state.phase != ConversationPhase.DONE || state.responseText.isEmpty() }?.let { line ->
                    item {
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.roundSafeItem(this, spec).testTag(ConversationTags.STATUS_LINE),
                        )
                    }
                }
                if (state.userText.isNotEmpty()) {
                    item {
                        ListHeader(
                            modifier = Modifier.transformedHeight(this, spec).testTag(ConversationTags.PROMPT),
                            transformation = SurfaceTransformation(spec),
                        ) {
                            Text(
                                "“${state.userText}”",
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (state.interrupted) {
                    item {
                        Button(
                            onClick = actions.onResume,
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ConversationTags.RESUME),
                            transformation = SurfaceTransformation(spec),
                            icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                            secondaryLabel = { Text("Paused by interruption", maxLines = 1) },
                            label = { Text("Resume") },
                        )
                    }
                }
                if (state.responseText.isNotEmpty()) {
                    item {
                        TitleCard(
                            onClick = {},
                            title = { Text("Hermes") },
                            contentPadding = CardDefaults.ContentPadding.widened(8.dp),
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ConversationTags.SUMMARY),
                            transformation = SurfaceTransformation(spec),
                        ) {
                            Text(state.summary, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    item {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.roundSafeItem(this, spec),
                        ) {
                            FilledTonalIconButton(
                                onClick = actions.onToggleMute,
                                modifier = Modifier.testTag(ConversationTags.MUTE),
                            ) {
                                Icon(
                                    painterResource(if (state.isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                                    contentDescription = if (state.isMuted) "Unmute replies" else "Mute replies",
                                )
                            }
                        }
                    }
                    if (state.sessionId != null) {
                        continueOnPhoneItems(
                            spec = spec,
                            continuingOnPhone = state.continuingOnPhone,
                            handoffStatus = state.handoffStatus,
                            handoffSucceeded = state.handoffSucceeded,
                            onContinueOnPhone = actions.onContinueOnPhone,
                        )
                    }
                    if (state.responseText.trim() != state.summary) {
                        // One item per few sentences: each one shrinks and fades at the round edges on
                        // its own, which a single tall text block cannot do.
                        itemsIndexed(ReplyChunks.split(state.responseText)) { index, chunk ->
                            Text(
                                chunk,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.roundSafeItem(this, spec).testTag("${ConversationTags.REPLY_CHUNK}$index"),
                            )
                        }
                    }
                } else if (state.sessionId != null) {
                    continueOnPhoneItems(
                        spec = spec,
                        continuingOnPhone = state.continuingOnPhone,
                        handoffStatus = state.handoffStatus,
                        handoffSucceeded = state.handoffSucceeded,
                        onContinueOnPhone = actions.onContinueOnPhone,
                    )
                }
            }
        }
    }
}

internal fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope.continueOnPhoneItems(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    continuingOnPhone: Boolean,
    handoffStatus: String?,
    handoffSucceeded: Boolean,
    onContinueOnPhone: () -> Unit,
    buttonTag: String = ConversationTags.CONTINUE_ON_PHONE,
    statusTag: String = ConversationTags.HANDOFF_STATUS,
) {
    item(key = "continue_on_phone", contentType = "outlined_button") {
        OutlinedButton(
            onClick = onContinueOnPhone,
            enabled = !continuingOnPhone,
            modifier = Modifier
                .fillMaxWidth()
                .transformedHeight(this, spec)
                .testTag(buttonTag),
            transformation = SurfaceTransformation(spec),
            icon = { Icon(Icons.Filled.Share, contentDescription = null) },
            label = { Text(if (continuingOnPhone) "Sending to phone…" else "Continue on phone", maxLines = 1) },
        )
    }
    handoffStatus?.let { status ->
        item(key = "handoff_status", contentType = "handoff_status") {
            Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (handoffSucceeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .roundSafeItem(this, spec)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(statusTag),
            )
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.Center, modifier = modifier.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) colors.onPrimaryContainer else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .background(if (active) colors.primaryContainer else colors.surfaceContainerHigh, RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(ConversationTags.STATUS),
        )
    }
}

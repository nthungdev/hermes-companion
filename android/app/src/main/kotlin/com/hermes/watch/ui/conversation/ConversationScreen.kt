package com.hermes.watch.ui.conversation

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CardDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.ui.approval.ApprovalOutcomeCard
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.Waveform
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesStatusKind
import com.hermes.watch.ui.theme.HermesStatusLabel
import com.hermes.watch.ui.theme.HermesTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

object ConversationTags {
    const val STATUS = "conversation_status"
    const val SUMMARY = "conversation_summary"
    const val EDGE = "conversation_edge"
    const val CANCEL_LISTENING = "conversation_cancel_listening"
    const val DONE = "conversation_done"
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
    val onCancelListening: () -> Unit = {},
    val onCancelTurn: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onContinueOnPhone: () -> Unit = {},
    val onDone: (() -> Unit)? = null,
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

private fun ConversationPhase.statusKind(): HermesStatusKind = when (this) {
    ConversationPhase.IDLE -> HermesStatusKind.OnHold
    ConversationPhase.LISTENING,
    ConversationPhase.SUBMITTING,
    ConversationPhase.THINKING,
    ConversationPhase.RUNNING_TOOL,
    ConversationPhase.RESPONDING,
    -> HermesStatusKind.Working
    ConversationPhase.AWAITING_APPROVAL -> HermesStatusKind.NeedsInput
    ConversationPhase.DONE -> HermesStatusKind.ReadyForReview
    ConversationPhase.ERROR -> HermesStatusKind.Error
}

@Composable
fun ConversationScreen(state: ConversationUiState, actions: ConversationActions) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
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
    val busy = state.phase == ConversationPhase.SUBMITTING ||
        state.phase == ConversationPhase.THINKING ||
        state.phase == ConversationPhase.RUNNING_TOOL ||
        state.phase == ConversationPhase.RESPONDING
    val listening = state.phase == ConversationPhase.LISTENING
    val displayedResponse = rememberThrottledWatchText(
        text = state.responseText,
        streaming = state.phase == ConversationPhase.RESPONDING,
    )
    val displayedSummary = remember(displayedResponse) { GlanceSummary.of(displayedResponse) }
    val replyChunks = remember(displayedResponse, displayedSummary) {
        if (displayedResponse.isNotEmpty() && displayedResponse.trim() != displayedSummary) {
            ReplyChunks.split(displayedResponse)
        } else {
            emptyList()
        }
    }
    ScreenList(
        edgeButton = if (listening) null else {
            {
                val (label, onClick) = when {
                    state.isSpeaking -> "Stop" to actions.onStopSpeaking
                    busy -> "Cancel" to actions.onCancelTurn
                    else -> "Talk" to actions.onTalk
                }
                EdgeButton(
                    onClick = onClick,
                    buttonSize = EdgeButtonSize.Medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = roles.action,
                        contentColor = roles.onAction,
                        iconColor = roles.onAction,
                    ),
                    modifier = Modifier.testTag(ConversationTags.EDGE),
                ) {
                    if (label == "Talk") {
                        Icon(
                            painterResource(R.drawable.ic_mic),
                            contentDescription = null,
                            tint = roles.onAction,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                    Text(label, style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold), color = roles.onAction)
                }
            }
        },
    ) { spec ->
        item(key = "status", contentType = "status") {
            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .roundSafeItem(this, spec)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(ConversationTags.STATUS),
            ) {
                HermesStatusLabel(
                    status = state.phase.statusKind(),
                    text = state.phase.label(state.toolName),
                )
            }
        }
        when (state.phase) {
            ConversationPhase.LISTENING -> {
                item(key = "waveform", contentType = "waveform") {
                    Waveform(state.levels, roles.action, Modifier.padding(horizontal = roles.spacing.xl))
                }
                item(key = "partial", contentType = "body") {
                    Text(
                        state.partialTranscript.ifEmpty { "Speak now" },
                        textAlign = TextAlign.Center,
                        color = roles.text,
                        style = roles.typography.reading,
                        modifier = Modifier.roundSafeItem(this, spec),
                    )
                }
                item(key = "finish_listening", contentType = "button") {
                    Button(
                        onClick = actions.onFinishListening,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = roles.action,
                            contentColor = roles.onAction,
                        ),
                        contentPadding = buttonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = roles.controls.primary)
                            .transformedHeight(this, spec)
                            .testTag(ConversationTags.EDGE),
                        transformation = rememberSurfaceTransformation(spec),
                        label = {
                            Text(
                                "Finish",
                                style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                            )
                        },
                    )
                }
                item(key = "cancel_listening", contentType = "outlined_button") {
                    OutlinedButton(
                        onClick = actions.onCancelListening,
                        contentPadding = buttonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = roles.controls.primary)
                            .transformedHeight(this, spec)
                            .testTag(ConversationTags.CANCEL_LISTENING),
                        transformation = rememberSurfaceTransformation(spec),
                        icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                        label = { Text("Cancel", style = roles.typography.label, maxLines = 1) },
                    )
                }
            }
            ConversationPhase.ERROR -> {
                item(key = "error_message", contentType = "body") {
                    Text(
                        state.errorMessage ?: "Something went wrong",
                        color = roles.status.error,
                        style = roles.typography.body,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.roundSafeItem(this, spec),
                    )
                }
                if (state.userText.isNotEmpty()) {
                    item(key = "retry", contentType = "button") {
                        Button(
                            onClick = actions.onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = roles.action,
                                contentColor = roles.onAction,
                            ),
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = roles.controls.primary)
                                .transformedHeight(this, spec),
                            transformation = rememberSurfaceTransformation(spec),
                            label = { Text("Try again", style = roles.typography.label) },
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
                state.approvalOutcome?.let { outcome ->
                    item(key = "approval_outcome", contentType = "outcome_card") {
                        ApprovalOutcomeCard(
                            outcome = outcome,
                            modifier = Modifier.transformedHeight(this, spec),
                        )
                    }
                }
                state.statusLine?.takeIf { state.phase != ConversationPhase.DONE || state.responseText.isEmpty() }?.let { line ->
                    item(key = "status_line", contentType = "status_line") {
                        Text(
                            line,
                            style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                            color = roles.secondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.roundSafeItem(this, spec).testTag(ConversationTags.STATUS_LINE),
                        )
                    }
                }
                if (state.userText.isNotEmpty()) {
                    item(key = "prompt", contentType = "header") {
                        ListHeader(
                            modifier = Modifier.transformedHeight(this, spec).testTag(ConversationTags.PROMPT),
                            transformation = rememberSurfaceTransformation(spec),
                        ) {
                            Text(
                                "“${state.userText}”",
                                color = roles.action,
                                style = roles.typography.label,
                                textAlign = TextAlign.Center,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (state.interrupted) {
                    item(key = "resume", contentType = "button") {
                        Button(
                            onClick = actions.onResume,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = roles.action,
                                contentColor = roles.onAction,
                                iconColor = roles.onAction,
                            ),
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = roles.controls.primary)
                                .transformedHeight(this, spec)
                                .testTag(ConversationTags.RESUME),
                            transformation = rememberSurfaceTransformation(spec),
                            icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                            secondaryLabel = { Text("Paused by interruption", style = roles.typography.metadata, maxLines = 1) },
                            label = { Text("Resume", style = roles.typography.label) },
                        )
                    }
                }
                if (displayedResponse.isNotEmpty()) {
                    item(key = "summary", contentType = "summary_card") {
                        TitleCard(
                            onClick = {},
                            colors = CardDefaults.cardColors(containerColor = roles.panel),
                            title = { Text("Hermes", style = roles.typography.metadata, color = roles.secondary) },
                            contentPadding = CardDefaults.ContentPadding.widened(roles.spacing.sm),
                            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(ConversationTags.SUMMARY),
                            transformation = rememberSurfaceTransformation(spec),
                        ) {
                            Text(displayedSummary, style = roles.typography.reading, color = roles.text)
                        }
                    }
                    if (state.sessionId != null) {
                        continueOnPhoneItems(
                            spec = spec,
                            continuingOnPhone = state.continuingOnPhone,
                            handoffStatus = state.handoffStatus,
                            handoffSucceeded = state.handoffSucceeded,
                            onContinueOnPhone = actions.onContinueOnPhone,
                            primaryEmphasis = state.phase == ConversationPhase.DONE,
                        )
                    }
                    if (state.phase == ConversationPhase.DONE && actions.onDone != null) {
                        item(key = "done", contentType = "tonal_button") {
                            FilledTonalButton(
                                onClick = actions.onDone,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = roles.panel,
                                    contentColor = roles.text,
                                ),
                                contentPadding = buttonPadding,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = roles.controls.primary)
                                    .transformedHeight(this, spec)
                                    .testTag(ConversationTags.DONE),
                                transformation = rememberSurfaceTransformation(spec),
                                label = { Text("Done", style = roles.typography.label, maxLines = 1) },
                            )
                        }
                    }
                    item(key = "mute", contentType = "icon_row") {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.roundSafeItem(this, spec),
                        ) {
                            FilledTonalIconButton(
                                onClick = actions.onToggleMute,
                                modifier = Modifier
                                    .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                                    .testTag(ConversationTags.MUTE),
                            ) {
                                Icon(
                                    painterResource(if (state.isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up),
                                    contentDescription = if (state.isMuted) "Unmute replies" else "Mute replies",
                                )
                            }
                        }
                    }
                    if (replyChunks.isNotEmpty()) {
                        itemsIndexed(
                            items = replyChunks,
                            key = { index, _ -> "reply_$index" },
                            contentType = { _, _ -> "reply_chunk" },
                        ) { index, chunk ->
                            Text(
                                chunk,
                                style = roles.typography.body,
                                color = roles.text,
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
                        primaryEmphasis = state.phase == ConversationPhase.DONE,
                    )
                }
            }
        }
    }
}

/**
 * Throttles streaming reply updates on the watch so regex chunking and TransformingLazyColumn
 * re-measurement run at most once per [intervalMs] instead of on every token.
 */
@Composable
private fun rememberThrottledWatchText(
    text: String,
    streaming: Boolean,
    intervalMs: Long = 100L,
): String {
    var rendered by remember { mutableStateOf(text) }
    val latestText by rememberUpdatedState(text)
    if (!streaming && rendered != text) {
        rendered = text
    }
    LaunchedEffect(streaming) {
        if (!streaming) return@LaunchedEffect
        var lastEmitMs = SystemClock.uptimeMillis()
        snapshotFlow { latestText }
            .conflate()
            .collect { candidate ->
                if (candidate == rendered) return@collect
                if (candidate.isEmpty()) {
                    rendered = ""
                    lastEmitMs = SystemClock.uptimeMillis()
                } else {
                    val now = SystemClock.uptimeMillis()
                    val remaining = intervalMs - (now - lastEmitMs)
                    if (remaining > 0L) delay(remaining)
                    rendered = latestText
                    lastEmitMs = SystemClock.uptimeMillis()
                }
            }
    }
    return if (streaming) rendered else text
}

internal fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope.continueOnPhoneItems(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    continuingOnPhone: Boolean,
    handoffStatus: String?,
    handoffSucceeded: Boolean,
    onContinueOnPhone: () -> Unit,
    buttonTag: String = ConversationTags.CONTINUE_ON_PHONE,
    statusTag: String = ConversationTags.HANDOFF_STATUS,
    primaryEmphasis: Boolean = false,
) {
    item(key = "continue_on_phone", contentType = if (primaryEmphasis) "button" else "outlined_button") {
        val roles = HermesTheme.roles
        val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
        val labelText = if (continuingOnPhone) "Sending to phone…" else "Continue on phone"
        if (primaryEmphasis) {
            Button(
                onClick = onContinueOnPhone,
                enabled = !continuingOnPhone,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(buttonTag),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                label = {
                    Text(
                        labelText,
                        style = roles.typography.label.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        } else {
            OutlinedButton(
                onClick = onContinueOnPhone,
                enabled = !continuingOnPhone,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(buttonTag),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                label = {
                    Text(
                        labelText,
                        style = roles.typography.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
    handoffStatus?.let { status ->
        item(key = "handoff_status", contentType = "handoff_status") {
            val roles = HermesTheme.roles
            Text(
                status,
                style = roles.typography.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                color = if (handoffSucceeded) roles.status.readyForReview else roles.status.error,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .roundSafeItem(this, spec)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(statusTag),
            )
        }
    }
}

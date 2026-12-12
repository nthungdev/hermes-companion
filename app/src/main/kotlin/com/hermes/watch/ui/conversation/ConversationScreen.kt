package com.hermes.watch.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.Waveform

object ConversationTags {
    const val STATUS = "conversation_status"
    const val SUMMARY = "conversation_summary"
    const val EDGE = "conversation_edge"
    const val RESUME = "conversation_resume"
    const val MUTE = "conversation_mute"
}

data class ConversationActions(
    val onTalk: () -> Unit = {},
    val onFinishListening: () -> Unit = {},
    val onCancelTurn: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onToggleMute: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onRetry: () -> Unit = {},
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
            StatusPill(state.phase.label(state.toolName), active = busy || state.phase == ConversationPhase.LISTENING)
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
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    )
                }
            }
            ConversationPhase.ERROR -> {
                item {
                    Text(
                        state.errorMessage ?: "Something went wrong",
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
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
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        )
                    }
                }
                if (state.userText.isNotEmpty()) {
                    item {
                        Text(
                            "“${state.userText}”",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        )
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
                            modifier = Modifier.fillMaxWidth(),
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
                    if (state.responseText.trim() != state.summary) {
                        item {
                            Text(
                                state.responseText,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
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

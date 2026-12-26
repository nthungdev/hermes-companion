package com.hermes.watch.ui.conversation

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.R
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TranscriptMessage.Speaker
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesTheme

@Composable
internal fun TranscriptScreen(
    state: TranscriptState,
    statusLine: String?,
    canContinueOnPhone: Boolean = false,
    continuingOnPhone: Boolean = false,
    handoffStatus: String? = null,
    handoffSucceeded: Boolean = false,
    onTalk: () -> Unit,
    onContinueOnPhone: () -> Unit = {},
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val transcript = (state as? TranscriptState.Loaded)?.transcript
    val rows = remember(transcript) { transcriptRows(transcript?.messages.orEmpty()) }
    val status = when (state) {
        TranscriptState.Loading -> "Loading transcript…"
        TranscriptState.Unavailable -> "Transcript unavailable"
        TranscriptState.Error -> "Couldn't load transcript"
        is TranscriptState.Loaded -> when {
            state.transcript.hasOlderMessages && rows.isEmpty() -> "No text in recent history"
            rows.isEmpty() -> "No messages yet"
            state.transcript.hasOlderMessages -> "Showing recent history"
            else -> null
        }
    }
    val bottomTalk: (@Composable BoxScope.() -> Unit)? =
        if (rows.size <= 2) null else {
            {
                EdgeButton(
                    onClick = onTalk,
                    buttonSize = EdgeButtonSize.Medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = roles.action,
                        contentColor = roles.onAction,
                    ),
                ) {
                    Text("Talk", style = roles.typography.label, color = roles.onAction)
                }
            }
        }

    ScreenList(edgeButton = bottomTalk) { spec ->
        item(key = "talk", contentType = "button") {
            Button(
                onClick = onTalk,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(painterResource(R.drawable.ic_mic), contentDescription = null) },
                label = { Text("Talk", style = roles.typography.label) },
            )
        }
        if (canContinueOnPhone) {
            continueOnPhoneItems(
                spec = spec,
                continuingOnPhone = continuingOnPhone,
                handoffStatus = handoffStatus,
                handoffSucceeded = handoffSucceeded,
                onContinueOnPhone = onContinueOnPhone,
            )
        }
        for (message in listOfNotNull(statusLine, status)) {
            item {
                Text(
                    text = message,
                    style = roles.typography.body,
                    color = roles.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        itemsIndexed(
            items = rows,
            key = { index, _ -> "row_$index" },
            contentType = { _, row -> if (row.speaker != null) "turn_start" else "turn_chunk" },
        ) { _, row ->
            Column(Modifier.roundSafeItem(this, spec)) {
                row.speaker?.let { speaker ->
                    Text(
                        text = if (speaker == Speaker.USER) "You" else "Hermes",
                        style = roles.typography.metadata,
                        color = roles.action,
                    )
                }
                Text(row.text, style = roles.typography.body, color = roles.text)
            }
        }
    }
}

private fun transcriptRows(messages: List<TranscriptMessage>): List<TranscriptRow> = buildList {
    for (message in messages) {
        val chunks = ReplyChunks.split(message.text)
        for ((index, chunk) in chunks.withIndex()) {
            val speaker = if (index == 0) message.speaker else null
            add(TranscriptRow(speaker, chunk))
        }
    }
}

private data class TranscriptRow(val speaker: Speaker?, val text: String)

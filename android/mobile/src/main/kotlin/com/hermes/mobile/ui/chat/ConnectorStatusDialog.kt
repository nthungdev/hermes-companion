package com.hermes.mobile.ui.chat

import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConnector

/**
 * What the chat's session reports about each connector. It only reads: there is no control to connect,
 * authorize or remove an account.
 */
@Composable
internal fun ConnectorStatusDialog(
    state: ChatConnectorsState,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    ChatListDialog(
        title = "Connectors",
        description = "Status for this chat. To connect or change an account, use Hermes.",
        closeLabel = "Close connector status",
        tag = "connector-status",
        roles = roles,
        onDismiss = onDismiss,
    ) {
        when {
            state.phase == ConnectorsPhase.LOADING ->
                item { LoadingNote("Loading connectors", "connectors-loading", roles, reduceMotion) }
            state.phase == ConnectorsPhase.ERROR ->
                item { RetryNote("Couldn't load connectors.", "connectors-error", "connectors-retry", roles, onRetry) }
            state.phase == ConnectorsPhase.DENIED ->
                item { PaddedNote("This sign-in isn't allowed to see connectors.", roles, "connectors-denied") }
            state.phase == ConnectorsPhase.UNAVAILABLE ->
                item { PaddedNote("This gateway doesn't report connectors.", roles, "connectors-unavailable") }
            state.off -> item { PaddedNote("Connectors aren't available in this chat.", roles, "connectors-off") }
            state.connectors.isEmpty() && state.hidden == 0 ->
                item { PaddedNote("The gateway listed no connectors for this chat.", roles, "connectors-empty") }
            else -> {
                // Above the rows, so a long list does not bury it.
                if (state.hidden > 0) item { PaddedNote(hiddenText(state.hidden), roles, "connectors-hidden") }
                items(state.connectors, key = GatewayConnector::name) { ConnectorRow(it, roles) }
            }
        }
    }
}

/** Focusable so a keyboard can scroll the list. It has no action. */
@Composable
private fun ConnectorRow(connector: GatewayConnector, roles: HermesRoles) {
    val (label, kind) = statusText(connector.status)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.sm)
            .heightIn(min = roles.controls.target)
            .hermesFocusRing(focused, roles.focusRing, RoundedCornerShape(roles.radii.row))
            .focusable(interactionSource = interactionSource)
            .clearAndSetSemantics {
                contentDescription = "${connector.name}, $label"
                testTag = "connector-row-${connector.name}"
            }
            // With the padding outside the ring, names line up with the title.
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.sm),
        verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
    ) {
        // Stacked, so a long name and large text never squeeze the status.
        Text(text = connector.name, style = roles.typography.body, color = roles.text)
        HermesStatusLabel(status = kind, text = label, roles = roles)
    }
}

private fun hiddenText(count: Int): String = if (count == 1) {
    "1 connector isn't shown because its name has an unexpected format."
} else {
    "$count connectors aren't shown because their names have an unexpected format."
}

private fun statusText(status: ConnectorStatus): Pair<String, HermesStatusKind> = when (status) {
    ConnectorStatus.CONNECTED -> "Connected" to HermesStatusKind.ReadyForReview
    ConnectorStatus.PENDING -> "Pending" to HermesStatusKind.Working
    ConnectorStatus.EXPIRED -> "Expired" to HermesStatusKind.Error
    ConnectorStatus.FAILED -> "Failed" to HermesStatusKind.Error
    ConnectorStatus.NOT_CONNECTED -> "Not connected" to HermesStatusKind.OnHold
    ConnectorStatus.TURNED_OFF -> "Turned off" to HermesStatusKind.OnHold
    ConnectorStatus.UNKNOWN -> "Unknown" to HermesStatusKind.OnHold
}

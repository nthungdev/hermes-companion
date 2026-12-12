package com.hermes.watch.ui.common

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.TransportMode

/** What the home screen chip says about the gateway link. */
sealed interface ConnectionBadge {
    val label: String

    data object NotConfigured : ConnectionBadge {
        override val label = "Set up gateway"
    }

    data object Connecting : ConnectionBadge {
        override val label = "Connecting…"
    }

    data object WebSocket : ConnectionBadge {
        override val label = "Connected via WebSocket"
    }

    /** HTTP/SSE fallback: works, but tool approvals cannot be answered from the watch. */
    data object HttpApprovalsOff : ConnectionBadge {
        override val label = "HTTP · Approvals off"
    }

    data class Offline(val reason: String?) : ConnectionBadge {
        override val label = "Offline"
    }

    companion object {
        fun from(state: ConnectionState, configured: Boolean): ConnectionBadge = when (state) {
            is ConnectionState.Connected ->
                if (state.mode == TransportMode.WEBSOCKET_RPC && state.approvalsSupported) WebSocket else HttpApprovalsOff
            ConnectionState.Connecting, is ConnectionState.Reconnecting -> Connecting
            is ConnectionState.Failed -> if (configured) Offline(state.reason) else NotConfigured
            ConnectionState.Disconnected -> if (configured) Offline(null) else NotConfigured
        }
    }
}

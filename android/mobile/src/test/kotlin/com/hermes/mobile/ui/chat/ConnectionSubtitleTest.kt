package com.hermes.mobile.ui.chat

import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayCompatibility
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionSubtitleTest {
    private fun connected(compatibility: GatewayCompatibility?) =
        ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), approvalsSupported = true, compatibility = compatibility)

    @Test
    fun supportedGatewayHasNoVersionNote() {
        assertEquals(
            "WebSocket RPC (approvals on)",
            buildConnectionSubtitle(connected(GatewayCompatibility.Supported("1.0.3")), demoMode = false),
        )
    }

    @Test
    fun newerGatewayAddsAVersionNote() {
        assertEquals(
            "WebSocket RPC (approvals on) · untested gateway version",
            buildConnectionSubtitle(connected(GatewayCompatibility.Newer("1.0.5")), demoMode = false),
        )
    }

    @Test
    fun refusedGatewayShowsTheReason() {
        val refused = GatewayCompatibility.Unsupported("2.0.0", null, GatewayCompatibility.Unsupported.Reason.NEW_MAJOR)
        assertEquals(
            "Connection failed: ${refused.message}",
            buildConnectionSubtitle(ConnectionState.Failed(refused.message, unsupportedGateway = true), demoMode = false),
        )
    }
}

package com.hermes.mobile.ui.chat

import com.hermes.mobile.data.ConnectorAccess
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileConnectors
import com.hermes.mobile.data.connectorAccessFor
import com.hermes.mobile.testing.FakeConnectorClient
import com.hermes.mobile.testing.mixedConnectors
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatConnectorsTest {
    private val profile = GatewayProfileScope(false, "studio", "https://studio.example.com", null)

    private fun one(name: String, status: ConnectorStatus = ConnectorStatus.CONNECTED) =
        GatewayOpResult.Ok(SessionConnectorStatus(true, listOf(GatewayConnector(name, status))))

    private inner class Source : MobileConnectors {
        val access = MutableStateFlow<ConnectorAccess?>(null)
        val session = MutableStateFlow<String?>("session-1")
        override val connectorAccess = access
        var answer: GatewayOpResult<SessionConnectorStatus> = one("gmail")
        var failure: Exception? = null
        var hold: CompletableDeferred<Unit>? = null
        val asked = mutableListOf<String>()

        override suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> {
            asked += sessionId
            val result = answer
            // Answers even after the caller gave up, as a late gateway reply would.
            hold?.let { gate -> withContext(NonCancellable) { gate.await() } }
            failure?.let { throw it }
            return result
        }
    }

    private fun holder(test: suspend TestScope.(Source, ChatConnectors) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val source = Source()
        test(source, ChatConnectors(backgroundScope, source, source.session))
    }

    private fun access(connection: Long = 1) = ConnectorAccess(profile, connection)

    @Test
    fun onlyAWebSocketConnectionThatAdvertisesTheListGivesAccess() {
        val client = FakeConnectorClient()
        fun of(state: ConnectionState) = connectorAccessFor(profile, 1, state)

        assertNotNull(of(client.connected()))
        assertNull(of(ConnectionState.Disconnected))
        assertNull(of(ConnectionState.Reconnecting(1, null)))
        client.capabilities = setOf("connectors.connect", "skills.manage.list")
        assertNull(of(client.connected()))
        client.capabilities = setOf("connectors.list")
        client.mode = TransportMode.HTTP_SSE
        assertNull(of(client.connected()))
    }

    @Test
    fun withoutAccessOrASessionNothingOpensOrIsAsked() = holder { source, connectors ->
        connectors.open()
        assertFalse(connectors.state.value.open)
        source.access.value = access()
        for (none in listOf(null, " ")) {
            source.session.value = none
            connectors.open()
            assertFalse(connectors.state.value.open)
            assertTrue(connectorOptions(connectors.state.value) {}.isEmpty())
        }
        assertTrue(source.asked.isEmpty())
    }

    @Test
    fun openingAsksForTheChatsSessionAndReadsAgainEachTime() = holder { source, connectors ->
        source.access.value = access()
        assertEquals("Connector status", connectorOptions(connectors.state.value) {}.single().label)
        assertTrue(source.asked.isEmpty())

        source.answer = GatewayOpResult.Ok(SessionConnectorStatus(true, mixedConnectors))
        source.hold = CompletableDeferred()
        connectors.open()
        connectors.open()
        assertEquals(ConnectorsPhase.LOADING, connectors.state.value.phase)
        source.hold!!.complete(Unit)
        assertEquals(ConnectorsPhase.LOADED, connectors.state.value.phase)
        assertEquals(
            listOf("gmail", "slack", "google-calendar", "github", "notion", "linear", "dropbox"),
            connectors.state.value.connectors.map { it.name },
        )
        assertEquals(listOf("session-1"), source.asked)

        connectors.close()
        assertTrue(connectors.state.value.connectors.isEmpty())
        source.hold = null
        source.answer = GatewayOpResult.Ok(SessionConnectorStatus(false, emptyList()))
        connectors.open()
        assertTrue(connectors.state.value.off)
        assertEquals(listOf("session-1", "session-1"), source.asked)
    }

    @Test
    fun theHiddenCountLastsOnlyAsLongAsItsList() = holder { source, connectors ->
        source.access.value = access()
        source.answer = GatewayOpResult.Ok(SessionConnectorStatus(true, emptyList(), hidden = 2))
        connectors.open()
        assertEquals(2, connectors.state.value.hidden)
        connectors.close()
        assertEquals(0, connectors.state.value.hidden)
    }

    @Test
    fun failuresCanBeRetried() = holder { source, connectors ->
        source.access.value = access()
        source.answer = GatewayOpResult.Failed("timed out")
        connectors.open()
        assertEquals(ConnectorsPhase.ERROR, connectors.state.value.phase)

        source.answer = GatewayOpResult.Malformed
        connectors.retry()
        assertEquals(ConnectorsPhase.ERROR, connectors.state.value.phase)

        source.failure = IllegalStateException("The gateway profile changed")
        connectors.retry()
        assertEquals(ConnectorsPhase.ERROR, connectors.state.value.phase)

        source.failure = null
        source.answer = one("gmail")
        connectors.retry()
        assertEquals(ConnectorsPhase.LOADED, connectors.state.value.phase)
        // A loaded list has nothing to retry.
        connectors.retry()
        assertEquals(4, source.asked.size)
    }

    @Test
    fun aRefusalHidesTheControlUntilTheNextConnection() {
        listOf(
            GatewayOpResult.Denied to ConnectorsPhase.DENIED,
            GatewayOpResult.Unavailable to ConnectorsPhase.UNAVAILABLE,
        ).forEach { (answer, phase) ->
            holder { source, connectors ->
                source.access.value = access()
                source.answer = answer
                connectors.open()
                // The open list says why. The menu row is gone.
                assertEquals(phase, connectors.state.value.phase)
                assertFalse(connectors.state.value.available)
                connectors.close()
                connectors.open()
                assertFalse(connectors.state.value.open)
                source.session.value = "session-2"
                assertFalse(connectors.state.value.available)

                source.access.value = access(connection = 2)
                assertTrue(connectors.state.value.available)
                // The same client reconnecting is a new connection too.
                connectors.open()
                source.access.value = null
                source.access.value = access(connection = 2)
                assertTrue(connectors.state.value.available)
            }
        }
    }

    @Test
    fun aSessionOrConnectionChangeDropsTheListAndLateAnswers() {
        val changes = listOf<Pair<String, (Source, ChatConnectors) -> Unit>>(
            "session" to { source, _ -> source.session.value = "session-2" },
            "new chat" to { source, _ -> source.session.value = null },
            "same session reopened" to { _, connectors -> connectors.reset() },
            "close" to { _, connectors -> connectors.close() },
            "disconnect" to { source, _ -> source.access.value = null },
            "reconnect" to { source, _ -> source.access.value = access(connection = 2) },
            "profile" to { source, _ ->
                source.access.value =
                    ConnectorAccess(profile.copy(profileId = "homelab", gatewayUrl = "https://home.example.com"), 2)
            },
        )
        changes.forEach { (name, change) ->
            holder { source, connectors ->
                source.access.value = access()
                val gate = CompletableDeferred<Unit>()
                source.hold = gate
                connectors.open()
                change(source, connectors)
                assertFalse(name, connectors.state.value.open)
                gate.complete(Unit)
                assertFalse(name, connectors.state.value.open)
                assertTrue(name, connectors.state.value.connectors.isEmpty())
                assertEquals(
                    name,
                    source.access.value != null && source.session.value != null,
                    connectors.state.value.available,
                )
            }
        }
    }

    @Test
    fun aLateAnswerForTheLastSessionNeverReplacesTheNewOne() = holder { source, connectors ->
        source.access.value = access()
        val gate = CompletableDeferred<Unit>()
        source.hold = gate
        source.answer = one("stale")
        connectors.open()
        source.session.value = "session-2"
        source.hold = null
        source.answer = one("fresh")
        connectors.open()
        gate.complete(Unit)
        assertEquals(listOf("fresh"), connectors.state.value.connectors.map { it.name })
        assertEquals(listOf("session-1", "session-2"), source.asked)
    }
}

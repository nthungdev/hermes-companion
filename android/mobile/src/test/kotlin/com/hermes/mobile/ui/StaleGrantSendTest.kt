package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.auth.NativeCredentials
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.data.MobileConfig
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.auth.NativeAuthClient
import com.hermes.watch.protocol.transport.TransportTimings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.Executors
import kotlin.system.measureTimeMillis

@OptIn(ExperimentalCoroutinesApi::class)
class StaleGrantSendTest {
    @Test fun coldSend() = checkSend(reconnecting = false)

    @Test fun sendDuringReconnectBackoff() = checkSend(reconnecting = true)

    private fun checkSend(reconnecting: Boolean) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
            Dispatchers.setMain(main)
            try {
                runBlocking(main) {
                    MockWebServer().use { server ->
                        val scope = CoroutineScope(main + SupervisorJob())
                        val url = server.url("/").toString()
                        val config = FakeMobileConfigStore(MobileConfig(gatewayUrl = url), "static-key")
                        val grants = InMemoryNativeGrantStore()
                        val id = MobileSettingsState.DEFAULT_PROFILE_ID
                        grants.save(id, url, fakeTokens())
                        val http = DefaultHermesGatewayClient.defaultHttpClient()
                        val credentials = NativeCredentials(grants, refresherFor = { NativeAuthClient(it, http) })
                        val client = DefaultHermesGatewayClient(
                            http, scope, timings = TransportTimings(reconnectBaseDelayMs = 20_000),
                        )
                        val manager = MobileGatewayManager(config, client, { client }, client, scope, credentials)
                        val chat = ChatViewModel(manager, config)
                        try {
                            server.enqueue(MockResponse().setBody("""{"version":"1.0.3","auth_flows":["native_pkce"]}"""))
                            if (reconnecting) withTimeout(5000) {
                                val socket = CompletableDeferred<WebSocket>()
                                server.enqueue(MockResponse().setBody("""{"ticket":"first"}"""))
                                server.enqueue(MockResponse().withWebSocketUpgrade(handshake(socket)))
                                check(manager.ensureConnected().isSuccess)
                                socket.await().close(1000, "Restart")
                                chat.state.first { it.connectionState is ConnectionState.Reconnecting }
                            }
                            server.enqueue(MockResponse().setResponseCode(401))
                            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"session_expired"}"""))
                            val elapsed = measureTimeMillis {
                                withTimeout(2_000) {
                                    chat.sendPrompt("Hello")
                                    chat.state.first { it.messages.isNotEmpty() && !it.isTurnActive && it.connectionState is ConnectionState.Failed }
                                }
                            }
                            println("First send with reconnecting=$reconnecting took ${elapsed}ms")
                            assertEquals(MobileGatewayManager.SESSION_ENDED, chat.state.value.connectionState)
                            assertEquals(MobileGatewayManager.SESSION_ENDED.reason, chat.state.value.errorMessage)
                            assertNull(chat.state.value.liveTurn)
                            assertEquals(NativeSignInStatus.SignInRequired, grants.snapshot()[id])
                            val requests = List(server.requestCount) { server.takeRequest() }
                            assertEquals(if (reconnecting) 5 else 3, requests.size)
                            val ticket = requests[requests.lastIndex - 1]
                            assertEquals("/api/auth/ws-ticket", ticket.path)
                            assertEquals("Bearer fake-access-1", ticket.getHeader("Authorization"))
                            assertEquals("/auth/native/refresh", requests.last().path)
                            assertNull(requests.last().getHeader("Authorization"))
                        } finally {
                            chat.viewModelScope.cancel()
                            client.disconnect()
                            scope.cancel()
                        }
                    }
                }
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    private fun handshake(socket: CompletableDeferred<WebSocket>) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket.complete(webSocket)
            webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val id = Json.parseToJsonElement(text).jsonObject["id"]
            webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":{"server_requests":[],"capabilities":[]}}""")
        }
    }
}

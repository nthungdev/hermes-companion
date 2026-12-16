package com.hermes.watch.protocol

import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.rpc.RpcInbound
import com.hermes.watch.protocol.sse.SseEvent
import com.hermes.watch.protocol.sse.SseParser
import com.hermes.watch.protocol.transport.TransportTimings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilitiesTest {
    private val token = "sk-live-abcdef123456"

    @Test
    fun configToStringNeverContainsToken() {
        val text = GatewayConfig("https://h.example", token = token).toString()
        assertFalse(text.contains(token))
        assertTrue(text.contains("token=***"))
        assertTrue(GatewayConfig("https://h.example").toString().contains("token=null"))
    }

    @Test
    fun redactMasksTokenBearerAndTicket() {
        val text = Redaction.redact(
            "failed $token Authorization: Bearer other-secret url wss://h/api/ws?ticket=tk-1&x=1",
            token,
        )
        assertFalse(text.contains(token))
        assertFalse(text.contains("other-secret"))
        assertFalse(text.contains("tk-1"))
        assertTrue(text.contains("Bearer ***"))
        assertTrue(text.contains("?ticket=***&x=1"))
    }

    @Test
    fun normalizeBaseHandlesSlashesAndSchemes() {
        assertEquals("https://h.example", GatewayUrls.normalizeBase(" https://h.example/// "))
        assertEquals("https://h.example", GatewayUrls.normalizeBase("h.example"))
        assertEquals("http://nas:8642/hermes", GatewayUrls.normalizeBase("ws://nas:8642/hermes/"))
        assertEquals("https://h.example", GatewayUrls.normalizeBase("wss://h.example"))
    }

    @Test
    fun webSocketUrlMapsScheme() {
        assertEquals("wss://h.example/api/ws", GatewayUrls.toWebSocketUrl("https://h.example/"))
        assertEquals("ws://nas:8642/api/ws", GatewayUrls.toWebSocketUrl("http://nas:8642"))
        assertEquals("ws://nas:8642/base/api/ws", GatewayUrls.toWebSocketUrl("http://nas:8642/base/"))
    }

    @Test
    fun resolveKeepsAbsoluteUrls() {
        assertEquals("https://auth.example/ticket", GatewayUrls.resolve("https://h.example", "https://auth.example/ticket/"))
        assertEquals("https://h.example/api/auth/ws-ticket", GatewayUrls.resolve("https://h.example/", "api/auth/ws-ticket"))
    }

    @Test
    fun backoffDoublesUpToCap() {
        val t = TransportTimings(reconnectBaseDelayMs = 1_000, reconnectMaxDelayMs = 30_000)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (1..7).map(t::backoffDelay))
        assertEquals(30_000L, t.backoffDelay(500))
    }

    @Test
    fun sseParserHandlesChunksCommentsAndMultilineData() {
        val events = mutableListOf<SseEvent>()
        val parser = SseParser { events += it }
        parser.feedChunk(": keepalive\r\n\r\nevent: assistant.del")
        parser.feedChunk("ta\r\ndata: {\"delta\":\"a\"}\r\n\r\ndata:line1\ndata: line2\n")
        parser.finish()
        assertEquals(
            listOf(SseEvent("assistant.delta", "{\"delta\":\"a\"}"), SseEvent("message", "line1\nline2")),
            events,
        )
    }

    @Test
    fun jsonRpcDecodeClassifiesFrames() {
        assertTrue(JsonRpcCodec.decode("""{"jsonrpc":"2.0","id":1,"result":{}}""") is RpcInbound.Response)
        assertTrue(JsonRpcCodec.decode("""{"jsonrpc":"2.0","method":"turn.event","params":{}}""") is RpcInbound.Notification)
        assertTrue(JsonRpcCodec.decode("""{"jsonrpc":"2.0","id":"x","method":"approval.request"}""") is RpcInbound.Request)
        val error = JsonRpcCodec.decode("""{"jsonrpc":"2.0","id":2,"error":{"code":-1,"message":"no"}}""") as RpcInbound.Response
        assertEquals("no", error.error?.message)
        assertTrue(JsonRpcCodec.decode("[1]") is RpcInbound.Malformed)
    }

    @Test
    fun ticketPathMapsOnlyTheLegacyRelativePath() {
        assertEquals("/api/auth/ws-ticket", GatewayUrls.DEFAULT_TICKET_PATH)
        assertEquals("/api/auth/ws-ticket", GatewayUrls.ticketPath("/api/ws/ticket"))
        assertEquals("/api/auth/ws-ticket", GatewayUrls.ticketPath(" api/ws/ticket/ "))
        assertEquals("/api/auth/ws-ticket", GatewayUrls.ticketPath("/api/auth/ws-ticket"))
        assertEquals("/custom/ticket", GatewayUrls.ticketPath("/custom/ticket"))
        assertEquals("https://h.example/api/auth/ws-ticket", GatewayUrls.ticketPath("https://h.example/api/ws/ticket"))
        assertEquals("https://h.example:8443/api/auth/ws-ticket", GatewayUrls.ticketPath("https://h.example:8443/api/ws/ticket/"))
        assertEquals("https://h.example/api/ws/ticket?x=1", GatewayUrls.ticketPath("https://h.example/api/ws/ticket?x=1"))
        assertEquals("https://h.example/other/ticket", GatewayUrls.ticketPath("https://h.example/other/ticket"))
    }

    @Test
    fun authFailureIsNeverFallbackEligible() {
        val e = GatewayException("rejected", httpCode = 401, fallbackEligible = true, authFailed = true)
        assertFalse(e.fallbackEligible)
        assertTrue(GatewayException("absent", httpCode = 404, fallbackEligible = true).fallbackEligible)
    }
}

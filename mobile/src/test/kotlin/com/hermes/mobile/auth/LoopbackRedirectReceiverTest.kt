package com.hermes.mobile.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.testing.FakeBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.net.ConnectException
import java.net.Socket

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class LoopbackRedirectReceiverTest {
    private val state = "fake-state-123"

    private fun receive(
        receiver: LoopbackRedirectReceiver = LoopbackRedirectReceiver(state),
        browser: (LoopbackRedirectReceiver) -> FakeBrowser.Reply?,
    ): Pair<LoopbackResult, FakeBrowser.Reply?> = runBlocking(Dispatchers.IO) {
        val result = async { receiver.await() }
        val reply = browser(receiver)
        withTimeout(10_000) { result.await() } to reply
    }

    @Test
    fun goodStateReturnsCodeAndTellsUserToReturn() {
        val receiver = LoopbackRedirectReceiver(state)
        assertTrue(receiver.redirectUri.matches(Regex("http://127\\.0\\.0\\.1:\\d+/cb")))
        val (result, reply) = receive(receiver) { FakeBrowser.get(it.port, "/cb?code=fake-code-%2B1&state=$state") }

        assertEquals("fake-code-+1", (result as LoopbackResult.Code).code)
        assertEquals(200, reply!!.status)
        assertTrue(reply.body.contains("Return to Hermes"))
        assertFalse("the page must not echo the code", reply.body.contains("fake-code"))
        assertListenerClosed(receiver.port)
    }

    @Test
    fun badStateIsRejected() {
        val (result, reply) = receive { FakeBrowser.get(it.port, "/cb?code=fake-code&state=other-state") }

        assertEquals(LoopbackResult.Rejected("State mismatch"), result)
        assertEquals(400, reply!!.status)
    }

    @Test
    fun missingStateIsRejected() {
        val (result, _) = receive { FakeBrowser.get(it.port, "/cb?code=fake-code") }

        assertEquals(LoopbackResult.Rejected("State mismatch"), result)
    }

    @Test
    fun wrongPathIsRejected() {
        val (result, reply) = receive { FakeBrowser.get(it.port, "/favicon.ico?code=fake-code&state=$state") }

        assertEquals(LoopbackResult.Rejected("Unexpected path"), result)
        assertEquals(400, reply!!.status)
    }

    @Test
    fun postIsRejected() {
        val (result, _) = receive {
            FakeBrowser.raw(it.port, "POST /cb?code=fake-code&state=$state HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n")
        }

        assertTrue(result is LoopbackResult.Rejected)
    }

    @Test
    fun gatewayErrorIsRejectedWithoutCode() {
        val (result, _) = receive { FakeBrowser.get(it.port, "/cb?error=access_denied&state=$state") }

        assertEquals(LoopbackResult.Rejected("Gateway refused sign-in: access_denied"), result)
    }

    @Test
    fun repeatedParameterIsRejected() {
        val (result, _) = receive { FakeBrowser.get(it.port, "/cb?code=a&code=b&state=$state") }

        assertEquals(LoopbackResult.Rejected("Malformed query"), result)
    }

    @Test
    fun headersOverTheCapAreRejected() {
        val receiver = LoopbackRedirectReceiver(state, maxHeaderBytes = 1024)
        val (result, reply) = receive(receiver) {
            // The listener stops reading at the cap, so the socket may be reset before the reply is read.
            runCatching { FakeBrowser.get(it.port, "/cb?code=fake-code&state=$state", "X-Filler: ${"a".repeat(2048)}\r\n") }.getOrNull()
        }

        assertEquals(LoopbackResult.Rejected("Request headers are larger than 1024 bytes"), result)
        reply?.let { assertEquals(431, it.status) }
    }

    @Test
    fun silentPreconnectDoesNotCountAsTheOneRequest() {
        val (result, reply) = receive { receiver ->
            Socket("127.0.0.1", receiver.port).close()
            FakeBrowser.get(receiver.port, "/cb?code=fake-code&state=$state")
        }

        assertTrue(result is LoopbackResult.Code)
        assertEquals(200, reply!!.status)
    }

    @Test
    fun tricklingClientIsDroppedAndTheRealRedirectStillArrives() {
        val receiver = LoopbackRedirectReceiver(state, headDeadlineMs = 300)
        val (result, reply) = receive(receiver) { r ->
            Socket("127.0.0.1", r.port).use { slow ->
                // One byte at a time, never finishing the head: it must not hold the listener.
                val out = slow.getOutputStream()
                // The listener drops it after the deadline, so later writes may fail.
                runCatching {
                    repeat(5) {
                        out.write('G'.code)
                        out.flush()
                        Thread.sleep(100)
                    }
                }
                FakeBrowser.get(r.port, "/cb?code=fake-code&state=$state")
            }
        }

        assertTrue(result is LoopbackResult.Code)
        assertEquals(200, reply!!.status)
    }

    @Test
    fun unexpectedFailureStillResumesTheCaller() {
        var calls = 0
        val receiver = LoopbackRedirectReceiver(state, clock = { if (++calls > 1) error("boom") else 0L })
        val (result, _) = receive(receiver) { null }

        assertEquals(LoopbackResult.Rejected("Listener failed: IllegalStateException"), result)
        assertListenerClosed(receiver.port)
    }

    @Test
    fun timesOutWhenNoRequestArrives() {
        val receiver = LoopbackRedirectReceiver(state, timeoutMs = 300)
        val (result, _) = receive(receiver) { null }

        assertEquals(LoopbackResult.TimedOut, result)
        assertListenerClosed(receiver.port)
    }

    @Test
    fun closeEndsTheWait() {
        val receiver = LoopbackRedirectReceiver(state)
        val (result, _) = receive(receiver) {
            Thread.sleep(100)
            it.close()
            null
        }

        assertEquals(LoopbackResult.Closed, result)
    }

    @Test
    fun defaultsMatchTheDesign() {
        assertEquals(600_000L, LoopbackRedirectReceiver.DEFAULT_TIMEOUT_MS)
        assertEquals(64 * 1024, LoopbackRedirectReceiver.DEFAULT_MAX_HEADER_BYTES)
    }

    private fun assertListenerClosed(port: Int) {
        val refused = try {
            Socket("127.0.0.1", port).close()
            false
        } catch (_: ConnectException) {
            true
        }
        assertTrue("listener on $port should be closed", refused)
    }
}

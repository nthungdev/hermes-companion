package com.hermes.watch.protocol

import com.hermes.watch.protocol.auth.NativeAuthClient
import com.hermes.watch.protocol.transport.TransportTimings
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.BufferedSource
import okio.ForwardingSource
import okio.Buffer
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Verifies that HTTP response body reads and closes never run on the caller's thread,
 * matching Android's StrictMode NetworkOnMainThreadException guard when called from Dispatchers.Main.
 */
class OffMainThreadIoTest {
    private lateinit var server: MockWebServer
    private val fakeMainExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, FAKE_MAIN_THREAD)
    }
    private val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        fakeMainExecutor.shutdownNow()
    }

    private fun guardedClient(): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(MainThreadBodyReadGuard())
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test
    fun statusProbeReadsBodyOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"version":"1.1.1","auth_flows":["basic"]}""")
                .setBodyDelay(15, TimeUnit.MILLISECONDS),
        )
        val probe = GatewayStatusProbe(guardedClient(), timeoutMs = 5_000L)
        val status = probe.fetch(server.url("/").toString())
        assertEquals("1.1.1", status?.version)
    }

    @Test
    fun httpSseConnectListAndCreateReadBodiesOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/status" ->
                    MockResponse().setResponseCode(404)
                request.path == "/health" ->
                    MockResponse().setResponseCode(200).setBody("""{"version":"1.1.1","platform":"hermes-api-server"}""")
                        .setBodyDelay(10, TimeUnit.MILLISECONDS)
                request.path == "/v1/models" ->
                    MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"hermes-1"}]}""")
                        .setBodyDelay(10, TimeUnit.MILLISECONDS)
                request.path?.startsWith("/api/sessions?") == true ->
                    MockResponse().setResponseCode(200).setBody("""{"sessions":[{"id":"s1","title":"Test"}]}""")
                        .setBodyDelay(10, TimeUnit.MILLISECONDS)
                request.path == "/api/sessions" && request.method == "POST" ->
                    MockResponse().setResponseCode(201).setBody("""{"id":"s2"}""")
                        .setBodyDelay(10, TimeUnit.MILLISECONDS)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val client = DefaultHermesGatewayClient(
            httpClient = guardedClient(),
            timings = TransportTimings(handshakeTimeoutMs = 5_000L),
        )
        try {
            val connected = client.connect(
                GatewayConfig(
                    baseUrl = server.url("/").toString(),
                    token = "test-token",
                    forceMode = TransportMode.HTTP_SSE,
                ),
            )
            assertTrue("Expected HTTP/SSE connect success, got $connected", connected.isSuccess)
            assertEquals(1, client.listSessions(10).size)
            assertTrue(client.createSession("Demo").isNotBlank())
        } finally {
            client.disconnect()
        }
    }

    @Test
    fun healthCheckAndTicketFetchReadBodiesOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/health" -> MockResponse().setResponseCode(200).setBody("""{"version":"1.1.1"}""")
                    .setBodyDelay(10, TimeUnit.MILLISECONDS)
                "/api/status" -> MockResponse().setResponseCode(200).setBody("""{"version":"1.1.1"}""")
                    .setBodyDelay(10, TimeUnit.MILLISECONDS)
                "/api/auth/ws-ticket" -> MockResponse().setResponseCode(200).setBody("""{"ticket":"t-123"}""")
                    .setBodyDelay(10, TimeUnit.MILLISECONDS)
                "/v1/models" -> MockResponse().setResponseCode(200).setBody("""{"data":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val client = DefaultHermesGatewayClient(
            httpClient = guardedClient(),
            timings = TransportTimings(handshakeTimeoutMs = 5_000L),
        )
        val result = client.healthCheck(
            GatewayConfig(
                baseUrl = server.url("/").toString(),
                token = "test-token",
                ticketEndpoint = "/api/auth/ws-ticket",
            ),
        )
        // WS upgrade returns 404 -> falls back cleanly to HTTP/SSE without touching caller thread.
        assertTrue("Expected healthy fallback result, got $result", result.ok)
        assertEquals(TransportMode.HTTP_SSE, result.mode)
    }

    @Test
    fun nativeAuthClientReadsBodiesOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"at-1","refresh_token":"rt-1","expires_at":2000000000}""")
                .setBodyDelay(10, TimeUnit.MILLISECONDS),
        )
        val auth = NativeAuthClient(server.url("/").toString(), guardedClient())
        val tokens = auth.exchange("code-1", "verifier-1")
        assertEquals("at-1", tokens.accessToken)
    }

    /** Fails the test if any response body read or close executes on [FAKE_MAIN_THREAD]. */
    private class MainThreadBodyReadGuard : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            val original = response.body
            val wrapped = object : ResponseBody() {
                override fun contentType() = original.contentType()
                override fun contentLength() = original.contentLength()
                override fun source(): BufferedSource {
                    checkNotMainThread("source()")
                    val delegate = original.source()
                    return object : ForwardingSource(delegate) {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            checkNotMainThread("read()")
                            return super.read(sink, byteCount)
                        }
                    }.buffer()
                }

                override fun close() {
                    checkNotMainThread("close()")
                    original.close()
                }
            }
            return response.newBuilder().body(wrapped).build()
        }

        private fun checkNotMainThread(op: String) {
            if (Thread.currentThread().name == FAKE_MAIN_THREAD) {
                throw AssertionError("Network body $op ran on $FAKE_MAIN_THREAD (would throw NetworkOnMainThreadException on Android)")
            }
        }
    }

    companion object {
        private const val FAKE_MAIN_THREAD = "fake-main-thread"
    }
}

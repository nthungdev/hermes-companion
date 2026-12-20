package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.TransportTimings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Short timeouts and a 10 ms backoff base so reconnect tests finish quickly. */
val testTimings = TransportTimings(
    requestTimeoutMs = 3_000,
    handshakeTimeoutMs = 3_000,
    reconnectBaseDelayMs = 10,
    reconnectMaxDelayMs = 50,
    maxReconnectAttempts = 20,
)

fun testHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .build()

class TestClient(
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val ids = AtomicInteger(0)
    val client = DefaultHermesGatewayClient(
        httpClient = testHttpClient(),
        scope = scope,
        clock = { 1_000L },
        timings = testTimings,
        idGenerator = { "id${ids.incrementAndGet()}" },
    )
}

suspend fun <T> Flow<T>.awaitFirst(timeoutMs: Long = 5_000, predicate: (T) -> Boolean): T =
    withTimeout(timeoutMs) { first(predicate) }

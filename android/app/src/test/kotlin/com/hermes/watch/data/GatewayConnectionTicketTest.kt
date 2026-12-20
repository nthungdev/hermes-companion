package com.hermes.watch.data

import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.testing.InMemorySettingsRepository
import com.hermes.watch.testing.InMemoryTokenStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A stored ticket endpoint that would send the token off the gateway origin is dropped. */
class GatewayConnectionTicketTest {
    private suspend fun ticketFor(stored: String): String? = runTestScope { scope ->
        val settings = InMemorySettingsRepository(AppSettings(gatewayUrl = "https://gw.example", ticketEndpoint = stored))
        GatewayConnection(FakeHermesGatewayClient(scope), settings, InMemoryTokenStore(), scope)
            .buildConfig()!!.ticketEndpoint
    }

    private suspend fun <T> runTestScope(block: suspend (kotlinx.coroutines.CoroutineScope) -> T): T {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        return try {
            block(scope)
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
    }

    @Test
    fun crossOriginAndTrickEndpointsAreDropped() = runTest {
        listOf(
            "//evil.com/t",
            "/\\evil.com",
            "https:evil.com",
            "%2F%2Fevil.com",
            "https://gw@evil.com/t",
            "https://gw.example@evil.com/t",
            "https://evil.com/t",
            "http://gw.example/t",
        ).forEach { assertNull(it, ticketFor(it)) }
    }

    @Test
    fun sameOriginEndpointsAreKept() = runTest {
        assertEquals("/api/auth/ws-ticket", ticketFor("/api/auth/ws-ticket"))
        assertEquals("https://gw.example:443/t", ticketFor("https://gw.example:443/t"))
        // Harmless after the fix: it resolves to a path on the gateway itself.
        assertEquals("/evil.com?x=://", ticketFor("/evil.com?x=://"))
    }
}

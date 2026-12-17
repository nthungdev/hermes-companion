package com.hermes.watch.protocol.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class NativeGrantTest {
    private val now = 1_000_000_000L
    private val GW = "https://gateway.example.test"
    private val hour = 60 * 60 * 1000L

    private fun tokens(n: Int, expiresAt: Long = now + 12 * hour) =
        NativeTokens("fake-access-$n", "fake-refresh-$n", expiresAt)

    /** Rotates like the gateway: each refresh token works once and yields the next pair. */
    private class RotatingRefresher(
        start: Int = 1,
        private val expiresAt: Long,
        private val delayMs: Long = 0,
    ) : TokenRefresher {
        private var current = start
        val calls = AtomicInteger()
        val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var failures = ArrayDeque<NativeAuthException>()

        override suspend fun refresh(refreshToken: String): NativeTokens {
            calls.incrementAndGet()
            seen += refreshToken
            if (delayMs > 0) delay(delayMs)
            failures.removeFirstOrNull()?.let { throw it }
            if (refreshToken != "fake-refresh-$current") throw NativeAuthException.SessionExpired()
            current++
            return NativeTokens("fake-access-$current", "fake-refresh-$current", expiresAt)
        }
    }

    @Test
    fun freshTokenIsReturnedWithoutRefresh() = runBlocking {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        val grant = NativeGrant(tokens(1), refresher, GW, clock = { now })
        assertEquals("fake-access-1", grant.accessToken())
        assertEquals(0, refresher.calls.get())
        assertTrue(grant.refreshable)
    }

    @Test
    fun tokenWithinTenMinutesOfExpiryIsRefreshed() = runBlocking {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        val changes = mutableListOf<NativeTokens?>()
        val grant = NativeGrant(tokens(1, expiresAt = now + 9 * 60_000), refresher, GW, clock = { now }, onTokensChanged = { changes += it })
        assertEquals("fake-access-2", grant.accessToken())
        assertEquals(listOf("fake-refresh-1"), refresher.seen)
        assertEquals("fake-refresh-2", grant.current!!.refreshToken)
        assertEquals(listOf<NativeTokens?>(tokens(2)), changes)
        // Exactly at the margin is still fresh enough.
        val edge = NativeGrant(tokens(1, expiresAt = now + 10 * 60_000), RotatingRefresher(expiresAt = 0), GW, clock = { now })
        assertEquals("fake-access-1", edge.accessToken())
    }

    @Test
    fun concurrentCallersShareOneRefresh() = runBlocking {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour, delayMs = 50)
        val grant = NativeGrant(tokens(1, expiresAt = now - 1), refresher, GW, clock = { now })
        val results = withContext(Dispatchers.Default) {
            (1..32).map { async { grant.accessToken() } }.awaitAll()
        }
        assertEquals(1, refresher.calls.get())
        assertTrue(results.all { it == "fake-access-2" })
    }

    @Test
    fun invalidateForcesOneRefreshAndIgnoresAReplacedToken() = runBlocking {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        val grant = NativeGrant(tokens(1), refresher, GW, clock = { now })
        grant.invalidate("fake-access-1")
        assertEquals("fake-access-2", grant.accessToken())
        assertEquals(1, refresher.calls.get())
        // A late rejection of the old token must not burn the new pair.
        grant.invalidate("fake-access-1")
        assertEquals("fake-access-2", grant.accessToken())
        assertEquals(1, refresher.calls.get())
    }

    @Test
    fun sessionExpiredClearsTheGrant() = runBlocking {
        val refresher = RotatingRefresher(start = 7, expiresAt = now + 12 * hour)
        val changes = mutableListOf<NativeTokens?>()
        val grant = NativeGrant(tokens(1, expiresAt = now - 1), refresher, GW, clock = { now }, onTokensChanged = { changes += it })
        assertThrowsSuspend<NativeAuthException.SessionExpired> { grant.accessToken() }
        assertNull(grant.current)
        assertEquals(listOf<NativeTokens?>(null), changes)
        assertThrowsSuspend<NativeAuthException.SessionExpired> { grant.accessToken() }
        assertEquals(1, refresher.calls.get())
    }

    @Test
    fun unavailableIsRetriedWithBackoffAndKeepsTokens() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        refresher.failures += NativeAuthException.Unavailable("HTTP 503", 503)
        refresher.failures += NativeAuthException.Unavailable("IO")
        val grant = NativeGrant(tokens(1, expiresAt = now - 1), refresher, GW, clock = { now }, retryDelaysMs = listOf(1_000, 4_000))
        assertEquals("fake-access-2", grant.accessToken())
        assertEquals(3, refresher.calls.get())
        assertEquals(5_000, currentTime)
        assertEquals(listOf("fake-refresh-1", "fake-refresh-1", "fake-refresh-1"), refresher.seen)
    }

    @Test
    fun unavailableAfterRetriesKeepsTokensAndThrowsWhenExpired() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        repeat(3) { refresher.failures += NativeAuthException.Unavailable("HTTP 503", 503) }
        val expired = tokens(1, expiresAt = now - 1)
        val grant = NativeGrant(expired, refresher, GW, clock = { now }, retryDelaysMs = listOf(10, 10))
        assertThrowsSuspend<NativeAuthException.Unavailable> { grant.accessToken() }
        assertSame(expired, grant.current)
        // Back online: the same refresh token still works.
        assertEquals("fake-access-2", grant.accessToken())
    }

    @Test
    fun unavailableAfterRetriesFallsBackToAStillValidToken() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        repeat(3) { refresher.failures += NativeAuthException.Unavailable("HTTP 503", 503) }
        val grant = NativeGrant(tokens(1, expiresAt = now + 5 * 60_000), refresher, GW, clock = { now }, retryDelaysMs = listOf(10, 10))
        assertEquals("fake-access-1", grant.accessToken())
        assertEquals("fake-refresh-1", grant.current!!.refreshToken)
    }

    @Test
    fun rejectedTokenIsNotReusedWhenRefreshIsUnavailable() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        refresher.failures += NativeAuthException.Unavailable("IO")
        val grant = NativeGrant(tokens(1), refresher, GW, clock = { now }, retryDelaysMs = emptyList())
        grant.invalidate("fake-access-1")
        assertThrowsSuspend<NativeAuthException.Unavailable> { grant.accessToken() }
        assertEquals("fake-refresh-1", grant.current!!.refreshToken)
    }

    @Test
    fun unexpectedResponseKeepsTokensWithoutRetry() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        refresher.failures += NativeAuthException.UnexpectedResponse("HTTP 401", 401)
        val grant = NativeGrant(tokens(1, expiresAt = now - 1), refresher, GW, clock = { now }, retryDelaysMs = listOf(10, 10))
        assertThrowsSuspend<NativeAuthException.UnexpectedResponse> { grant.accessToken() }
        assertEquals(1, refresher.calls.get())
        assertEquals("fake-refresh-1", grant.current!!.refreshToken)
    }

    @Test
    fun unexpectedResponseFallsBackToAStillValidToken() = runTest {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        refresher.failures += NativeAuthException.UnexpectedResponse("HTTP 401", 401)
        val grant = NativeGrant(tokens(1, expiresAt = now + 5 * 60_000), refresher, GW, clock = { now }, retryDelaysMs = listOf(10, 10))
        assertEquals("fake-access-1", grant.accessToken())
        assertEquals(1, refresher.calls.get())
        assertEquals("fake-refresh-1", grant.current!!.refreshToken)
    }

    @Test
    fun failingPersistenceDoesNotBreakRefresh() = runBlocking {
        val refresher = RotatingRefresher(expiresAt = now + 12 * hour)
        val grant = NativeGrant(tokens(1, expiresAt = now - 1), refresher, GW, clock = { now }, onTokensChanged = { error("disk full") })
        assertEquals("fake-access-2", grant.accessToken())
    }

    @Test
    fun clearSignsOut() = runBlocking {
        val changes = mutableListOf<NativeTokens?>()
        val grant = NativeGrant(tokens(1), RotatingRefresher(expiresAt = 0), GW, clock = { now }, onTokensChanged = { changes += it })
        grant.clear()
        assertNull(grant.current)
        assertEquals(listOf<NativeTokens?>(null), changes)
        assertThrowsSuspend<NativeAuthException.SessionExpired> { grant.accessToken() }
        Unit
    }

    @Test
    fun grantIsOnlyForItsGatewayOrigin() {
        val grant = NativeGrant(tokens(1), RotatingRefresher(expiresAt = 0), GW, clock = { now })
        assertTrue(grant.isFor("https://gateway.example.test"))
        assertTrue(grant.isFor("gateway.example.test/"))
        assertTrue(grant.isFor("wss://gateway.example.test:443"))
        assertFalse(grant.isFor("https://hermes-api.example.test"))
        assertFalse(grant.isFor("https://gateway.example.test:8643"))
        assertFalse(grant.isFor("http://gateway.example.test"))
        assertFalse(grant.isFor("https://gateway.example.test@evil.example"))
        assertTrue(StaticToken("x").isFor("https://anything.example"))
    }

    @Test
    fun toStringNeverPrintsTokens() = runBlocking {
        val grant = NativeGrant(tokens(1), RotatingRefresher(expiresAt = 0), GW, clock = { now })
        assertFalse(grant.toString().contains("fake-access"))
        assertFalse(grant.toString().contains("fake-refresh"))
        assertFalse(StaticToken("fake-static-token").toString().contains("fake-static"))
        assertEquals("fake-static-token", StaticToken("fake-static-token").accessToken())
        assertNull(StaticToken("").accessToken())
        assertFalse(StaticToken("x").refreshable)
    }

    private suspend inline fun <reified T : Throwable> assertThrowsSuspend(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw AssertionError("Expected ${T::class.simpleName}, got $e", e)
        }
        fail("Expected ${T::class.simpleName}")
    }
}

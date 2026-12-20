package com.hermes.mobile.auth

import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeNativeAuthApi
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NativeSignOutTest {
    private val now = 1_000_000_000L
    private val store = InMemoryNativeGrantStore()
    private val credentials = NativeCredentials(
        store,
        refresherFor = { TokenRefresher { fakeTokens("rotated", now + 3_600_000) } },
        clock = { now },
    )
    private val logoutCalls = mutableListOf<Pair<String, NativeTokens>>()
    private val signedOut = mutableListOf<String>()

    private fun manager(scope: CoroutineScope, logout: suspend (String, NativeTokens) -> Boolean) = NativeSignInManager(
        configStore = FakeMobileConfigStore(initialProfiles = listOf(GatewayProfile("p1", "Home", "https://gw.example"))),
        store = store,
        credentials = credentials,
        authFlowsProbe = { emptySet() },
        apiFor = { FakeNativeAuthApi(it) },
        scope = scope,
        onSignedOut = { signedOut += it },
        logout = { url, tokens -> logoutCalls += url to tokens; logout(url, tokens) },
        logoutTimeoutMs = TIMEOUT_MS,
    )

    @Test
    fun logoutSuccessRevokesTheGrantAndClearsIt() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1"))

        manager(backgroundScope) { _, _ -> true }.signOut("p1")
        runCurrent()

        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignedOut, store.snapshot().statusFor("p1"))
        assertEquals(listOf("https://gw.example" to fakeTokens("1")), logoutCalls)
        assertEquals(listOf("p1"), signedOut)
    }

    @Test
    fun logoutFailureStillClearsTheGrant() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1"))

        manager(backgroundScope) { _, _ -> throw IOException("connection refused") }.signOut("p1")
        runCurrent()

        assertNull(store.read("p1"))
        assertEquals(1, logoutCalls.size)
        assertEquals(listOf("p1"), signedOut)
    }

    @Test
    fun logoutTimeoutDoesNotHoldTheSignOut() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1"))
        var stillWaiting = false

        manager(backgroundScope) { _, _ ->
            stillWaiting = true
            try {
                awaitCancellation()
            } finally {
                stillWaiting = false
            }
        }.signOut("p1")

        // The grant is gone before the gateway answers.
        assertNull(store.read("p1"))
        assertEquals(listOf("p1"), signedOut)
        runCurrent()
        assertTrue(stillWaiting)

        advanceTimeBy(TIMEOUT_MS + 1)
        assertFalse(stillWaiting)
    }

    @Test
    fun noGrantMeansNoLogoutCall() = runTest {
        manager(backgroundScope) { _, _ -> true }.signOut("p1")
        runCurrent()

        assertTrue(logoutCalls.isEmpty())
        assertEquals(listOf("p1"), signedOut)
    }

    @Test
    fun logoutSendsTheNewestTokens() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 60_000))
        // A connect refreshed the grant; the rotated pair is what the gateway must revoke.
        credentials.credentialsFor("p1", "https://gw.example")!!.accessToken()

        manager(backgroundScope) { _, _ -> true }.signOut("p1")
        runCurrent()

        assertEquals("fake-refresh-rotated", logoutCalls.single().second.refreshToken)
        assertNull(store.read("p1"))
    }

    @Test
    fun signOutDuringAKeepAliveRefreshDoesNotResurrectTheGrant() = runTest {
        val release = CompletableDeferred<Unit>()
        val slowCredentials = NativeCredentials(
            store,
            refresherFor = { TokenRefresher { release.await(); fakeTokens("rotated", now + 3_600_000) } },
            clock = { now },
        )
        val manager = NativeSignInManager(
            configStore = FakeMobileConfigStore(initialProfiles = listOf(GatewayProfile("p1", "Home", "https://gw.example"))),
            store = store,
            credentials = slowCredentials,
            authFlowsProbe = { emptySet() },
            apiFor = { FakeNativeAuthApi(it) },
            scope = backgroundScope,
            logout = { url, tokens -> logoutCalls += url to tokens; true },
            logoutTimeoutMs = TIMEOUT_MS,
        )
        store.save("p1", "https://gw.example", fakeTokens("1", now - 1))
        val keepAlive = async { slowCredentials.keepAlive("p1") }
        runCurrent() // the refresh is now waiting inside the grant's lock

        manager.signOut("p1")
        release.complete(Unit)
        val result = keepAlive.await()
        runCurrent()

        assertEquals(KeepAliveResult.Refreshed, result)
        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignedOut, store.snapshot().statusFor("p1"))
        // The pre-rotation pair is revoked; it shares the login's sid with the rotated one.
        assertEquals("fake-refresh-1", logoutCalls.single().second.refreshToken)
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}

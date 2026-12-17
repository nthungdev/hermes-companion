package com.hermes.mobile.auth

import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeBrowser
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeNativeAuthApi
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSignInManagerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val profile = GatewayProfile("p1", "Home", "https://gw.example")
    private val configStore = FakeMobileConfigStore(initialProfiles = listOf(profile))
    private val store = InMemoryNativeGrantStore()
    private val credentials = NativeCredentials(store, refresherFor = { TokenRefresher { fakeTokens("r") } })
    private val api = FakeNativeAuthApi("https://gw.example")
    private val signedIn = mutableListOf<String>()
    private val manager = NativeSignInManager(
        configStore = configStore,
        store = store,
        credentials = credentials,
        authFlowsProbe = { setOf("password", GatewayAuthFlows.NATIVE_PKCE) },
        apiFor = { api },
        scope = scope,
        onSignedIn = { signedIn += it },
    )

    @After
    fun tearDown() {
        manager.cancel()
        scope.cancel()
    }

    private fun awaitProgress(predicate: (SignInProgress) -> Boolean): SignInProgress = runBlocking {
        withTimeout(10_000) { manager.progress.first(predicate) }
    }

    @Test
    fun redeemsTheCodeWithTheVerifierAndStoresTheGrant() = runBlocking {
        val url = manager.begin("p1")!!.toHttpUrl()
        assertEquals("/auth/native/authorize", url.encodedPath)
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertTrue(url.queryParameter("redirect_uri")!!.matches(Regex("http://127\\.0\\.0\\.1:\\d+/cb")))
        assertEquals(SignInProgress.WaitingForBrowser("p1"), manager.progress.value)

        val reply = FakeBrowser.completeSignIn(url.toString(), code = "fake-code")

        assertEquals(200, reply.status)
        assertEquals(SignInProgress.SignedIn("p1"), awaitProgress { it is SignInProgress.SignedIn })
        assertEquals(listOf("fake-code" to api.lastPkce!!.verifier), api.exchanges)
        assertEquals("https://gw.example", store.read("p1")!!.gatewayUrl)
        assertEquals("fake-access-1", store.read("p1")!!.tokens.accessToken)
        assertEquals(listOf("p1"), signedIn)
    }

    @Test
    fun badStateFailsWithoutExchange() {
        val url = runBlocking { manager.begin("p1")!! }

        val reply = FakeBrowser.completeSignIn(url, state = "forged-state")

        assertEquals(400, reply.status)
        val failed = awaitProgress { it is SignInProgress.Failed } as SignInProgress.Failed
        assertTrue(failed.message.contains("State mismatch"))
        assertTrue(api.exchanges.isEmpty())
        assertTrue(store.grants.value.isEmpty())
    }

    @Test
    fun refusedCodeAsksToTryAgain() {
        api.exchangeResult = { _, _ -> throw NativeAuthException.InvalidCode() }
        val url = runBlocking { manager.begin("p1")!! }

        FakeBrowser.completeSignIn(url)

        val failed = awaitProgress { it is SignInProgress.Failed } as SignInProgress.Failed
        assertEquals("The sign-in code was refused. Try again.", failed.message)
        assertNull(runBlocking { store.read("p1") })
    }

    @Test
    fun replacedAttemptCannotStoreItsGrantOrOverwriteProgress() {
        val exchangeStarted = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        // Blocks the thread, so cancelling the old attempt cannot stop it before it returns.
        api.exchangeResult = { _, _ ->
            exchangeStarted.countDown()
            release.await()
            fakeTokens("stale")
        }
        val first = runBlocking { manager.begin("p1")!! }
        FakeBrowser.completeSignIn(first)
        assertTrue(exchangeStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))

        runBlocking { manager.begin("p1") }
        release.countDown()
        Thread.sleep(300)

        assertEquals(SignInProgress.WaitingForBrowser("p1"), manager.progress.value)
        assertNull(runBlocking { store.read("p1") })
        assertTrue(signedIn.isEmpty())
    }

    @Test
    fun leavingTheBrowserCancelsAndClosesTheListener() {
        val url = runBlocking { manager.begin("p1")!! }
        val port = url.toHttpUrl().queryParameter("redirect_uri")!!.toHttpUrl().port

        manager.cancelIfWaiting()

        assertEquals(SignInProgress.Cancelled("p1"), manager.progress.value)
        val refused = runCatching { FakeBrowser.get(port, "/cb") }.isFailure
        assertTrue("listener should be closed", refused)
    }

    @Test
    fun profileWithoutUrlCannotSignIn() = runBlocking {
        assertNull(manager.begin("missing"))
        assertTrue(manager.progress.value is SignInProgress.Failed)
    }

    @Test
    fun signOutForgetsTheGrant() = runBlocking {
        store.save("p1", "https://gw.example", fakeTokens())

        manager.signOut("p1")

        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignedOut, manager.statuses.first().statusFor("p1"))
    }
}

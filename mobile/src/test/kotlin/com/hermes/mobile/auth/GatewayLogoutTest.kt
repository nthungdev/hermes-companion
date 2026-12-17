package com.hermes.mobile.auth

import com.hermes.mobile.testing.fakeTokens
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class GatewayLogoutTest {
    private val server = MockWebServer().apply { start() }
    private val elsewhere = MockWebServer().apply { start() }
    private val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
    private val logout = OkHttpGatewayLogout(client)
    private val base get() = server.url("/").toString()

    @After
    fun tearDown() {
        server.shutdown()
        elsewhere.shutdown()
    }

    @Test
    fun postsTheTokensAsSessionCookiesToTheLogoutRoute() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login"))

        assertTrue(logout.logout(base, fakeTokens("1")))

        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/auth/logout", request.path)
        assertNull(request.getHeader("Authorization"))
        // MockWebServer is plain HTTP: only the bare names, which are the only ones read there.
        assertEquals(
            setOf("hermes_session_at=fake-access-1", "hermes_session_rt=fake-refresh-1"),
            request.getHeader("Cookie")!!.split("; ").toSet(),
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun httpsSendsEveryNameTheGatewayMayRead() {
        val cookies = OkHttpGatewayLogout.cookieHeader(fakeTokens("1"), secure = true)!!.split("; ").toSet()

        for (prefix in listOf("__Host-", "__Secure-", "")) {
            assertTrue(cookies.contains("${prefix}hermes_session_at=fake-access-1"))
            assertTrue(cookies.contains("${prefix}hermes_session_rt=fake-refresh-1"))
        }
        assertEquals(6, cookies.size)
    }

    @Test
    fun anyClientFailureIsReportedAsFailure() = runBlocking {
        val failing = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IllegalStateException("fake client failure") })
            .build()

        assertFalse(OkHttpGatewayLogout(failing).logout(base, fakeTokens()))
        assertFalse(logout.logout("not a url", fakeTokens()))
    }

    @Test
    fun doesNotFollowTheRedirect() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere.url("/steal").toString()))

        assertTrue(logout.logout(base, fakeTokens()))

        assertEquals(0, elsewhere.requestCount)
    }

    @Test
    fun serverErrorIsReportedAsFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))

        assertFalse(logout.logout(base, fakeTokens()))
    }

    @Test
    fun unreachableGatewayIsReportedAsFailure() = runBlocking {
        val url = base
        server.shutdown()

        assertFalse(logout.logout(url, fakeTokens()))
    }

    @Test
    fun tokenThatCannotBeACookieIsNotSent() {
        val header = OkHttpGatewayLogout.cookieHeader(fakeTokens().copy(accessToken = "fake;injected=1"))!!

        assertFalse(header.contains("injected"))
        assertTrue(header.contains("hermes_session_rt=fake-refresh-1"))
        assertNull(OkHttpGatewayLogout.cookieHeader(fakeTokens().copy(accessToken = "a b", refreshToken = "c\"d")))
    }
}

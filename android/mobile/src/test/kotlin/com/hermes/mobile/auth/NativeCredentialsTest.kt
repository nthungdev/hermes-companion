package com.hermes.mobile.auth

import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.NativeGrant
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NativeCredentialsTest {
    private val now = 1_000_000L
    private val store = InMemoryNativeGrantStore()
    private var refresher = TokenRefresher { fakeTokens("rotated", now + 3_600_000) }
    private val credentials = NativeCredentials(store, refresherFor = { TokenRefresher { refresher.refresh(it) } }, clock = { now })

    @Test
    fun profileWithoutGrantUsesItsStaticToken() = runTest {
        assertNull(credentials.credentialsFor("p1", "https://gw.example"))
        assertNull(credentials.credentialsFor(null, "https://gw.example"))
    }

    @Test
    fun sharesOneGrantPerProfileAcrossConnects() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 3_600_000))

        val first = credentials.credentialsFor("p1", "https://gw.example/")
        val second = credentials.credentialsFor("p1", "https://gw.example")

        assertTrue(first is NativeGrant)
        assertSame(first, second)
        assertEquals("fake-access-1", first!!.accessToken())
    }

    @Test
    fun grantFromAnotherGatewayIsNotUsed() = runTest {
        store.save("p1", "https://old.example", fakeTokens())

        assertNull(credentials.credentialsFor("p1", "https://new.example"))
    }

    @Test
    fun rotatedTokensArePersisted() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 60_000))
        val grant = credentials.credentialsFor("p1", "https://gw.example")!!

        assertEquals("fake-access-rotated", grant.accessToken())

        assertEquals("fake-refresh-rotated", store.read("p1")!!.tokens.refreshToken)
    }

    @Test
    fun sessionExpiredMarksSignInRequired() = runTest {
        refresher = TokenRefresher { throw NativeAuthException.SessionExpired() }
        store.save("p1", "https://gw.example", fakeTokens("1", now + 60_000))
        val grant = credentials.credentialsFor("p1", "https://gw.example")!!

        try {
            grant.accessToken()
            fail("expected SessionExpired")
        } catch (_: NativeAuthException.SessionExpired) {
        }

        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignInRequired, store.snapshot()["p1"])
        assertNull(credentials.credentialsFor("p1", "https://gw.example"))
    }

    @Test
    fun authRequiredMarksOnlyProfilesThatHaveAGrant() = runTest {
        store.save("p1", "https://gw.example", fakeTokens())
        credentials.credentialsFor("p1", "https://gw.example")

        credentials.onAuthRequired("p1")
        credentials.onAuthRequired("static-only")

        assertEquals(mapOf("p1" to NativeSignInStatus.SignInRequired), store.snapshot())
    }

    @Test
    fun signedOutGrantCannotWriteBack() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 60_000))
        val grant = credentials.credentialsFor("p1", "https://gw.example")!!

        credentials.forget("p1")
        grant.accessToken() // refreshes, and must not resurrect the grant

        assertNull(store.read("p1"))
        assertEquals(emptyMap<String, NativeSignInStatus>(), store.snapshot())
    }

    @Test
    fun newSignInReplacesTheCachedGrant() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 3_600_000))
        val old = credentials.credentialsFor("p1", "https://gw.example")

        credentials.signedIn("p1", "https://gw.example", fakeTokens("2", now + 3_600_000))
        val fresh = credentials.credentialsFor("p1", "https://gw.example")

        assertNotSame(old, fresh)
        assertEquals("fake-access-2", fresh!!.accessToken())
    }

    @Test
    fun signOutKeepsTheGrantHistoryAndProfileDeletionDropsIt() = runTest {
        store.save("signed-out", "https://gw.example", fakeTokens())
        store.save("deleted", "https://gw.example", fakeTokens())

        credentials.forget("signed-out")
        credentials.forget("deleted", keepHistory = false)

        assertTrue(credentials.hasNativeGrantHistory("signed-out"))
        assertFalse(credentials.hasNativeGrantHistory("deleted"))
    }
}

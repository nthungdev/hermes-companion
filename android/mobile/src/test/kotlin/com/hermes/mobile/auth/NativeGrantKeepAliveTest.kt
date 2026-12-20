package com.hermes.mobile.auth

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.hermes.mobile.testing.InMemoryNativeGrantStore
import com.hermes.mobile.testing.fakeTokens
import com.hermes.watch.protocol.auth.NativeAuthException
import com.hermes.watch.protocol.auth.NativeTokens
import com.hermes.watch.protocol.auth.TokenRefresher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
// A plain Application: HermesMobileApp would start the app's real container.
@Config(sdk = [35], application = Application::class)
class NativeGrantKeepAliveTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = 1_000_000_000L
    private val hour = 3_600_000L
    private val store = InMemoryNativeGrantStore()
    private val refreshCalls = mutableListOf<String>()
    private var refresh: (String) -> NativeTokens = { fakeTokens("rotated", now + 12 * hour) }
    private val credentials = NativeCredentials(
        store,
        refresherFor = { TokenRefresher { rt -> refreshCalls += rt; refresh(rt) } },
        clock = { now },
    )
    private val scheduler = RecordingScheduler()
    private val keepAlive = NativeGrantKeepAlive(store, credentials, scheduler)

    private fun worker(attempt: Int = 0): NativeGrantRefreshWorker =
        TestListenableWorkerBuilder<NativeGrantRefreshWorker>(context)
            .setRunAttemptCount(attempt)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    NativeGrantRefreshWorker(appContext, workerParameters, keepAlive)
            })
            .build()

    /** A grant whose access token expired a day ago, as the daily job usually finds it. */
    private suspend fun storeExpiredGrant(profileId: String = "p1") =
        store.save(profileId, "https://gw.example", fakeTokens("1", now - 24 * hour))

    @Test
    fun expiredGrantIsRefreshedAndStored() = runTest {
        storeExpiredGrant()

        val result = worker().doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf("fake-refresh-1"), refreshCalls)
        assertEquals("fake-refresh-rotated", store.read("p1")!!.tokens.refreshToken)
        assertEquals(NativeSignInStatus.SignedIn, store.snapshot()["p1"])
    }

    @Test
    fun grantStillWellValidIsLeftAlone() = runTest {
        store.save("p1", "https://gw.example", fakeTokens("1", now + 11 * hour))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertTrue(refreshCalls.isEmpty())
        assertEquals("fake-refresh-1", store.read("p1")!!.tokens.refreshToken)
    }

    @Test
    fun noGrantCancelsTheJobWithoutCalls() = runTest {
        store.markSignInRequired("needs-sign-in")

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertTrue(refreshCalls.isEmpty())
        assertEquals(NativeSignInStatus.SignInRequired, store.snapshot()["needs-sign-in"])
        assertEquals(listOf("cancel"), scheduler.calls)
    }

    @Test
    fun sessionExpiredMarksSignInRequiredAndStopsTheJob() = runTest {
        refresh = { throw NativeAuthException.SessionExpired() }
        storeExpiredGrant()
        val watcher = keepAlive.watch(backgroundScope)
        runCurrent()
        assertEquals(listOf("schedule"), scheduler.calls)

        val result = worker().doWork()
        runCurrent()

        assertEquals(ListenableWorker.Result.success(), result)
        assertNull(store.read("p1"))
        assertEquals(NativeSignInStatus.SignInRequired, store.snapshot()["p1"])
        assertEquals(listOf("schedule", "cancel"), scheduler.calls)

        // A run that was already due finds no grant and makes no call.
        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(1, refreshCalls.size)
        watcher.cancel()
    }

    @Test
    fun networkErrorKeepsTheTokensAndRetries() = runTest {
        refresh = { throw NativeAuthException.Unavailable("Token refresh failed: timeout") }
        storeExpiredGrant()

        val result = worker().doWork()

        assertEquals(ListenableWorker.Result.retry(), result)
        // The grant's own retries: the first call and one per retry delay.
        assertEquals(3, refreshCalls.size)
        assertEquals("fake-refresh-1", store.read("p1")!!.tokens.refreshToken)
        assertEquals(NativeSignInStatus.SignedIn, store.snapshot()["p1"])
    }

    @Test
    fun gatewayDownGivesUpAfterTheLastAttempt() = runTest {
        refresh = { throw NativeAuthException.Unavailable("Token refresh failed with HTTP 503", 503) }
        storeExpiredGrant()

        val result = worker(attempt = NativeGrantKeepAlive.MAX_ATTEMPTS - 1).doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(NativeSignInStatus.SignedIn, store.snapshot()["p1"])
    }

    @Test
    fun unexpectedAnswerKeepsTheTokensWithoutRetry() = runTest {
        refresh = { throw NativeAuthException.UnexpectedResponse("Token refresh failed with HTTP 401", 401) }
        storeExpiredGrant()

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals("fake-refresh-1", store.read("p1")!!.tokens.refreshToken)
    }

    @Test
    fun oneProfileOfflineStillRefreshesTheOthers() = runTest {
        store.save("down", "https://down.example", fakeTokens("down", now - hour))
        storeExpiredGrant("p1")
        refresh = { rt ->
            if (rt == "fake-refresh-down") throw NativeAuthException.Unavailable("down")
            fakeTokens("rotated", now + 12 * hour)
        }

        assertEquals(ListenableWorker.Result.retry(), worker().doWork())
        assertEquals("fake-refresh-rotated", store.read("p1")!!.tokens.refreshToken)
        assertEquals("fake-refresh-down", store.read("down")!!.tokens.refreshToken)
    }

    @Test
    fun watchSchedulesWhileAnyProfileIsSignedIn() = runTest {
        keepAlive.watch(backgroundScope)
        runCurrent()
        storeExpiredGrant("p1")
        runCurrent()
        store.save("p2", "https://gw.example", fakeTokens("2"))
        runCurrent()
        store.clear("p1")
        runCurrent()
        store.clear("p2")
        runCurrent()

        assertEquals(listOf("schedule", "cancel"), scheduler.calls)
    }

    @Test
    fun watchLeavesWorkManagerAloneWithoutAGrant() = runTest {
        store.markSignInRequired("needs-sign-in")

        keepAlive.watch(backgroundScope)
        runCurrent()

        assertTrue(scheduler.calls.isEmpty())
    }

    private class RecordingScheduler : KeepAliveScheduler {
        val calls = mutableListOf<String>()
        override fun schedule() {
            calls += "schedule"
        }

        override fun cancel() {
            calls += "cancel"
        }
    }
}

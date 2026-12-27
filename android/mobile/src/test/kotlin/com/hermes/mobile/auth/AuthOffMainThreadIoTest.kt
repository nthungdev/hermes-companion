package com.hermes.mobile.auth

import com.hermes.watch.protocol.auth.NativeTokens
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Verifies mobile auth HTTP probes never read or close response bodies on the caller's thread. */
class AuthOffMainThreadIoTest {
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
    fun authFlowsReadsBodyOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"auth_flows":["native_pkce","basic"]}""")
                .setBodyDelay(10, TimeUnit.MILLISECONDS),
        )
        val probe = OkHttpGatewayAuthFlows(guardedClient())
        val flows = probe.authFlows(server.url("/").toString())
        assertEquals(setOf("native_pkce", "basic"), flows)
    }

    @Test
    fun logoutClosesResponseOffCallerThread() = runBlocking(fakeMainDispatcher) {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setBody("redirecting")
                .setBodyDelay(10, TimeUnit.MILLISECONDS),
        )
        val logout = OkHttpGatewayLogout(guardedClient())
        val ok = logout.logout(
            server.url("/").toString(),
            NativeTokens(accessToken = "at-1", refreshToken = "rt-1", expiresAtEpochMs = 2_000_000_000L),
        )
        assertTrue(ok)
    }

    private class MainThreadBodyReadGuard : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            val original = response.body
            val wrapped = object : ResponseBody() {
                override fun contentType() = original.contentType()
                override fun contentLength() = original.contentLength()
                override fun source(): BufferedSource {
                    checkNotMainThread("source()")
                    return object : ForwardingSource(original.source()) {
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
                throw AssertionError("Network body $op ran on $FAKE_MAIN_THREAD")
            }
        }
    }

    companion object {
        private const val FAKE_MAIN_THREAD = "fake-main-thread"
    }
}

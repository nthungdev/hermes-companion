package com.hermes.watch.protocol

import com.hermes.watch.protocol.GatewayCompatibility.Unsupported.Reason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.TimeUnit

/** The version gate around [DefaultHermesGatewayClient.connect] and [DefaultHermesGatewayClient.healthCheck]. */
class VersionGateTest {
    private lateinit var gateway: FakeGateway
    private lateinit var test: TestClient
    private val client get() = test.client

    @Before
    fun setUp() {
        gateway = FakeGateway()
        test = TestClient()
    }

    @After
    fun tearDown() {
        runBlocking { client.disconnect() }
        test.scope.cancel()
        gateway.shutdown()
    }

    private fun config(mode: TransportMode? = null) =
        GatewayConfig(baseUrl = gateway.baseUrl, token = "secret-token-123", forceMode = mode)

    private fun paths(): List<String> = gateway.httpLog.map { it.path.substringBefore('?') }

    private suspend fun refused(): GatewayException.Unsupported {
        val error = client.connect(config()).exceptionOrNull()
        assertTrue("got $error", error is GatewayException.Unsupported)
        val failed = client.connectionState.value as ConnectionState.Failed
        assertEquals(error!!.message, failed.reason)
        assertFalse(failed.authRequired)
        assertTrue(failed.unsupportedGateway)
        return error as GatewayException.Unsupported
    }

    @Test
    fun belowRangeIsRefusedBeforeAnyConnection() = runBlocking {
        gateway.serveStatus("1.0.2")

        val error = refused()

        assertEquals(Reason.TOO_OLD, error.compatibility.reason)
        assertEquals("1.0.2", error.serverVersion)
        assertTrue(error.message!!.contains("Update the gateway"))
        // Neither transport was tried, so no credential left the device.
        assertEquals(listOf(FakeGateway.STATUS_PATH), paths())
    }

    @Test
    fun testedVersionConnectsWithoutWarningAndExposesFeatures() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.describeCapabilities = listOf("event-replay-v1", "session-transcript-v1")

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Supported("1.0.3"), connected.compatibility)
        assertNull(connected.warning)
        assertTrue(connected.features.has(GatewayFeature.NATIVE_PKCE))
        assertTrue(connected.features.has(GatewayFeature.APPROVALS))
        assertTrue(connected.features.has(GatewayFeature.EVENT_REPLAY))
        assertTrue(connected.features.has(GatewayFeature.SESSION_TRANSCRIPT))
        assertEquals(connected, client.connectionState.value)
    }

    @Test
    fun newerPatchConnectsWithWarning() = runBlocking {
        gateway.serveStatus("1.0.5", authFlows = listOf("cookie"))

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Newer("1.0.5"), connected.compatibility)
        assertTrue(connected.warning!!.contains("1.0.5"))
        assertFalse(connected.features.has(GatewayFeature.NATIVE_PKCE))
    }

    @Test
    fun newerMinorBelowTheNextMajorConnectsWithWarning() = runBlocking {
        gateway.serveStatus("1.99.0")

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Newer("1.99.0"), connected.compatibility)
        assertTrue(connected.warning!!.contains("newer than 1.0.3"))
    }

    @Test
    fun nextMajorIsRefusedWithoutFallback() = runBlocking {
        gateway.serveStatus("2.0.0")

        val error = refused()

        assertEquals(Reason.NEW_MAJOR, error.compatibility.reason)
        assertTrue(error.message!!.contains("1.0.3 up to 2.0"))
        assertFalse(error.fallbackEligible)
        assertEquals(listOf(FakeGateway.STATUS_PATH), paths())
    }

    @Test
    fun missingStatusVersionFallsBackToTheVersionTheTransportReports() = runBlocking {
        gateway.serveStatus(version = null)

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Supported("1.0.3"), connected.compatibility)
        // auth_flows still counts even without a version.
        assertTrue(connected.features.has(GatewayFeature.NATIVE_PKCE))
    }

    @Test
    fun missingVersionEverywhereConnectsWithWarning() = runBlocking {
        gateway.serveStatus(version = null)
        gateway.serverVersion = null

        val connected = client.connect(config()).getOrThrow()

        val compatibility = connected.compatibility as GatewayCompatibility.Unverified
        assertNull(compatibility.serverVersion)
        assertTrue(connected.warning!!.contains("did not report its version"))
    }

    @Test
    fun missingStatusVersionStillRefusesAnOldTransportVersionAndClosesTheSocket() = runBlocking {
        gateway.serveStatus(version = null)
        gateway.serverVersion = "1.0.0"

        val error = refused()

        assertEquals(Reason.TOO_OLD, error.compatibility.reason)
        gateway.awaitSocket()
        assertEquals(1000, gateway.closeCodes.poll(5, TimeUnit.SECONDS))
        // Refusal after the handshake does not fall back to HTTP/SSE.
        assertFalse(paths().contains(GatewayRoutes.HEALTH.path))
    }

    @Test
    fun unknownProtocolInGatewayReadyIsRefusedWithoutFallback() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.readyProtocol = "hermes-gateway-v2"

        val error = refused()

        assertEquals(Reason.UNKNOWN_PROTOCOL, error.compatibility.reason)
        assertEquals("hermes-gateway-v2", error.protocol)
        assertTrue(error.message!!.contains("hermes-gateway-v2"))
        assertFalse(paths().contains(GatewayRoutes.HEALTH.path))
    }

    @Test
    fun unknownAcceptedSubprotocolIsRefused() = runBlocking {
        gateway.serveStatus("1.0.3")
        gateway.acceptedSubprotocol = "hermes-gateway-v9"

        val error = refused()

        assertEquals(Reason.UNKNOWN_PROTOCOL, error.compatibility.reason)
        assertEquals("hermes-gateway-v9", error.protocol)
    }

    @Test
    fun failedStatusRequestFallsBackToTheTransportVersion() = runBlocking {
        gateway.routes["GET ${FakeGateway.STATUS_PATH}"] = { MockResponse().setResponseCode(500) }

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Supported("1.0.3"), connected.compatibility)
        assertFalse(connected.features.has(GatewayFeature.NATIVE_PKCE))
    }

    @Test
    fun malformedStatusBodyFallsBackToTheTransportVersion() = runBlocking {
        gateway.routes["GET ${FakeGateway.STATUS_PATH}"] = { MockResponse().setBody("<html>sign in</html>") }
        gateway.serverVersion = "1.0.5"

        val connected = client.connect(config()).getOrThrow()

        assertEquals(GatewayCompatibility.Newer("1.0.5"), connected.compatibility)
    }

    @Test
    fun apiServerWithoutStatusIsGatedOnItsHealthVersion() = runBlocking {
        // The API server host serves no /api/status (404 from the fake) and reports its version on /health.
        gateway.routes["GET /health"] = { MockResponse().setBody("""{"status":"ok","platform":"hermes-agent","version":"0.21.5"}""") }
        gateway.routes["GET /v1/models"] = { MockResponse().setBody("""{"data":[{"id":"hermes-agent"}]}""") }

        val error = client.connect(config(TransportMode.HTTP_SSE)).exceptionOrNull()

        assertTrue("got $error", error is GatewayException.Unsupported)
        assertEquals(Reason.TOO_OLD, (error as GatewayException.Unsupported).compatibility.reason)
    }

    @Test
    fun statusProbeSendsNoCredentialAndFollowsNoRedirect() = runBlocking {
        gateway.routes["GET ${FakeGateway.STATUS_PATH}"] = {
            MockResponse().setResponseCode(302).setHeader("Location", "/elsewhere")
        }
        gateway.routes["GET /elsewhere"] = { MockResponse().setBody("""{"version":"2.0.0"}""") }

        // The redirect is not followed, so its 2.0.0 is never read.
        client.connect(config()).getOrThrow()

        val status = gateway.httpLog.single { it.path.substringBefore('?') == FakeGateway.STATUS_PATH }
        assertNull(status.headers["Authorization"])
        assertFalse(status.path.contains("secret-token-123"))
        assertFalse(paths().contains("/elsewhere"))
    }

    @Test
    fun reconnectKeepsTheGateResult() = runBlocking {
        gateway.serveStatus("1.0.5")
        client.connect(config()).getOrThrow()
        val first = gateway.awaitSocket()
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        val watcher = launch(Dispatchers.Unconfined) { client.connectionState.collect { states += it } }

        first.close(1001, "going away")
        withTimeout(5_000) { while (states.none { it is ConnectionState.Reconnecting }) delay(10) }
        val again = client.connectionState.awaitFirst { it is ConnectionState.Connected } as ConnectionState.Connected
        watcher.cancel()

        assertEquals(GatewayCompatibility.Newer("1.0.5"), again.compatibility)
        assertTrue(again.features.has(GatewayFeature.NATIVE_PKCE))
    }

    @Test
    fun healthCheckReportsRefusalAndWarning() = runBlocking {
        gateway.routes["GET /health"] = { MockResponse().setBody("""{"status":"ok","version":"2.0.0"}""") }
        gateway.serveStatus("2.0.0")

        val refused = client.healthCheck(config())

        assertFalse(refused.ok)
        assertEquals("2.0.0", refused.serverVersion)
        assertTrue(refused.message.contains("not supported"))
        assertNull(refused.warning)

        gateway.serveStatus("1.0.5")
        val warned = client.healthCheck(config())

        assertTrue(warned.ok)
        assertEquals("1.0.5", warned.serverVersion)
        assertTrue(warned.warning!!.contains("1.0.5"))
        // A health check never changes the connection state.
        assertEquals(ConnectionState.Disconnected, client.connectionState.value)
    }
}

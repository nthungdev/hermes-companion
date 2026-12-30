package com.hermes.watch.protocol

import com.hermes.watch.protocol.GatewayCompatibility.Unsupported.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportedGatewayTest {
    @Test
    fun parsesVersionsAndIgnoresSuffixes() {
        assertEquals(ServerVersion(1, 0, 3), ServerVersion.parse("1.0.3"))
        assertEquals(ServerVersion(1, 0, 3), ServerVersion.parse(" v1.0.3 "))
        assertEquals(ServerVersion(1, 0, 3), ServerVersion.parse("1.0.3-rc.1"))
        assertEquals(ServerVersion(1, 0, 3), ServerVersion.parse("1.0.3+abc"))
        assertEquals(ServerVersion(1, 2, 0), ServerVersion.parse("1.2"))
        assertEquals(ServerVersion(2, 0, 0), ServerVersion.parse("2"))
        assertNull(ServerVersion.parse(null))
        assertNull(ServerVersion.parse(""))
        assertNull(ServerVersion.parse("dev"))
        assertNull(ServerVersion.parse("1.x"))
    }

    @Test
    fun belowRangeIsRefusedAsTooOld() {
        for (version in listOf("1.0.2", "1.0.0", "0.21.5")) {
            val result = SupportedGateway.checkVersion(version) as GatewayCompatibility.Unsupported
            assertEquals(Reason.TOO_OLD, result.reason)
            assertTrue(result.message, result.message.contains(version))
            assertTrue(result.message, result.message.contains("1.0.3 or later"))
        }
    }

    @Test
    fun versionsUpToTheTestedOneAreSupportedWithoutWarning() {
        for (version in listOf("1.0.3", "1.0.8", "1.1.1", "1.1.2")) {
            val result = SupportedGateway.checkVersion(version)
            assertEquals(GatewayCompatibility.Supported(version), result)
            assertNull(result.warning)
        }
    }

    @Test
    fun newerMinorOrPatchConnectsWithWarning() {
        for (version in listOf("1.1.3", "1.2.0", "1.99.0")) {
            val result = SupportedGateway.checkVersion(version)
            assertEquals(GatewayCompatibility.Newer(version), result)
            assertTrue(result.warning!!.contains(version))
            assertTrue(result.warning!!.contains("1.1.2"))
        }
    }

    @Test
    fun newMajorIsRefused() {
        for (version in listOf("2.0.0", "2.0.0-rc.1", "3.1")) {
            val result = SupportedGateway.checkVersion(version) as GatewayCompatibility.Unsupported
            assertEquals(Reason.NEW_MAJOR, result.reason)
            assertTrue(result.message, result.message.contains("1.0.3 up to 2.0"))
        }
    }

    @Test
    fun missingOrUnreadableVersionIsUnverified() {
        for (version in listOf(null, "", "  ")) {
            val result = SupportedGateway.checkVersion(version) as GatewayCompatibility.Unverified
            assertNull(result.serverVersion)
            assertTrue(result.warning.contains("did not report"))
        }
        val unreadable = SupportedGateway.checkVersion("nightly") as GatewayCompatibility.Unverified
        assertEquals("nightly", unreadable.serverVersion)
        // The gateway controls the string, so messages get a short single line.
        val hostile = SupportedGateway.checkVersion("1.1.5-" + "a".repeat(10_000))
        assertEquals(40, hostile.serverVersion!!.length)
        assertTrue(hostile is GatewayCompatibility.Newer)
        val multiline = SupportedGateway.checkVersion("bad\nversion") as GatewayCompatibility.Unverified
        assertEquals("badversion", multiline.serverVersion)
    }

    @Test
    fun onlyTheV1ProtocolIsAccepted() {
        assertNull(SupportedGateway.checkProtocol("hermes-gateway-v1"))
        assertNull(SupportedGateway.checkProtocol(null))
        val unknown = SupportedGateway.checkProtocol("hermes-gateway-v2", "1.0.3")!!
        assertEquals(Reason.UNKNOWN_PROTOCOL, unknown.reason)
        assertEquals("hermes-gateway-v2", unknown.protocol)
        assertTrue(unknown.message.contains("hermes-gateway-v2"))
    }

    @Test
    fun unsupportedExceptionNeverFallsBack() {
        val error = SupportedGateway.checkProtocol("other")!!.toException()
        assertFalse(error.fallbackEligible)
        assertFalse(error.authFailed)
        assertEquals("other", error.protocol)
        assertEquals("1.0.3 up to 2.0", error.supported)
    }

    @Test
    fun featuresAnswerByNameNotVersion() {
        val features = GatewayFeatures(
            authFlows = setOf("cookie", "native_pkce"),
            capabilities = setOf("event-replay-v1"),
            approvals = true,
        )
        assertTrue(features.has(GatewayFeature.NATIVE_PKCE))
        assertTrue(features.has(GatewayFeature.APPROVALS))
        assertTrue(features.has(GatewayFeature.EVENT_REPLAY))
        assertFalse(features.has(GatewayFeature.SESSION_TRANSCRIPT))
        GatewayFeature.entries.forEach { assertFalse(GatewayFeatures.NONE.has(it)) }
    }

    @Test
    fun projectFeaturesAreNegotiatedIndependentlyAndUnknownNamesStayUnavailable() {
        val features = GatewayFeatures(capabilities = setOf("projects.list", "session.mutate.rename", "unknown.future"))
        assertTrue(features.has(GatewayFeature.PROJECTS_LIST))
        assertFalse(features.has(GatewayFeature.PROJECT_SESSIONS))
        assertFalse(features.has(GatewayFeature.SESSION_CREATE_SCOPED))
        assertTrue(features.has(GatewayFeature.SESSION_RENAME))
        assertFalse(features.has(GatewayFeature.SESSION_ARCHIVE))
    }

    @Test
    fun statusParsingToleratesOddShapes() {
        assertEquals(
            GatewayStatus("1.0.3", setOf("cookie", "native_pkce")),
            GatewayStatusProbe.parse("""{"version":"1.0.3","auth_flows":["cookie","native_pkce",3],"extra":{}}"""),
        )
        assertEquals(GatewayStatus(null, emptySet()), GatewayStatusProbe.parse("""{"version":103,"auth_flows":"x"}"""))
        assertNull(GatewayStatusProbe.parse("[]"))
        assertNull(GatewayStatusProbe.parse("<html>"))
    }
}

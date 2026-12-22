package com.hermes.mobile.sync

import com.hermes.watch.protocol.WatchSyncContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSyncFixturesTest {
    @Test
    fun staticConfigFixturesMatchCanonicalWireEncoding() {
        val legacyEncoded = WatchSyncContract.encodeConfig(WatchSyncContractFixtures.validStaticConfigLegacy)
            .toString(Charsets.UTF_8)
        assertEquals(WatchSyncContractFixtures.validStaticConfigJson, legacyEncoded)
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Accepted(WatchSyncContractFixtures.validStaticConfigLegacy),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.validStaticConfigJson.toByteArray()),
        )

        val explicitEncoded = WatchSyncContract.encodeConfig(WatchSyncContractFixtures.validStaticConfigExplicit)
            .toString(Charsets.UTF_8)
        assertEquals(WatchSyncContractFixtures.explicitStaticConfigJson, explicitEncoded)
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Accepted(WatchSyncContractFixtures.validStaticConfigExplicit),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.explicitStaticConfigJson.toByteArray()),
        )
    }

    @Test
    fun nativeGrantAndInvalidConfigFixturesMatchRejectionContract() {
        val nativeEncoded = WatchSyncContract.encodeConfig(WatchSyncContractFixtures.nativeGrantConfig)
            .toString(Charsets.UTF_8)
        assertEquals(WatchSyncContractFixtures.nativeGrantConfigJson, nativeEncoded)
        val nativeDecoded = WatchSyncContract.checkConfig(nativeEncoded.toByteArray())
        assertTrue(nativeDecoded is WatchSyncContract.ConfigDecodeResult.Accepted)
        assertTrue((nativeDecoded as WatchSyncContract.ConfigDecodeResult.Accepted).payload.isNativeGrant)

        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Rejected("Incomplete sign-in grant"),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.incompleteNativeGrantJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Rejected("Unsupported config version"),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.unsupportedVersionConfigJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Rejected("Unsupported sign-in kind"),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.unsupportedAuthKindConfigJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Rejected("Invalid payload"),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.malformedConfigJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContract.ConfigDecodeResult.Rejected("Payload too large"),
            WatchSyncContract.checkConfig(WatchSyncContractFixtures.oversizedConfigBytes),
        )
    }

    @Test
    fun acksQuickPromptsAndHandoffFixturesRoundTrip() = runTest {
        assertEquals(
            WatchSyncContractFixtures.configAckAcceptedJson,
            WatchSyncContract.encodeAck(WatchSyncContractFixtures.configAckAccepted).toString(Charsets.UTF_8),
        )
        assertEquals(
            WatchSyncContractFixtures.configAckAccepted,
            WatchSyncContract.decodeAck(WatchSyncContractFixtures.configAckAcceptedJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContractFixtures.configAckRejectedNativeGrantJson,
            WatchSyncContract.encodeAck(WatchSyncContractFixtures.configAckRejectedNativeGrant).toString(Charsets.UTF_8),
        )

        assertEquals(
            WatchSyncContractFixtures.quickPromptsJson,
            WatchSyncContract.encodeQuickPrompts(WatchSyncContractFixtures.quickPromptsPayload).toString(Charsets.UTF_8),
        )
        assertEquals(
            WatchSyncContractFixtures.quickPromptsPayload,
            WatchSyncContract.decodeQuickPrompts(WatchSyncContractFixtures.quickPromptsJson.toByteArray()),
        )
        assertEquals(
            WatchSyncContractFixtures.quickPromptsAckAccepted,
            WatchSyncContract.decodeQuickPromptsAck(
                WatchSyncContract.encodeQuickPromptsAck(WatchSyncContractFixtures.quickPromptsAckAccepted),
            ),
        )
        assertEquals(
            WatchSyncContractFixtures.quickPromptsAckRejected,
            WatchSyncContract.decodeQuickPromptsAck(
                WatchSyncContract.encodeQuickPromptsAck(WatchSyncContractFixtures.quickPromptsAckRejected),
            ),
        )

        assertEquals(
            WatchSyncContractFixtures.continueOnWatchJson,
            WatchSyncContract.encodeContinueOnWatch(WatchSyncContractFixtures.continueOnWatchPayload)
                .toString(Charsets.UTF_8),
        )
        assertEquals(
            WatchSyncContractFixtures.continueOnWatchPayload,
            WatchSyncContract.decodeContinueOnWatch(WatchSyncContractFixtures.continueOnWatchJson.toByteArray()),
        )

        assertEquals(
            WatchSyncContractFixtures.continueOnPhoneJson,
            WatchSyncContract.encodeContinueOnPhone(WatchSyncContractFixtures.continueOnPhonePayload)
                .toString(Charsets.UTF_8),
        )
        val coordinator = MobileHandoffCoordinator()
        val handler = MobileSessionHandoffHandler(isPairedNode = { it == "watch-1" }, coordinator = coordinator)
        assertTrue(handler.handle("watch-1", WatchSyncContractFixtures.continueOnPhoneJson.toByteArray()))
        val pending = coordinator.pending.value
        assertNotNull(pending)
        assertEquals(WatchSyncContractFixtures.SAMPLE_SESSION_ID, pending!!.sessionId)
        assertEquals(WatchSyncContractFixtures.SAMPLE_PROFILE_ID, pending.profileId)
    }

    @Test
    fun configPayloadToStringRedactsSecrets() {
        val text = WatchSyncContractFixtures.nativeGrantConfig.toString()
        assertFalse(text.contains("access_fixture_native_001"))
        assertFalse(text.contains("refresh_fixture_native_001"))
        assertTrue(text.contains("<redacted>"))
    }

    @Test
    fun resolveDestinationWatchRequiresExplicitSelectionWhenMultipleOrDisconnected() {
        val watchA = WatchNode("w-a", "Pixel Watch A", isNearby = true)
        val watchB = WatchNode("w-b", "Pixel Watch B", isNearby = false)

        assertEquals(
            WatchDestinationResolution.NoWatchConnected,
            resolveDestinationWatch(emptyList(), null),
        )
        assertEquals(
            WatchDestinationResolution.Selected(watchA),
            resolveDestinationWatch(listOf(watchA), null),
        )
        assertEquals(
            WatchDestinationResolution.Selected(watchB),
            resolveDestinationWatch(listOf(watchA, watchB), "w-b"),
        )
        assertTrue(
            resolveDestinationWatch(listOf(watchA, watchB), null) is WatchDestinationResolution.SelectionRequired,
        )
        // If previously chosen watch disconnected, never silently reroute to the remaining watch.
        assertTrue(
            resolveDestinationWatch(listOf(watchB), "w-a") is WatchDestinationResolution.SelectionRequired,
        )
    }
}

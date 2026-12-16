package com.hermes.watch.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSyncContractTest {
    @Test
    fun configPayloadRoundTripsAndRedactsTokenInToString() {
        val payload = WatchSyncContract.ConfigSyncPayload(
            url = "https://hermes-api.hungnguyen.app",
            token = "secret-bearer-token",
            ticketEndpoint = "/api/auth/ws-ticket",
            model = "hermes-agent",
        )

        val encoded = WatchSyncContract.encodeConfig(payload)
        val decoded = WatchSyncContract.decodeConfig(encoded)

        assertEquals(payload, decoded)
        val text = payload.toString()
        assertFalse(text.contains("secret-bearer-token"))
        assertTrue(text.contains("<redacted>"))
    }

    @Test
    fun ackPayloadRoundTrips() {
        val ack = WatchSyncContract.ConfigAckPayload(accepted = true, host = "hermes-api.hungnguyen.app")
        val decoded = WatchSyncContract.decodeAck(WatchSyncContract.encodeAck(ack))
        assertEquals(ack, decoded)
    }

    @Test
    fun rejectsOversizedAndInvalidPayloads() {
        val oversized = ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        assertNull(WatchSyncContract.decodeConfig(oversized))
        assertNull(WatchSyncContract.decodeAck(oversized))
        assertNull(WatchSyncContract.decodeConfig("not-json".toByteArray()))
        assertNull(WatchSyncContract.decodeAck("{}".toByteArray()))
        assertNotNull(WatchSyncContract.decodeAck("""{"accepted":false}""".toByteArray()))
    }

    @Test
    fun quickPromptsPayloadRoundTripsAndNormalizesBlanksAndDuplicates() {
        val payload = WatchSyncContract.QuickPromptsSyncPayload(
            prompts = listOf("  Status check  ", "", "Check homelab", "Status check"),
        )
        val decoded = WatchSyncContract.decodeQuickPrompts(WatchSyncContract.encodeQuickPrompts(payload))
        assertEquals(
            WatchSyncContract.QuickPromptsSyncPayload(listOf("Status check", "Check homelab")),
            decoded,
        )
    }

    @Test
    fun quickPromptsAckRoundTrips() {
        val ack = WatchSyncContract.QuickPromptsAckPayload(accepted = true, count = 3)
        val decoded = WatchSyncContract.decodeQuickPromptsAck(WatchSyncContract.encodeQuickPromptsAck(ack))
        assertEquals(ack, decoded)
    }

    @Test
    fun rejectsOversizedAndInvalidQuickPromptsPayloads() {
        val oversized = ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        assertNull(WatchSyncContract.decodeQuickPrompts(oversized))
        assertNull(WatchSyncContract.decodeQuickPromptsAck(oversized))
        assertNull(WatchSyncContract.decodeQuickPrompts("not-json".toByteArray()))

        val tooMany = WatchSyncContract.QuickPromptsSyncPayload(
            prompts = (1..WatchSyncContract.MAX_QUICK_PROMPTS + 1).map { "Prompt $it" },
        )
        assertNull(WatchSyncContract.decodeQuickPrompts(WatchSyncContract.encodeQuickPrompts(tooMany)))

        val tooLong = WatchSyncContract.QuickPromptsSyncPayload(
            prompts = listOf("x".repeat(WatchSyncContract.MAX_QUICK_PROMPT_LENGTH + 1)),
        )
        assertNull(WatchSyncContract.decodeQuickPrompts(WatchSyncContract.encodeQuickPrompts(tooLong)))

        val controlChar = WatchSyncContract.QuickPromptsSyncPayload(
            prompts = listOf("bad\nprompt"),
        )
        assertNull(WatchSyncContract.decodeQuickPrompts(WatchSyncContract.encodeQuickPrompts(controlChar)))
    }

    @Test
    fun configPayloadSupportsOptionalProfileIdForBackwardCompatibility() {
        val withProfile = WatchSyncContract.ConfigSyncPayload(
            url = "https://hermes-api.hungnguyen.app",
            token = "secret",
            profileId = "work-profile",
        )
        assertEquals(withProfile, WatchSyncContract.decodeConfig(WatchSyncContract.encodeConfig(withProfile)))

        val legacyJson = """{"url":"https://hermes-api.hungnguyen.app","token":"secret"}""".toByteArray()
        val decodedLegacy = WatchSyncContract.decodeConfig(legacyJson)
        assertNotNull(decodedLegacy)
        assertNull(decodedLegacy!!.profileId)

        val badProfileJson = """{"url":"https://hermes-api.hungnguyen.app","profileId":"../evil"}""".toByteArray()
        val decodedBadProfile = WatchSyncContract.decodeConfig(badProfileJson)
        assertNotNull(decodedBadProfile)
        assertNull(decodedBadProfile!!.profileId)
    }

    @Test
    fun continueOnPhoneAndWatchRoundTripWithVersionAndUnknownKeys() {
        val toPhone = WatchSyncContract.ContinueOnPhonePayload(
            sessionId = "session-123",
            profileId = "profile_abc-1",
        )
        val encodedPhone = WatchSyncContract.encodeContinueOnPhone(toPhone)
        assertEquals(toPhone, WatchSyncContract.decodeContinueOnPhone(encodedPhone))

        val toPhoneNoProfile = WatchSyncContract.ContinueOnPhonePayload(sessionId = "demo-homelab")
        assertEquals(
            toPhoneNoProfile,
            WatchSyncContract.decodeContinueOnPhone(WatchSyncContract.encodeContinueOnPhone(toPhoneNoProfile)),
        )

        val toWatch = WatchSyncContract.ContinueOnWatchPayload(sessionId = "session:456.v1", profileId = "p1")
        assertEquals(toWatch, WatchSyncContract.decodeContinueOnWatch(WatchSyncContract.encodeContinueOnWatch(toWatch)))

        val legacyWatch = """{"version":1,"sessionId":"session:456.v1"}""".toByteArray()
        assertEquals(
            WatchSyncContract.ContinueOnWatchPayload(sessionId = "session:456.v1", profileId = null, version = 1),
            WatchSyncContract.decodeContinueOnWatch(legacyWatch),
        )

        val additiveV1Phone = """{"version":1,"sessionId":"s1","profileId":"p1","futureField":"ignored"}""".toByteArray()
        assertEquals(
            WatchSyncContract.ContinueOnPhonePayload(sessionId = "s1", profileId = "p1", version = 1),
            WatchSyncContract.decodeContinueOnPhone(additiveV1Phone),
        )

        val additiveV1Watch = """{"version":1,"sessionId":"s1","futureField":true}""".toByteArray()
        assertEquals(
            WatchSyncContract.ContinueOnWatchPayload(sessionId = "s1", version = 1),
            WatchSyncContract.decodeContinueOnWatch(additiveV1Watch),
        )
    }

    @Test
    fun handoffIgnoresUnknownVersionsAndRejectsOversizedOrInvalidIds() {
        assertNull(WatchSyncContract.decodeContinueOnPhone("""{"version":2,"sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnPhone("""{"version":0,"sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnPhone("""{"version":"1","sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnPhone("""{"sessionId":"s1"}""".toByteArray()))

        assertNull(WatchSyncContract.decodeContinueOnWatch("""{"version":2,"sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnWatch("""{"version":0,"sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnWatch("""{"version":"1","sessionId":"s1"}""".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnWatch("""{"sessionId":"s1"}""".toByteArray()))

        val oversized = ByteArray(WatchSyncContract.MAX_HANDOFF_PAYLOAD_BYTES + 1) { 'a'.code.toByte() }
        assertNull(WatchSyncContract.decodeContinueOnPhone(oversized))
        assertNull(WatchSyncContract.decodeContinueOnWatch(oversized))
        assertNull(WatchSyncContract.decodeContinueOnPhone("not-json".toByteArray()))
        assertNull(WatchSyncContract.decodeContinueOnWatch("not-json".toByteArray()))

        val badIds = listOf("", " ", "../etc", "a/b", "a?b=1", "a#frag", "bad\nid", ".", "..", "x".repeat(WatchSyncContract.MAX_ID_LENGTH + 1))
        for (bad in badIds) {
            assertFalse("Expected invalid id: $bad", WatchSyncContract.isValidId(bad))
            assertNull(WatchSyncContract.decodeContinueOnWatch("""{"version":1,"sessionId":"$bad"}""".toByteArray()))
            assertNull(WatchSyncContract.decodeContinueOnPhone("""{"version":1,"sessionId":"$bad"}""".toByteArray()))
            assertNull(WatchSyncContract.decodeContinueOnPhone("""{"version":1,"sessionId":"ok","profileId":"$bad"}""".toByteArray()))
            assertNull(WatchSyncContract.decodeContinueOnWatch("""{"version":1,"sessionId":"ok","profileId":"$bad"}""".toByteArray()))
        }
    }

    private val fakeAccess = "fake-access-" + "a".repeat(300)
    private val fakeRefresh = "fake-refresh-" + "r".repeat(300)

    private fun nativePayload() = WatchSyncContract.ConfigSyncPayload(
        url = "https://gateway.example.test",
        token = fakeAccess,
        ticketEndpoint = "/api/auth/ws-ticket",
        model = "hermes-agent",
        profileId = "profile-1",
        authKind = WatchSyncContract.AUTH_KIND_NATIVE,
        refreshToken = fakeRefresh,
        expiresAt = 1_800_000_000_000L,
    )

    @Test
    fun nativeGrantPayloadRoundTripsUnderTheSizeLimit() {
        val payload = nativePayload()
        val encoded = WatchSyncContract.encodeConfig(payload)
        assertTrue("${encoded.size} bytes", encoded.size < WatchSyncContract.MAX_PAYLOAD_BYTES / 2)
        val decoded = WatchSyncContract.decodeConfig(encoded)
        assertEquals(payload, decoded)
        assertTrue(decoded!!.isNativeGrant)
        assertEquals(WatchSyncContract.CONFIG_VERSION, decoded.version)
    }

    @Test
    fun nativeGrantToStringRedactsBothTokens() {
        val text = nativePayload().toString()
        assertFalse(text.contains("fake-access"))
        assertFalse(text.contains("fake-refresh"))
        assertTrue(text.contains("authKind=native"))
        assertTrue(text.contains("expiresAt=1800000000000"))
    }

    @Test
    fun payloadFromAnOlderPhoneStillDecodesAsAStaticToken() {
        val old = """{"url":"https://gateway.example.test","token":"fake-static","ticketEndpoint":null,"model":null,"profileId":"p1"}"""
        val decoded = WatchSyncContract.decodeConfig(old.toByteArray())!!
        assertEquals("fake-static", decoded.token)
        assertNull(decoded.authKind)
        assertNull(decoded.refreshToken)
        assertNull(decoded.expiresAt)
        assertEquals(1, decoded.version)
        assertFalse(decoded.isNativeGrant)
    }

    @Test
    fun unknownVersionOrAuthKindIsRejectedWithAReason() {
        fun check(json: String) = WatchSyncContract.checkConfig(json.toByteArray())
        val v2 = check("""{"url":"https://g.test","token":"fake","version":2}""")
        assertEquals(WatchSyncContract.ConfigDecodeResult.Rejected("Unsupported config version"), v2)
        val kind = check("""{"url":"https://g.test","token":"fake","authKind":"oauth-device"}""")
        assertEquals(WatchSyncContract.ConfigDecodeResult.Rejected("Unsupported sign-in kind"), kind)
        val incomplete = check("""{"url":"https://g.test","token":"fake","authKind":"native"}""")
        assertEquals(WatchSyncContract.ConfigDecodeResult.Rejected("Incomplete sign-in grant"), incomplete)
        assertNull(WatchSyncContract.decodeConfig("""{"url":"https://g.test","version":2}""".toByteArray()))
        val static = check("""{"url":"https://g.test","token":"fake","authKind":"static"}""")
        assertTrue(static is WatchSyncContract.ConfigDecodeResult.Accepted)
    }
}

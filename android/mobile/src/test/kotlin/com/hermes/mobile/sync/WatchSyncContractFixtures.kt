package com.hermes.mobile.sync

import com.hermes.watch.protocol.WatchSyncContract

/**
 * Reusable Wear OS Data Layer contract fixtures shared between phone (Assignment H) and
 * standalone watch (Assignment I) verification.
 *
 * All hostnames, tokens, and IDs are synthetic placeholders (never real credentials or hosts).
 *
 * Paths and limits (from `WatchSyncContract`):
 * - Config sync: [WatchSyncContract.CONFIG_SYNC_PATH] (`/hermes/v1/config`), max 4096 bytes.
 * - Config ack: [WatchSyncContract.CONFIG_ACK_PATH] (`/hermes/v1/config/ack`), max 4096 bytes.
 * - Quick prompts: [WatchSyncContract.QUICK_PROMPTS_SYNC_PATH] (`/hermes/v1/quick-prompts`), max 4096 bytes.
 * - Quick prompts ack: [WatchSyncContract.QUICK_PROMPTS_ACK_PATH] (`/hermes/v1/quick-prompts/ack`), max 4096 bytes.
 * - Continue on watch: [WatchSyncContract.SESSION_HANDOFF_TO_WATCH_PATH] (`/hermes/v1/handoff/to-watch`), max 1024 bytes.
 * - Continue on phone: [WatchSyncContract.SESSION_HANDOFF_TO_PHONE_PATH] (`/hermes/v1/handoff/to-phone`), max 1024 bytes.
 *
 * Assignment I should assert:
 * 1. [validStaticConfigJson] and [explicitStaticConfigJson] are accepted from a paired node.
 * 2. [nativeGrantConfigJson] is rejected with `"Watch does not support native sign-in grants yet"` and never downgraded.
 * 3. [incompleteNativeGrantJson], [unsupportedVersionConfigJson], [unsupportedAuthKindConfigJson],
 *    [malformedConfigJson], and [oversizedConfigBytes] are rejected with their exact reasons.
 * 4. [quickPromptsJson], [continueOnWatchJson], and [continueOnPhoneJson] round-trip with v1 semantics.
 */
object WatchSyncContractFixtures {
    const val SAMPLE_HOST = "studio.example.test"
    const val SAMPLE_URL = "https://studio.example.test"
    const val SAMPLE_TOKEN = "tok_fixture_static_001"
    const val SAMPLE_PROFILE_ID = "profile-studio"
    const val SAMPLE_SESSION_ID = "session-fixture-1"
    const val SAMPLE_MODEL = "hermes-default"
    const val SAMPLE_TICKET_ENDPOINT = "/api/auth/ws-ticket"

    /** Static token config matching older/default phone payloads (`authKind` omitted, `version = 1`). */
    val validStaticConfigLegacy = WatchSyncContract.ConfigSyncPayload(
        url = SAMPLE_URL,
        token = SAMPLE_TOKEN,
        ticketEndpoint = SAMPLE_TICKET_ENDPOINT,
        model = SAMPLE_MODEL,
        profileId = SAMPLE_PROFILE_ID,
    )

    const val validStaticConfigJson: String =
        """{"url":"https://studio.example.test","token":"tok_fixture_static_001","ticketEndpoint":"/api/auth/ws-ticket","model":"hermes-default","profileId":"profile-studio","authKind":null,"refreshToken":null,"expiresAt":null,"version":1}"""

    /** Static token config with explicit `authKind = "static"`. */
    val validStaticConfigExplicit = validStaticConfigLegacy.copy(
        authKind = WatchSyncContract.AUTH_KIND_STATIC,
    )

    const val explicitStaticConfigJson: String =
        """{"url":"https://studio.example.test","token":"tok_fixture_static_001","ticketEndpoint":"/api/auth/ws-ticket","model":"hermes-default","profileId":"profile-studio","authKind":"static","refreshToken":null,"expiresAt":null,"version":1}"""

    /** Complete phone native PKCE grant payload — watch MUST reject and NEVER downgrade to static token. */
    val nativeGrantConfig = WatchSyncContract.ConfigSyncPayload(
        url = SAMPLE_URL,
        token = "access_fixture_native_001",
        profileId = SAMPLE_PROFILE_ID,
        authKind = WatchSyncContract.AUTH_KIND_NATIVE,
        refreshToken = "refresh_fixture_native_001",
        expiresAt = 1_800_000_000_000L,
        version = WatchSyncContract.CONFIG_VERSION,
    )

    const val nativeGrantConfigJson: String =
        """{"url":"https://studio.example.test","token":"access_fixture_native_001","ticketEndpoint":null,"model":null,"profileId":"profile-studio","authKind":"native","refreshToken":"refresh_fixture_native_001","expiresAt":1800000000000,"version":1}"""

    /** Incomplete native grant payload — rejected at `WatchSyncContract.checkConfig`. */
    const val incompleteNativeGrantJson: String =
        """{"url":"https://studio.example.test","token":"access_fixture_native_001","authKind":"native","version":1}"""

    /** Unsupported schema version — rejected at `WatchSyncContract.checkConfig`. */
    const val unsupportedVersionConfigJson: String =
        """{"url":"https://studio.example.test","token":"tok_fixture_static_001","version":2}"""

    /** Unknown authKind — rejected at `WatchSyncContract.checkConfig`. */
    const val unsupportedAuthKindConfigJson: String =
        """{"url":"https://studio.example.test","token":"tok_fixture_static_001","authKind":"oauth-device","version":1}"""

    const val malformedConfigJson: String = "not-json"

    val oversizedConfigBytes: ByteArray =
        ByteArray(WatchSyncContract.MAX_PAYLOAD_BYTES + 1) { 'x'.code.toByte() }

    val configAckAccepted = WatchSyncContract.ConfigAckPayload(
        accepted = true,
        host = SAMPLE_HOST,
    )

    const val configAckAcceptedJson: String =
        """{"accepted":true,"host":"studio.example.test","reason":null}"""

    val configAckRejectedNativeGrant = WatchSyncContract.ConfigAckPayload(
        accepted = false,
        reason = "Watch does not support native sign-in grants yet",
    )

    const val configAckRejectedNativeGrantJson: String =
        """{"accepted":false,"host":null,"reason":"Watch does not support native sign-in grants yet"}"""

    val quickPromptsPayload = WatchSyncContract.QuickPromptsSyncPayload(
        prompts = listOf("Status check", "Summarize inbox", "Check homelab"),
    )

    const val quickPromptsJson: String =
        """{"prompts":["Status check","Summarize inbox","Check homelab"]}"""

    val quickPromptsAckAccepted = WatchSyncContract.QuickPromptsAckPayload(
        accepted = true,
        count = 3,
    )

    val quickPromptsAckRejected = WatchSyncContract.QuickPromptsAckPayload(
        accepted = false,
        reason = "Invalid quick prompts payload",
    )

    val continueOnWatchPayload = WatchSyncContract.ContinueOnWatchPayload(
        sessionId = SAMPLE_SESSION_ID,
        profileId = SAMPLE_PROFILE_ID,
        version = WatchSyncContract.HANDOFF_VERSION,
    )

    const val continueOnWatchJson: String =
        """{"sessionId":"session-fixture-1","profileId":"profile-studio","version":1}"""

    val continueOnPhonePayload = WatchSyncContract.ContinueOnPhonePayload(
        sessionId = SAMPLE_SESSION_ID,
        profileId = SAMPLE_PROFILE_ID,
        version = WatchSyncContract.HANDOFF_VERSION,
    )

    const val continueOnPhoneJson: String =
        """{"sessionId":"session-fixture-1","profileId":"profile-studio","version":1}"""
}

package com.hermes.watch.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Shared Wear OS Data Layer contract between `:mobile` and `:app`. */
object WatchSyncContract {
    const val CONFIG_SYNC_PATH = "/hermes/v1/config"
    const val CONFIG_ACK_PATH = "/hermes/v1/config/ack"
    const val QUICK_PROMPTS_SYNC_PATH = "/hermes/v1/quick-prompts"
    const val QUICK_PROMPTS_ACK_PATH = "/hermes/v1/quick-prompts/ack"
    const val SESSION_HANDOFF_TO_PHONE_PATH = "/hermes/v1/handoff/to-phone"
    const val SESSION_HANDOFF_TO_WATCH_PATH = "/hermes/v1/handoff/to-watch"
    const val LINK_WATCH_URI = "hermes-watch://link-watch"
    const val HANDOFF_PHONE_URI = "hermes-watch://handoff"
    const val HANDOFF_CAPABILITY = "hermes_session_handoff"
    const val HANDOFF_VERSION = 1
    const val MAX_PAYLOAD_BYTES = 4096
    const val MAX_HANDOFF_PAYLOAD_BYTES = 1024
    const val MAX_ID_LENGTH = 128
    const val MAX_QUICK_PROMPTS = 12
    const val MAX_QUICK_PROMPT_LENGTH = 200

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._:-]{1,$MAX_ID_LENGTH}$")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** [ConfigSyncPayload.version] this build writes and the only one it accepts. Absent means 1. */
    const val CONFIG_VERSION = 1

    /** [ConfigSyncPayload.authKind] for a fixed token; null in payloads from older phones means the same. */
    const val AUTH_KIND_STATIC = "static"

    /** [ConfigSyncPayload.authKind] for a native PKCE grant: [ConfigSyncPayload.token] is its access token. */
    const val AUTH_KIND_NATIVE = "native"

    /**
     * Gateway settings the phone sends to the watch. The native grant fields are optional, so a
     * payload from an older phone still decodes. [expiresAt] is epoch milliseconds.
     *
     * [decodeConfig] rejects an unknown [version] or [authKind], and a native grant without its
     * refresh token or expiry, so the watch answers with an ack error instead of treating the payload
     * as a fixed token. Watch builds from before [version] existed ignore it and these fields.
     */
    @Serializable
    data class ConfigSyncPayload(
        val url: String,
        val token: String? = null,
        val ticketEndpoint: String? = null,
        val model: String? = null,
        val profileId: String? = null,
        val authKind: String? = null,
        val refreshToken: String? = null,
        val expiresAt: Long? = null,
        val version: Int = CONFIG_VERSION,
    ) {
        /** True for [AUTH_KIND_NATIVE]; anything else is treated as a fixed token. */
        val isNativeGrant: Boolean get() = authKind == AUTH_KIND_NATIVE

        override fun toString(): String =
            "ConfigSyncPayload(url=$url, token=${redacted(token)}, " +
                "ticketEndpoint=$ticketEndpoint, model=$model, profileId=$profileId, " +
                "authKind=$authKind, refreshToken=${redacted(refreshToken)}, expiresAt=$expiresAt, version=$version)"

        private fun redacted(value: String?): String = if (value == null) "none" else "<redacted>"
    }

    @Serializable
    data class ContinueOnPhonePayload(
        val sessionId: String,
        val profileId: String? = null,
        val version: Int = HANDOFF_VERSION,
    )

    @Serializable
    data class ContinueOnWatchPayload(
        val sessionId: String,
        val profileId: String? = null,
        val version: Int = HANDOFF_VERSION,
    )

    @Serializable
    data class ConfigAckPayload(
        val accepted: Boolean,
        val host: String? = null,
        val reason: String? = null,
    )

    @Serializable
    data class QuickPromptsSyncPayload(
        val prompts: List<String>,
    )

    @Serializable
    data class QuickPromptsAckPayload(
        val accepted: Boolean,
        val count: Int = 0,
        val reason: String? = null,
    )

    fun encodeConfig(payload: ConfigSyncPayload): ByteArray {
        val bytes = json.encodeToString(ConfigSyncPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "Config payload exceeds limit" }
        return bytes
    }

    /** Outcome of [checkConfig]: the payload, or why the watch must refuse it in its ack. */
    sealed interface ConfigDecodeResult {
        data class Accepted(val payload: ConfigSyncPayload) : ConfigDecodeResult
        data class Rejected(val reason: String) : ConfigDecodeResult
    }

    /** The accepted payload, or null when [checkConfig] rejects it. */
    fun decodeConfig(bytes: ByteArray): ConfigSyncPayload? =
        (checkConfig(bytes) as? ConfigDecodeResult.Accepted)?.payload

    /** Decodes and validates a config payload. Rejection reasons never contain payload values. */
    fun checkConfig(bytes: ByteArray): ConfigDecodeResult {
        if (bytes.size > MAX_PAYLOAD_BYTES) return ConfigDecodeResult.Rejected("Payload too large")
        val decoded = runCatching {
            json.decodeFromString(ConfigSyncPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull() ?: return ConfigDecodeResult.Rejected("Invalid payload")
        if (decoded.version != CONFIG_VERSION) return ConfigDecodeResult.Rejected("Unsupported config version")
        when (decoded.authKind) {
            null, AUTH_KIND_STATIC -> Unit
            AUTH_KIND_NATIVE -> if (decoded.token.isNullOrEmpty() || decoded.refreshToken.isNullOrEmpty() || decoded.expiresAt == null) {
                return ConfigDecodeResult.Rejected("Incomplete sign-in grant")
            }
            else -> return ConfigDecodeResult.Rejected("Unsupported sign-in kind")
        }
        return ConfigDecodeResult.Accepted(decoded.copy(profileId = decoded.profileId?.takeIf(::isValidId)))
    }

    fun encodeAck(payload: ConfigAckPayload): ByteArray =
        json.encodeToString(ConfigAckPayload.serializer(), payload).toByteArray(Charsets.UTF_8)

    fun decodeAck(bytes: ByteArray): ConfigAckPayload? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        return runCatching {
            json.decodeFromString(ConfigAckPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    fun encodeQuickPrompts(payload: QuickPromptsSyncPayload): ByteArray {
        val bytes = json.encodeToString(QuickPromptsSyncPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "Quick prompts payload exceeds limit" }
        return bytes
    }

    fun decodeQuickPrompts(bytes: ByteArray): QuickPromptsSyncPayload? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        val decoded = runCatching {
            json.decodeFromString(QuickPromptsSyncPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull() ?: return null
        if (decoded.prompts.size > MAX_QUICK_PROMPTS) return null
        val cleaned = mutableListOf<String>()
        val seen = HashSet<String>()
        for (raw in decoded.prompts) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.length > MAX_QUICK_PROMPT_LENGTH) return null
            if (trimmed.any { it.isISOControl() }) return null
            if (seen.add(trimmed)) cleaned += trimmed
        }
        return QuickPromptsSyncPayload(cleaned)
    }

    fun encodeQuickPromptsAck(payload: QuickPromptsAckPayload): ByteArray =
        json.encodeToString(QuickPromptsAckPayload.serializer(), payload).toByteArray(Charsets.UTF_8)

    fun decodeQuickPromptsAck(bytes: ByteArray): QuickPromptsAckPayload? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        return runCatching {
            json.decodeFromString(QuickPromptsAckPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    fun isValidId(id: String?): Boolean {
        if (id.isNullOrEmpty() || id.length > MAX_ID_LENGTH) return false
        if (!SAFE_ID_REGEX.matches(id)) return false
        if (id == "." || id.contains("..")) return false
        return true
    }

    fun encodeContinueOnPhone(payload: ContinueOnPhonePayload): ByteArray {
        require(payload.version == HANDOFF_VERSION) { "Unsupported handoff version: ${payload.version}" }
        require(isValidId(payload.sessionId)) { "Invalid session ID" }
        require(payload.profileId == null || isValidId(payload.profileId)) { "Invalid profile ID" }
        val bytes = json.encodeToString(ContinueOnPhonePayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_HANDOFF_PAYLOAD_BYTES) { "Handoff payload exceeds limit" }
        return bytes
    }

    fun decodeContinueOnPhone(bytes: ByteArray): ContinueOnPhonePayload? {
        val element = parseVersionedHandoffObject(bytes) ?: return null
        val decoded = runCatching {
            json.decodeFromJsonElement(ContinueOnPhonePayload.serializer(), element)
        }.getOrNull() ?: return null
        if (decoded.version != HANDOFF_VERSION) return null
        if (!isValidId(decoded.sessionId)) return null
        if (decoded.profileId != null && !isValidId(decoded.profileId)) return null
        return decoded
    }

    fun encodeContinueOnWatch(payload: ContinueOnWatchPayload): ByteArray {
        require(payload.version == HANDOFF_VERSION) { "Unsupported handoff version: ${payload.version}" }
        require(isValidId(payload.sessionId)) { "Invalid session ID" }
        require(payload.profileId == null || isValidId(payload.profileId)) { "Invalid profile ID" }
        val bytes = json.encodeToString(ContinueOnWatchPayload.serializer(), payload).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_HANDOFF_PAYLOAD_BYTES) { "Handoff payload exceeds limit" }
        return bytes
    }

    fun decodeContinueOnWatch(bytes: ByteArray): ContinueOnWatchPayload? {
        val element = parseVersionedHandoffObject(bytes) ?: return null
        val decoded = runCatching {
            json.decodeFromJsonElement(ContinueOnWatchPayload.serializer(), element)
        }.getOrNull() ?: return null
        if (decoded.version != HANDOFF_VERSION) return null
        if (!isValidId(decoded.sessionId)) return null
        if (decoded.profileId != null && !isValidId(decoded.profileId)) return null
        return decoded
    }

    private fun parseVersionedHandoffObject(bytes: ByteArray): JsonObject? {
        if (bytes.size > MAX_HANDOFF_PAYLOAD_BYTES) return null
        val obj = runCatching {
            json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
        }.getOrNull() ?: return null
        val versionPrimitive = obj["version"] as? JsonPrimitive ?: return null
        if (versionPrimitive.isString) return null
        val version = versionPrimitive.intOrNull ?: return null
        if (version != HANDOFF_VERSION) return null
        return obj
    }
}

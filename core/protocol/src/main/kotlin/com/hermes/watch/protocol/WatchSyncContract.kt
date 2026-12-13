package com.hermes.watch.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared Wear OS Data Layer contract between `:mobile` and `:app`. */
object WatchSyncContract {
    const val CONFIG_SYNC_PATH = "/hermes/v1/config"
    const val CONFIG_ACK_PATH = "/hermes/v1/config/ack"
    const val QUICK_PROMPTS_SYNC_PATH = "/hermes/v1/quick-prompts"
    const val QUICK_PROMPTS_ACK_PATH = "/hermes/v1/quick-prompts/ack"
    const val LINK_WATCH_URI = "hermes-watch://link-watch"
    const val MAX_PAYLOAD_BYTES = 4096
    const val MAX_QUICK_PROMPTS = 12
    const val MAX_QUICK_PROMPT_LENGTH = 200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    data class ConfigSyncPayload(
        val url: String,
        val token: String? = null,
        val ticketEndpoint: String? = null,
        val model: String? = null,
    ) {
        override fun toString(): String =
            "ConfigSyncPayload(url=$url, token=${if (token == null) "none" else "<redacted>"}, " +
                "ticketEndpoint=$ticketEndpoint, model=$model)"
    }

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

    fun encodeConfig(payload: ConfigSyncPayload): ByteArray =
        json.encodeToString(ConfigSyncPayload.serializer(), payload).toByteArray(Charsets.UTF_8)

    fun decodeConfig(bytes: ByteArray): ConfigSyncPayload? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        return runCatching {
            json.decodeFromString(ConfigSyncPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    fun encodeAck(payload: ConfigAckPayload): ByteArray =
        json.encodeToString(ConfigAckPayload.serializer(), payload).toByteArray(Charsets.UTF_8)

    fun decodeAck(bytes: ByteArray): ConfigAckPayload? {
        if (bytes.size > MAX_PAYLOAD_BYTES) return null
        return runCatching {
            json.decodeFromString(ConfigAckPayload.serializer(), bytes.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    fun encodeQuickPrompts(payload: QuickPromptsSyncPayload): ByteArray =
        json.encodeToString(QuickPromptsSyncPayload.serializer(), payload).toByteArray(Charsets.UTF_8)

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
}

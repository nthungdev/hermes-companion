package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.GatewayHost
import com.hermes.watch.protocol.GatewayRoute
import com.hermes.watch.protocol.GatewayUrls
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.dto.SessionMessagesResponse
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

private const val MAX_TRANSCRIPT_BYTES = 4L * 1024 * 1024

internal suspend fun readSessionTranscript(
    client: OkHttpClient,
    base: String,
    route: GatewayRoute,
    token: String?,
    sessionId: String,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): SessionTranscript = withContext(ioDispatcher) {
    require(sessionId.isNotBlank() && sessionId != "." && sessionId != "..") { "Invalid session id" }
    val segment = sessionPathSegment(sessionId)
    // The Hermes session API returns its latest page in chronological display order.
    val path = route.expand(segment) + "?order=latest&limit=500&include_compacted=true&tool_preview_chars=256"
    redactingIo("Read session transcript", token) {
        val request = Request.Builder().url(GatewayUrls.httpUrl(base, path))
        token?.takeIf { it.isNotEmpty() }?.let { request.header("Authorization", "Bearer $it") }
        val response = redactingIo("GET $path", token) { client.newCall(request.build()).await() }
        response.use {
            when (response.code) {
                404, 405, 501 -> return@use SessionTranscript.Unavailable
            }
            if (!response.isSuccessful) {
                throw GatewayException("Could not read transcript: HTTP ${response.code}", httpCode = response.code)
            }
            val source = response.body.source()
            if (source.request(MAX_TRANSCRIPT_BYTES + 1)) {
                throw GatewayException("Session transcript is too large")
            }
            val text = source.readUtf8()
            val page = runCatching { JsonRpcCodec.json.decodeFromString(SessionMessagesResponse.serializer(), text) }
                .getOrNull()
                ?: throw GatewayException("Invalid session transcript")
            // The dashboard and the API server serve the same path with different list fields.
            val rows = (if (route.host == GatewayHost.DASHBOARD) page.messages else page.data)
                ?: throw GatewayException("Invalid session transcript")
            val messages = rows.mapNotNull { message ->
                if (message.displayKind == "hidden") return@mapNotNull null
                val speaker = when (message.role) {
                    "user" -> TranscriptMessage.Speaker.USER
                    "assistant" -> TranscriptMessage.Speaker.HERMES
                    else -> return@mapNotNull null
                }
                val content = when (val value = message.content) {
                    is JsonPrimitive -> value.textContent().orEmpty()
                    is JsonArray -> value.mapNotNull textBlock@{ part ->
                        val block = part as? JsonObject ?: return@textBlock null
                        val type = (block["type"] as? JsonPrimitive)?.textContent()
                        if (type == "text") (block["text"] as? JsonPrimitive)?.textContent() else null
                    }.joinToString("\n")
                    else -> ""
                }
                content.takeIf { it.isNotBlank() }?.let { TranscriptMessage(speaker, it) }
            }
            SessionTranscript.Available(messages, hasOlderMessages = page.pagination?.hasMore == true)
        }
    }
}

internal fun sessionPathSegment(id: String): String = java.net.URLEncoder.encode(id, Charsets.UTF_8).replace("+", "%20")

private fun JsonPrimitive.textContent(): String? = contentOrNull.takeIf { isString }

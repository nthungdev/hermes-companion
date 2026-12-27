package com.hermes.watch.protocol

import com.hermes.watch.protocol.transport.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What the public `GET /api/status` says about the gateway, read before connecting. */
internal data class GatewayStatus(
    val version: String?,
    val authFlows: Set<String>,
)

/**
 * Reads [GatewayRoutes.STATUS]. The route is public, so the probe sends no credential and follows no
 * redirect. Any failure (unreachable, non-2xx, not JSON) returns null: the caller then checks the
 * version a transport reports instead. The API server host has no `/api/status`, so null is normal
 * there.
 */
internal class GatewayStatusProbe(
    client: OkHttpClient,
    timeoutMs: Long,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val http = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    suspend fun fetch(baseUrl: String): GatewayStatus? {
        val request = try {
            Request.Builder()
                .url(GatewayUrls.httpUrl(baseUrl, GatewayRoutes.STATUS.path))
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return withContext(ioDispatcher) {
            try {
                http.newCall(request).await().use { response ->
                    if (!response.isSuccessful) null else parse(response.peekBody(MAX_BODY_BYTES).string())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            }
        }
    }

    companion object {
        /** `/api/status` carries components and profiles; 1.0.3 answers in a few KiB. */
        const val MAX_BODY_BYTES = 256L * 1024

        private val json = Json { ignoreUnknownKeys = true }

        /** Null when [body] is not a JSON object. A non-string `version` counts as missing. */
        fun parse(body: String): GatewayStatus? {
            val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val version = (obj["version"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val flows = (obj["auth_flows"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                .toSet()
            return GatewayStatus(version, flows)
        }
    }
}

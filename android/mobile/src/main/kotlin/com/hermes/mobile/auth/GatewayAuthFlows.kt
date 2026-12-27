package com.hermes.mobile.auth

import com.hermes.watch.protocol.GatewayUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads the sign-in flows a gateway offers from its public `GET /api/status` (`auth_flows`). */
fun interface GatewayAuthFlows {
    /** The advertised flows, empty when the gateway lists none or cannot be reached. */
    suspend fun authFlows(baseUrl: String): Set<String>

    companion object {
        const val NATIVE_PKCE = "native_pkce"
        const val STATUS_PATH = "/api/status"
    }
}

class OkHttpGatewayAuthFlows(
    client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : GatewayAuthFlows {
    // No credential is sent, and a redirect could point anywhere: do not follow one.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun authFlows(baseUrl: String): Set<String> {
        val request = try {
            Request.Builder().url(GatewayUrls.httpUrl(GatewayUrls.normalizeBase(baseUrl), GatewayAuthFlows.STATUS_PATH))
                .header("Accept", "application/json")
                .get()
                .build()
        } catch (_: IllegalArgumentException) {
            return emptySet()
        }
        return withContext(ioDispatcher) {
            try {
                http.newCall(request).awaitResponse().use { response ->
                    if (!response.isSuccessful) return@withContext emptySet()
                    parse(response.peekBody(MAX_BODY_BYTES).string())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                emptySet()
            }
        }
    }

    internal fun parse(body: String): Set<String> {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptySet()
        val flows = obj["auth_flows"] as? JsonArray ?: return emptySet()
        return flows.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
    }

    private companion object {
        const val MAX_BODY_BYTES = 64L * 1024
    }
}

/** Enqueues the call and suspends until headers arrive. Cancelling the coroutine cancels the call. */
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            cont.resumeWithException(e)
        }
    })
}

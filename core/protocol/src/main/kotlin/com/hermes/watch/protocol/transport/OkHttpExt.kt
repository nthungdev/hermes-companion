package com.hermes.watch.protocol.transport

import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.Redaction
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Enqueues the call and suspends until headers arrive. Cancelling the coroutine cancels the call. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            cont.resumeWithException(e)
        }
    })
}

/** Runs [block] and converts IO failures into a redacted [GatewayException]. */
internal suspend fun <T> redactingIo(what: String, vararg secrets: String?, block: suspend () -> T): T =
    try {
        block()
    } catch (e: GatewayException) {
        throw e
    } catch (e: IOException) {
        throw GatewayException("$what failed: " + Redaction.redact(e.message ?: e.javaClass.simpleName, *secrets))
    }

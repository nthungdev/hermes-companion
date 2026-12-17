package com.hermes.mobile.auth

import com.hermes.watch.protocol.auth.NativeAuthClient
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import kotlin.coroutines.resume

/** What the one loopback request carried. */
sealed interface LoopbackResult {
    /** `GET <path>?code=..&state=..` with the expected state. */
    class Code(val code: String) : LoopbackResult {
        override fun toString(): String = "Code(***)"
    }

    /** The request was refused: wrong method or path, bad state, no code, a gateway `error`, or oversized headers. */
    data class Rejected(val reason: String) : LoopbackResult

    /** No request arrived before the timeout. */
    data object TimedOut : LoopbackResult

    /** [LoopbackRedirectReceiver.close] ran before a request arrived. */
    data object Closed : LoopbackResult
}

/**
 * A one-shot HTTP listener on `127.0.0.1:<ephemeral port>` that receives the native PKCE redirect.
 *
 * - It binds when constructed, so [redirectUri] is known before the browser opens.
 * - It answers one request and then closes. Connections that close, stay silent (browser
 *   preconnects) or do not finish their request head within [headDeadlineMs] do not count. The request must be `GET [path]` with a `state`
 *   equal to [expectedState] (constant-time check) and a non-empty `code`; anything else is
 *   [LoopbackResult.Rejected], and the user starts again.
 * - Request headers are capped at [maxHeaderBytes]. The whole wait is capped at [timeoutMs].
 * - The answer is a small static page that tells the user to return to Hermes. It never echoes the
 *   request, and it sets `no-store` and `no-referrer` so the code does not leak from the page.
 */
class LoopbackRedirectReceiver(
    private val expectedState: String,
    private val path: String = DEFAULT_PATH,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val maxHeaderBytes: Int = DEFAULT_MAX_HEADER_BYTES,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    /** Cap on reading one request head, so a client that trickles bytes cannot hold the listener. */
    private val headDeadlineMs: Long = DEFAULT_HEAD_DEADLINE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) : Closeable {
    // A small backlog so a browser preconnect cannot crowd out the real request while it is read.
    private val server: ServerSocket = ServerSocket(0, BACKLOG, LOOPBACK)

    @Volatile private var closed = false

    val port: Int = server.localPort

    /** The `redirect_uri` to send to `/auth/native/authorize`. */
    val redirectUri: String = "http://127.0.0.1:$port$path"

    /**
     * Waits on a background thread for the redirect. Cancelling the caller closes the socket. Call it
     * once; the receiver is closed when it returns.
     */
    suspend fun await(): LoopbackResult = suspendCancellableCoroutine { cont ->
        val worker = Thread({
            // Any failure must still resume the caller, or its coroutine would wait forever.
            val result = try {
                receive()
            } catch (e: Throwable) {
                LoopbackResult.Rejected("Listener failed: ${e.javaClass.simpleName}")
            } finally {
                close()
            }
            if (cont.isActive) cont.resume(result)
        }, "hermes-loopback-$port")
        worker.isDaemon = true
        cont.invokeOnCancellation { close() }
        worker.start()
    }

    override fun close() {
        closed = true
        try {
            server.close()
        } catch (_: IOException) {
            // Already closed.
        }
    }

    private fun receive(): LoopbackResult {
        val deadline = clock() + timeoutMs
        while (true) {
            val remaining = deadline - clock()
            if (remaining <= 0) return LoopbackResult.TimedOut
            val socket = try {
                server.soTimeout = remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
                server.accept()
            } catch (_: SocketTimeoutException) {
                return LoopbackResult.TimedOut
            } catch (e: IOException) {
                return if (closed) LoopbackResult.Closed else LoopbackResult.Rejected("Listener failed: ${e.javaClass.simpleName}")
            }
            // A connection that stalls or trickles past the head deadline is dropped and the next one is read.
            val handled = socket.use { handle(it) }
            if (handled != null) return handled
        }
    }

    /** Returns null for a connection that sent no request line. */
    private fun handle(socket: Socket): LoopbackResult? {
        socket.soTimeout = readTimeoutMs
        val head = try {
            readHead(socket, socket.getInputStream().buffered())
        } catch (_: SocketTimeoutException) {
            null
        } catch (_: IOException) {
            null
        }
        if (head == null) return null
        if (head is Head.TooLarge) {
            respond(socket, 431, "Request Header Fields Too Large", FAILURE_PAGE)
            return LoopbackResult.Rejected("Request headers are larger than $maxHeaderBytes bytes")
        }
        val requestLine = (head as Head.Lines).requestLine
        val result = evaluate(requestLine)
        if (result is LoopbackResult.Code) {
            respond(socket, 200, "OK", SUCCESS_PAGE)
        } else {
            respond(socket, 400, "Bad Request", FAILURE_PAGE)
        }
        return result
    }

    private fun evaluate(requestLine: String): LoopbackResult {
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !parts[2].startsWith("HTTP/")) return LoopbackResult.Rejected("Malformed request line")
        if (parts[0] != "GET") return LoopbackResult.Rejected("Unexpected method ${parts[0].take(16)}")
        val target = parts[1]
        val requestPath = target.substringBefore('?').substringBefore('#')
        if (requestPath != path) return LoopbackResult.Rejected("Unexpected path")
        val query = parseQuery(if ('?' in target) target.substringAfter('?').substringBefore('#') else "")
            ?: return LoopbackResult.Rejected("Malformed query")
        if (!NativeAuthClient.stateMatches(expectedState, query["state"])) {
            return LoopbackResult.Rejected("State mismatch")
        }
        query["error"]?.let { error ->
            return LoopbackResult.Rejected("Gateway refused sign-in: ${error.filter { it.isLetterOrDigit() || it == '_' }.take(64)}")
        }
        val code = query["code"]?.takeIf { it.isNotEmpty() } ?: return LoopbackResult.Rejected("Missing code")
        return LoopbackResult.Code(code)
    }

    private sealed interface Head {
        class Lines(val requestLine: String) : Head
        data object TooLarge : Head
    }

    /** Reads the request line and headers up to the blank line, counting bytes against the cap. */
    private fun readHead(socket: Socket, input: InputStream): Head? {
        val deadline = clock() + headDeadlineMs
        val line = StringBuilder()
        var requestLine: String? = null
        var total = 0
        while (true) {
            val remaining = deadline - clock()
            if (remaining <= 0) throw SocketTimeoutException("Request head took longer than $headDeadlineMs ms")
            socket.soTimeout = minOf(readTimeoutMs.toLong(), remaining).toInt().coerceAtLeast(1)
            val b = input.read()
            if (b < 0) return requestLine?.let { Head.Lines(it) }
            total++
            if (total > maxHeaderBytes) return Head.TooLarge
            if (b == '\n'.code) {
                val text = line.toString().trimEnd('\r')
                line.setLength(0)
                if (requestLine == null) {
                    if (text.isEmpty()) continue
                    requestLine = text
                } else if (text.isEmpty()) {
                    return Head.Lines(requestLine)
                }
            } else {
                line.append(b.toChar())
            }
        }
    }

    private fun respond(socket: Socket, status: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        try {
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.ISO_8859_1))
                write(bytes)
                flush()
            }
        } catch (_: IOException) {
            // The browser went away; the result stands.
        }
    }

    companion object {
        const val DEFAULT_PATH = "/cb"
        const val DEFAULT_TIMEOUT_MS = 600_000L
        const val DEFAULT_MAX_HEADER_BYTES = 64 * 1024
        const val DEFAULT_READ_TIMEOUT_MS = 5_000
        const val DEFAULT_HEAD_DEADLINE_MS = 5_000L
        private const val BACKLOG = 4
        private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        /** Decodes `a=b&c=d`. A repeated key or a bad escape makes the whole query invalid. */
        internal fun parseQuery(raw: String): Map<String, String>? {
            if (raw.isEmpty()) return emptyMap()
            val out = HashMap<String, String>()
            for (pair in raw.split('&')) {
                if (pair.isEmpty()) continue
                val key = decode(pair.substringBefore('=')) ?: return null
                val value = decode(pair.substringAfter('=', "")) ?: return null
                if (out.put(key, value) != null) return null
            }
            return out
        }

        private fun decode(text: String): String? =
            try {
                URLDecoder.decode(text, Charsets.UTF_8.name())
            } catch (_: IllegalArgumentException) {
                null
            }

        private val SUCCESS_PAGE = page("Signed in", "Return to Hermes. You can close this tab.")
        private val FAILURE_PAGE = page("Sign-in failed", "Return to Hermes and try again.")

        private fun page(title: String, message: String) =
            "<!doctype html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>Hermes</title><style>body{font-family:sans-serif;margin:3em 1.5em;text-align:center}</style>" +
                "</head><body><h2>$title</h2><p>$message</p></body></html>"
    }
}

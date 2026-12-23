package com.hermes.mobile.testing

import com.hermes.mobile.ui.chat.AttachmentSource
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayConfig
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.StagedDocument
import com.hermes.watch.protocol.StagedImage
import com.hermes.watch.protocol.TransportMode
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

val everyAttachmentCapability = setOf("file.attach", "image.attach_bytes")

val pngBytes = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 1, 2)
val textBytes = "Agenda\n1. Review".toByteArray()

/** A picked file a test controls. */
class FakeSource(
    private val name: String,
    private val bytes: ByteArray,
    private val mimeType: String? = null,
    private val reportedSize: Long? = bytes.size.toLong(),
    private val failure: Exception? = null,
) : AttachmentSource {
    var reads = 0

    override suspend fun describe() = AttachmentSource.Description(name, mimeType, reportedSize)

    override suspend fun read(limit: Int): ByteArray {
        reads++
        failure?.let { throw it }
        return bytes.copyOf(minOf(limit, bytes.size))
    }
}

/** A gateway client whose attachment support and answers a test controls. */
class FakeAttachmentClient(
    private val base: HermesGatewayClient = FakeRawGatewayClient(),
) : HermesGatewayClient by base {
    @Volatile var capabilities: Set<String> = everyAttachmentCapability
    @Volatile var sessionAuthority = true
    @Volatile var mode = TransportMode.WEBSOCKET_RPC

    /** "create s1", "document s1 agenda.txt", "image s1 trail.png", in order. */
    val calls = CopyOnWriteArrayList<String>()
    /** Session, text and the image paths of every prompt. */
    val prompts = CopyOnWriteArrayList<Triple<String, String, List<String>>>()

    /** Replaces every upload answer when set. */
    @Volatile var uploadFailure: GatewayOpResult<Nothing>? = null
    /** Thrown by the next prompts when set. */
    @Volatile var submitFailure: Exception? = null
    /** Holds uploads until completed, even after the caller gave up. */
    @Volatile var hold: CompletableDeferred<Unit>? = null
    private var sessions = 0

    private val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = state

    override suspend fun connect(config: GatewayConfig): Result<ConnectionState.Connected> =
        Result.success(connected().also { state.value = it })

    override suspend fun disconnect() {
        state.value = ConnectionState.Disconnected
    }

    fun emit(connection: ConnectionState) {
        state.value = connection
    }

    fun connected() = ConnectionState.Connected(
        mode = mode,
        runtime = RuntimeInfo(capabilities = capabilities),
        approvalsSupported = true,
        features = GatewayFeatures(capabilities = capabilities, sessionAuthority = sessionAuthority),
    )

    override suspend fun createSession(title: String?): String = "s${++sessions}".also { calls += "create $it" }

    override suspend fun attachDocument(
        sessionId: String,
        name: String,
        mimeType: String?,
        bytes: ByteArray,
    ): GatewayOpResult<StagedDocument> {
        calls += "document $sessionId $name"
        await()
        return uploadFailure ?: GatewayOpResult.Ok(StagedDocument(sessionId, name, "@file:attachments/$name"))
    }

    override suspend fun attachImage(sessionId: String, name: String, bytes: ByteArray): GatewayOpResult<StagedImage> {
        calls += "image $sessionId $name"
        await()
        return uploadFailure ?: GatewayOpResult.Ok(StagedImage(sessionId, name, "/srv/cache/$name", "image/png"))
    }

    override suspend fun submitPrompt(sessionId: String, text: String, model: String?): String =
        submitPromptWithImages(sessionId, text, emptyList(), model)

    override suspend fun submitPromptWithImages(
        sessionId: String,
        text: String,
        images: List<StagedImage>,
        model: String?,
    ): String {
        submitFailure?.let { throw it }
        prompts += Triple(sessionId, text, images.map { it.path })
        return "t${prompts.size}"
    }

    private suspend fun await() {
        val gate = hold ?: return
        withContext(NonCancellable) { gate.await() }
    }
}

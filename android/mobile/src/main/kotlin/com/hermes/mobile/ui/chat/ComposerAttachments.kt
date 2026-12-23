package com.hermes.mobile.ui.chat

import com.hermes.mobile.data.AttachmentAccess
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileAttachments
import com.hermes.watch.protocol.AttachmentKind
import com.hermes.watch.protocol.AttachmentRejection
import com.hermes.watch.protocol.AttachmentRules
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.StagedDocument
import com.hermes.watch.protocol.StagedImage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A file the user picked. Both calls may throw [SecurityException] or [IOException]. */
interface AttachmentSource {
    data class Description(val name: String?, val mimeType: String?, val byteSize: Long?)

    suspend fun describe(): Description

    /** At most [limit] bytes from the start of the file. */
    suspend fun read(limit: Int): ByteArray
}

/** One chip in the composer. It has a [document] or an [image] once the gateway acknowledged it. */
data class ComposerAttachment(
    val id: String,
    val kind: AttachmentKind,
    val name: String,
    val byteSize: Long?,
    val document: StagedDocument? = null,
    val image: StagedImage? = null,
) {
    val uploading: Boolean get() = document == null && image == null
    val sessionId: String? get() = document?.sessionId ?: image?.sessionId

    fun toChatAttachment() = ChatAttachment(
        id = id,
        name = name,
        byteSize = byteSize,
        isImage = kind == AttachmentKind.IMAGE,
        uploading = uploading,
        promptReference = document?.reference,
    )
}

data class ComposerAttachmentsState(
    /** Kinds the live connection offers and has not refused. */
    val documents: Boolean = false,
    val images: Boolean = false,
    val items: List<ComposerAttachment> = emptyList(),
    val error: String? = null,
) {
    val uploading: Boolean get() = items.any { it.uploading }
    val full: Boolean get() = items.size >= AttachmentRules.MAX_STAGED
}

/** The files taken out of the composer for one send, with the chat and connection they belong to. */
internal class StagedBatch(val items: List<ComposerAttachment>, val chat: Long, val access: AttachmentAccess?) {
    val images: List<StagedImage> get() = items.mapNotNull { it.image }

    /** [prompt] with the `@file:` reference of each document below it. */
    fun promptText(prompt: String): String {
        val references = items.mapNotNull { it.document?.reference }
        return if (references.isEmpty()) prompt else prompt + "\n\n" + references.joinToString("\n")
    }
}

/**
 * The files staged for the next prompt of the open chat. Everything here belongs to one chat on one
 * connection: [reset] (another chat or profile) and a changed connection drop it and cancel uploads.
 */
class ComposerAttachments internal constructor(
    private val scope: CoroutineScope,
    private val gateway: MobileAttachments?,
    /** The open chat's session, created first for a new chat. */
    private val session: suspend () -> String,
) {
    private val _state = MutableStateFlow(ComposerAttachmentsState())
    val state: StateFlow<ComposerAttachmentsState> = _state.asStateFlow()

    private class Pick(val kind: AttachmentKind, val chat: Long, val profile: GatewayProfileScope)

    private var access: AttachmentAccess? = null
    private val refused = mutableSetOf<AttachmentKind>()
    private val jobs = mutableMapOf<String, Job>()
    private val uploads = Mutex()
    private var pick: Pick? = null
    private var chat = 0L
    private var nextId = 0

    init {
        gateway?.let { source ->
            scope.launch {
                source.attachmentAccess.collect { next ->
                    val previous = access
                    access = next
                    if (next?.profile != previous?.profile || next?.connection != previous?.connection) {
                        refused.clear()
                        if (_state.value.items.isNotEmpty()) {
                            drop(CONNECTION_CHANGED)
                        } else if (previous != null && next != null) {
                            // A new connection answers for itself. A notice about a lost one stays.
                            _state.update { it.copy(error = null) }
                        }
                    }
                    publishAccess()
                }
            }
        }
    }

    /** The chat changed: nothing staged or picked for the old one carries over. */
    fun reset() {
        chat++
        drop(error = null)
    }

    /** Call before opening a picker, so its result is tied to the chat it was opened from. */
    fun pickStarted(kind: AttachmentKind): Boolean {
        val offered = access ?: return false
        pick = Pick(kind, chat, offered.profile)
        return true
    }

    /** The picker's answer. [source] is null when the user backed out. */
    fun picked(kind: AttachmentKind, source: AttachmentSource?) {
        val started = pick.takeIf { it?.kind == kind }
        pick = null
        if (source == null) return
        if (started == null || started.chat != chat || started.profile != access?.profile) {
            showError("The chat changed. Attach the file again.")
            return
        }
        add(kind, source)
    }

    fun pickFailed() {
        pick = null
        showError("No app on this phone can pick files.")
    }

    fun add(kind: AttachmentKind, source: AttachmentSource) {
        val gateway = gateway ?: return
        val offered = access
        if (offered == null || !offers(kind)) return showError(UNAVAILABLE)
        if (_state.value.full) return showError("You can attach up to ${AttachmentRules.MAX_STAGED} files.")
        val id = "staged-${++nextId}"
        val started = chat
        _state.update { it.copy(items = it.items + ComposerAttachment(id, kind, PENDING_NAME, null), error = null) }
        // Registered before it starts, so a job that ends at once still removes itself.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var name = "the file"
            try {
                // One at a time: a single file in memory, and one session for a new chat.
                uploads.withLock {
                    val description = source.describe()
                    name = AttachmentRules.displayName(description.name)
                    edit(id) { it.copy(name = name, byteSize = description.byteSize) }
                    if ((description.byteSize ?: 0) > AttachmentRules.MAX_BYTES) {
                        return@withLock fail(id, tooLarge(name))
                    }
                    val bytes = source.read(AttachmentRules.MAX_BYTES + 1)
                    AttachmentRules.rejection(kind, name, description.mimeType, bytes)?.let {
                        return@withLock fail(id, rejectionMessage(it, kind, name))
                    }
                    edit(id) { it.copy(byteSize = bytes.size.toLong()) }
                    val sessionId = session()
                    val result = withContext(offered.profile) {
                        if (kind == AttachmentKind.IMAGE) {
                            gateway.attachImage(sessionId, name, bytes)
                        } else {
                            gateway.attachDocument(sessionId, name, description.mimeType, bytes)
                        }
                    }
                    if (started == chat) settle(id, kind, name, sessionId, result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                fail(id, "Permission to read $name was denied.")
            } catch (_: IOException) {
                fail(id, "Couldn't read $name.")
            } catch (_: Exception) {
                fail(id, "Couldn't upload $name.")
            } finally {
                jobs.remove(id)
            }
        }
        jobs[id] = job
        job.start()
    }

    /** Takes a chip out before send. A prompt names what it carries, so this is never sent later. */
    fun remove(id: String) {
        jobs.remove(id)?.cancel()
        _state.update { current -> current.copy(items = current.items.filterNot { it.id == id }, error = null) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Takes the acknowledged files out of the composer for a send. */
    internal fun takeForSend(): StagedBatch {
        val ready = _state.value.items.filterNot { it.uploading }
        _state.update { it.copy(items = it.items - ready.toSet(), error = null) }
        return StagedBatch(ready, chat, access)
    }

    /**
     * Puts [batch] back when the send never reached the gateway. After a chat change there is nothing to
     * restore. After a connection change, or for another session than [sessionId], the files have to be
     * attached again.
     */
    internal fun restore(batch: StagedBatch, sessionId: String?) {
        if (batch.chat != chat || batch.items.isEmpty()) return
        if (access == null || access != batch.access) return showError(CONNECTION_CHANGED)
        val sendable = batch.items.filter { it.sessionId == sessionId }
        _state.update { it.copy(items = sendable + it.items) }
        if (sendable.size < batch.items.size) showError("Attach the files again in this chat.")
    }

    private fun settle(
        id: String,
        kind: AttachmentKind,
        name: String,
        sessionId: String,
        result: GatewayOpResult<Any>,
    ) {
        val kinds = if (kind == AttachmentKind.IMAGE) "images" else "documents"
        when (result) {
            is GatewayOpResult.Ok -> when (val ack = result.value) {
                // An acknowledgement for any other session is not one for this chat.
                is StagedImage -> if (ack.sessionId == sessionId) edit(id) { it.copy(image = ack) } else fail(id, notAccepted(name))
                is StagedDocument ->
                    if (ack.sessionId == sessionId) edit(id) { it.copy(document = ack) } else fail(id, notAccepted(name))
                else -> fail(id, notAccepted(name))
            }
            GatewayOpResult.Denied -> refuse(id, kind, "The gateway refused $kinds for this sign-in.")
            GatewayOpResult.Unavailable -> refuse(id, kind, "This gateway doesn't take $kinds.")
            GatewayOpResult.Malformed -> fail(id, notAccepted(name))
            is GatewayOpResult.Conflict, is GatewayOpResult.Failed -> fail(id, "Couldn't upload $name.")
        }
    }

    /** Hides the control for [kind] until the next connection. */
    private fun refuse(id: String, kind: AttachmentKind, message: String) {
        refused += kind
        _state.value.items.filter { it.kind == kind && it.uploading && it.id != id }.forEach { remove(it.id) }
        fail(id, message)
        publishAccess()
    }

    private fun offers(kind: AttachmentKind) =
        if (kind == AttachmentKind.IMAGE) _state.value.images else _state.value.documents

    private fun publishAccess() = _state.update {
        it.copy(
            documents = access?.documents == true && AttachmentKind.DOCUMENT !in refused,
            images = access?.images == true && AttachmentKind.IMAGE !in refused,
        )
    }

    private fun drop(error: String?) {
        jobs.values.toList().forEach(Job::cancel)
        jobs.clear()
        _state.update { it.copy(items = emptyList(), error = error) }
    }

    private fun edit(id: String, change: (ComposerAttachment) -> ComposerAttachment) = _state.update { current ->
        current.copy(items = current.items.map { if (it.id == id) change(it) else it })
    }

    private fun fail(id: String, message: String) = _state.update { current ->
        // A removed chip reports nothing.
        if (current.items.none { it.id == id }) current
        else current.copy(items = current.items.filterNot { it.id == id }, error = message)
    }

    private fun showError(message: String) = _state.update { it.copy(error = message) }

    private fun tooLarge(name: String) = "$name is larger than ${AttachmentRules.MAX_BYTES / (1024 * 1024)} MB."

    private fun notAccepted(name: String) = "The gateway didn't accept $name."

    private fun rejectionMessage(rejection: AttachmentRejection, kind: AttachmentKind, name: String) = when (rejection) {
        AttachmentRejection.EMPTY -> "$name is empty."
        AttachmentRejection.TOO_LARGE -> tooLarge(name)
        AttachmentRejection.UNSUPPORTED_TYPE ->
            if (kind == AttachmentKind.IMAGE) "$name isn't a PNG, JPEG, GIF or WebP image."
            else "$name isn't a supported document. Add pictures with Add image."
    }

    private companion object {
        const val PENDING_NAME = "Reading file"
        const val UNAVAILABLE = "Attachments aren't available on this connection."
        const val CONNECTION_CHANGED = "The connection changed. Attach your files again."
    }
}

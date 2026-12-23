package com.hermes.mobile.ui.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.hermes.mobile.ui.DraftKey
import com.hermes.watch.protocol.AttachmentKind
import com.hermes.watch.protocol.AttachmentRules
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens the system pickers for [attachments]. Both grant access to the one chosen file, so the app
 * asks for no storage permission.
 */
@Composable
internal fun rememberAttachmentPicker(attachments: ComposerAttachments): (AttachmentKind) -> Unit {
    val context = LocalContext.current.applicationContext
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        attachments.picked(AttachmentKind.DOCUMENT, uri?.let { ContentAttachmentSource(context, it) })
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        attachments.picked(AttachmentKind.IMAGE, uri?.let { ContentAttachmentSource(context, it) })
    }
    return remember(attachments, documents, images) {
        { kind ->
            if (attachments.pickStarted(kind)) {
                runCatching {
                    if (kind == AttachmentKind.IMAGE) {
                        images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        documents.launch(AttachmentRules.DOCUMENT_PICKER_TYPES.toTypedArray())
                    }
                }.onFailure { attachments.pickFailed() }
            }
        }
    }
}

/**
 * A picked content URI. Only another app's `content` URI is read: a `file` path or this app's own
 * provider would let a hostile picker send the app's private files to the gateway.
 */
internal class ContentAttachmentSource(private val context: Context, private val uri: Uri) : AttachmentSource {
    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun describe(): AttachmentSource.Description = withContext(Dispatchers.IO) {
        requireForeignContent()
        var name: String? = null
        var size: Long? = null
        // A provider without these columns still has readable bytes.
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                val nameColumn = row.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = row.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0 && !row.isNull(nameColumn)) name = row.getString(nameColumn)
                if (sizeColumn >= 0 && !row.isNull(sizeColumn)) size = row.getLong(sizeColumn)
            }
        }
        AttachmentSource.Description(name ?: uri.lastPathSegment, resolver.getType(uri), size)
    }

    override suspend fun read(limit: Int): ByteArray = withContext(Dispatchers.IO) {
        requireForeignContent()
        val stream = resolver.openInputStream(uri) ?: throw IOException("No stream")
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (out.size() < limit) {
                val read = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun requireForeignContent() {
        // Without the user ID prefix Android accepts, as in `0@authority`.
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        // Any provider this app declares, whatever its authority is called.
        val owner = context.packageManager.resolveContentProvider(authority, 0)?.packageName
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || owner == context.packageName ||
            authority.equals(context.packageName, ignoreCase = true) ||
            authority.startsWith(context.packageName + ".", ignoreCase = true)
        ) {
            throw SecurityException("Only another app's content can be attached")
        }
    }
}

/**
 * False for a new chat drafted in a project. Staging creates the session before any prompt, and it
 * would be created outside that project.
 */
internal fun allowsStaging(sessionId: String?, draftKey: DraftKey?): Boolean =
    sessionId != null || draftKey?.projectId.isNullOrBlank()

/** The Add-to-chat rows the connection allows. Empty when it takes neither kind. */
internal fun attachmentOptions(state: ComposerAttachmentsState, pick: (AttachmentKind) -> Unit): List<AddToChatOption> {
    val limit = "${AttachmentRules.MAX_BYTES / (1024 * 1024)} MB"
    val full = "Limit of ${AttachmentRules.MAX_STAGED} files reached"
    return listOfNotNull(
        AddToChatOption(
            id = "attach-image",
            label = "Add image",
            supportingText = if (state.full) full else "PNG, JPEG, GIF, WebP · $limit",
            enabled = !state.full,
            icon = Icons.Outlined.Image,
            onSelect = { pick(AttachmentKind.IMAGE) },
        ).takeIf { state.images },
        AddToChatOption(
            id = "attach-document",
            label = "Add document",
            supportingText = if (state.full) full else "Text, PDF, Office · $limit",
            enabled = !state.full,
            icon = Icons.Outlined.Description,
            onSelect = { pick(AttachmentKind.DOCUMENT) },
        ).takeIf { state.documents },
    )
}

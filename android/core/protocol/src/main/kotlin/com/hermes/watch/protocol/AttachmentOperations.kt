package com.hermes.watch.protocol

enum class AttachmentKind { DOCUMENT, IMAGE }

/** Why [AttachmentRules] refused a file before anything was sent. */
enum class AttachmentRejection { EMPTY, TOO_LARGE, UNSUPPORTED_TYPE }

/** What `file.attach` acknowledged. [reference] is the `@file:` text a prompt carries to name the file. */
data class StagedDocument(val sessionId: String, val name: String, val reference: String)

/** What `image.attach_bytes` acknowledged. A prompt names the image by [path] and [mimeType]. */
data class StagedImage(val sessionId: String, val name: String, val path: String, val mimeType: String)

/**
 * Optional staging of files for the next prompt of one session. Implementations check the matching
 * [GatewayFeature] for each kind and send nothing for a file [AttachmentRules] refuses. A result is
 * [GatewayOpResult.Ok] only when the gateway acknowledged the upload.
 */
interface AttachmentOperations {
    suspend fun attachDocument(sessionId: String, name: String, mimeType: String?, bytes: ByteArray): GatewayOpResult<StagedDocument> =
        GatewayOpResult.Unavailable

    suspend fun attachImage(sessionId: String, name: String, bytes: ByteArray): GatewayOpResult<StagedImage> =
        GatewayOpResult.Unavailable
}

/** The client's own limits and type rules. The gateway applies its own on top. */
object AttachmentRules {
    /** Base64 in one frame must stay under OkHttp's 16 MiB WebSocket send queue. */
    const val MAX_BYTES = 8 * 1024 * 1024

    /** Staged files per prompt. A session authority refuses more images than this. */
    const val MAX_STAGED = 10

    private const val MAX_NAME_CHARS = 120

    /** The image types a session authority admits with a prompt. */
    val IMAGE_TYPES = listOf("image/png", "image/jpeg", "image/gif", "image/webp")

    private val documentTypes = listOf(
        "application/pdf",
        "application/json",
        "application/xml",
        "application/yaml",
        "application/x-yaml",
        "application/toml",
        "application/rtf",
        "application/msword",
        "application/vnd.ms-excel",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
    )

    /** MIME types a document picker offers. */
    val DOCUMENT_PICKER_TYPES: List<String> = listOf("text/*") + documentTypes

    /** Extensions accepted when a provider reports no useful type, such as `application/octet-stream`. */
    private val documentExtensions = mapOf(
        "txt" to "text/plain", "log" to "text/plain", "md" to "text/markdown", "markdown" to "text/markdown",
        "csv" to "text/csv", "tsv" to "text/tab-separated-values", "json" to "application/json",
        "xml" to "application/xml", "yaml" to "application/yaml", "yml" to "application/yaml",
        "toml" to "application/toml", "kt" to "text/plain", "kts" to "text/plain", "java" to "text/plain",
        "py" to "text/plain", "js" to "text/plain", "ts" to "text/plain", "sh" to "text/plain",
        "go" to "text/plain", "rs" to "text/plain", "swift" to "text/plain", "c" to "text/plain",
        "h" to "text/plain", "cpp" to "text/plain", "sql" to "text/plain", "html" to "text/html",
        "css" to "text/css",
    )

    /** The image type the bytes really are, else null. The declared type and the name are not trusted. */
    fun imageType(bytes: ByteArray): String? = when {
        bytes.startsWith(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
        bytes.startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
        bytes.startsWithAscii("GIF87a") || bytes.startsWithAscii("GIF89a") -> "image/gif"
        bytes.startsWithAscii("RIFF") && bytes.startsWithAscii("WEBP", offset = 8) -> "image/webp"
        else -> null
    }

    /** The type to upload a document as, or null when it is not an accepted document. */
    fun documentType(name: String, declared: String?): String? {
        val type = declared?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (type in documentTypes || type.startsWith("text/") && type.length > "text/".length && type.all(::isTypeChar)) return type
        if (type.startsWith("image/") || type.startsWith("audio/") || type.startsWith("video/")) return null
        return documentExtensions[name.substringAfterLast('.', "").lowercase()]
    }

    private fun isTypeChar(c: Char) = c in 'a'..'z' || c in '0'..'9' || c in "/.+-_"

    /** Why [bytes] may not be staged as [kind], or null when they may. */
    fun rejection(kind: AttachmentKind, name: String, declared: String?, bytes: ByteArray): AttachmentRejection? = when {
        bytes.isEmpty() -> AttachmentRejection.EMPTY
        bytes.size > MAX_BYTES -> AttachmentRejection.TOO_LARGE
        kind == AttachmentKind.IMAGE && imageType(bytes) == null -> AttachmentRejection.UNSUPPORTED_TYPE
        // A picture renamed to a document is still a picture.
        kind == AttachmentKind.DOCUMENT && (imageType(bytes) != null || documentType(name, declared) == null) ->
            AttachmentRejection.UNSUPPORTED_TYPE
        else -> null
    }

    /** A bare file name, safe to show and to send: no directories, control or direction characters. */
    fun displayName(raw: String?): String {
        val base = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val clean = base.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().trimStart('.')
        if (clean.length <= MAX_NAME_CHARS) return clean.ifEmpty { "attachment" }
        val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 }?.let { ".$it" }.orEmpty()
        return clean.take(MAX_NAME_CHARS - extension.length) + extension
    }

    private fun ByteArray.startsWith(vararg head: Int): Boolean =
        size >= head.size && head.indices.all { this[it] == head[it].toByte() }

    private fun ByteArray.startsWithAscii(text: String, offset: Int = 0): Boolean =
        size >= offset + text.length && text.indices.all { this[offset + it] == text[it].code.toByte() }
}

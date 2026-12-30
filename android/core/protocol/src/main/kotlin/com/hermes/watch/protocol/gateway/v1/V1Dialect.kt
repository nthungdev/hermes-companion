package com.hermes.watch.protocol.gateway.v1

import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalJob
import com.hermes.watch.protocol.ApprovalPromptEvent
import com.hermes.watch.protocol.AttachmentRules
import com.hermes.watch.protocol.DialectHandshake
import com.hermes.watch.protocol.GatewayDialect
import com.hermes.watch.protocol.GatewayException
import com.hermes.watch.protocol.ConnectorStatus
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayHello
import com.hermes.watch.protocol.GatewayNotification
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.GatewayRoutine
import com.hermes.watch.protocol.GatewaySkill
import com.hermes.watch.protocol.OpenRequest
import com.hermes.watch.protocol.ProjectSession
import com.hermes.watch.protocol.PromptRef
import com.hermes.watch.protocol.ReplayCheckpoint
import com.hermes.watch.protocol.SessionConnectorStatus
import com.hermes.watch.protocol.ReplayPage
import com.hermes.watch.protocol.RoutineStatus
import com.hermes.watch.protocol.RpcCall
import com.hermes.watch.protocol.RuntimeDescription
import com.hermes.watch.protocol.SessionMutationReceipt
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.StagedDocument
import com.hermes.watch.protocol.StagedImage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.WireApproval
import com.hermes.watch.protocol.WireTurnEvent
import com.hermes.watch.protocol.rpc.JsonRpcCodec
import com.hermes.watch.protocol.sse.HermesEventMapper
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/**
 * The `hermes-gateway-v1` contract of Hermes 1.0.3 to 1.1.2, as pinned in `contract/v1/`:
 *
 * - Every notification is `method: "event"` with `params: {type, session_id, seq, payload}`.
 *   `gateway.ready` carries no `session_id` or `seq`.
 * - A turn is `message.start` (with `turn_id`), `message.interim`, `message.delta`, `tool.start`,
 *   `tool.complete` and ends with `message.complete`, whose `status` is `complete`, `error` or
 *   `interrupted`. Only `message.*` events carry `turn_id`; the transport gives the others the turn
 *   in flight.
 * - `prompt.submit` returns no turn id, so [decodeTurnId] returns null and the transport waits for
 *   `message.start`.
 * - `session.interrupt` cancels the running turn.
 * - When `gateway.ready` says `session_authority`, session verbs go to the gateway's session
 *   authority, which checks the `x-canonical-methods` shapes: `prompt.submit` needs a
 *   `submission_id`, `session.interrupt` the session's `execution_generation`, and a session must be
 *   resumed on the connection before it takes a prompt.
 * - Approvals are `approval` server requests answered with `{choice}`. `approval.cancelled` and
 *   `request.cancel` withdraw them. A session authority sends `approval.request` and `approval.settled`
 *   events instead, lists open prompts in `session.resume`, and takes the answer as `approval.respond`.
 * - Since 1.1.0 an approval can also ask about scheduled jobs. An allow must name the jobs it keeps.
 * - Since 1.1.2 a guarded file write has its change in `command`, and again in `file_diff`, which the app
 *   shows only in the raw request.
 */
internal object V1Dialect : GatewayDialect {
    private val json = JsonRpcCodec.json

    private const val KIND_COMMAND = "command"
    private const val KIND_SCHEDULE = "schedule"
    private const val KIND_SCHEDULE_EDIT = "schedule_edit"

    /** The approval kinds of 1.1.2. Any other can only be declined, because this app cannot say what it allows. */
    private val KNOWN_KINDS = setOf(KIND_COMMAND, "access", "network", KIND_SCHEDULE, KIND_SCHEDULE_EDIT)

    private const val MAX_SKILL_TEXT = 200
    private const val MAX_CONNECTOR_NAME = 64
    /**
     * The slug format the gateway accepts in `connectors.connect`. Its list result does not enforce
     * it. A slug has no room for an address, an email or a sentence.
     */
    private val CONNECTOR_SLUG = Regex("[a-z0-9][a-z0-9_-]*")
    private val HIDDEN_CHARACTERS = setOf(
        Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
    )

    override val subprotocol: String = V1Names.SUBPROTOCOL

    override val readyNotification: String = V1Names.GATEWAY_READY

    override fun handshake(identity: ClientIdentity) = DialectHandshake(
        capabilities = RpcCall(
            V1Names.CLIENT_CAPABILITIES,
            encode(
                ClientCapabilitiesParams.serializer(),
                ClientCapabilitiesParams(true, ClientInfo(identity.name, identity.version, identity.platform)),
            ),
        ),
        approvalsNegotiated = { result ->
            result
                ?.let { decodeOrNull(ClientCapabilitiesResult.serializer(), it) }
                ?.let { V1Names.APPROVAL in it.serverRequests }
        },
    )

    override fun describe() = RpcCall(V1Names.RUNTIME_DESCRIBE, null)

    override fun decodeRuntime(result: JsonElement?): RuntimeDescription {
        val describe = decodeResult(V1Names.RUNTIME_DESCRIBE, RuntimeDescribeResult.serializer(), result)
        val capabilities = (describe.capabilities as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .toSet()
        return RuntimeDescription(version = null, models = emptyList(), defaultModel = null, capabilities = capabilities)
    }

    override fun listSessions(limit: Int) =
        RpcCall(V1Names.SESSION_LIST, encode(SessionListParams.serializer(), SessionListParams(limit)))

    override fun decodeSessions(result: JsonElement?): List<SessionSummary> =
        decodeResult(V1Names.SESSION_LIST, SessionListResult.serializer(), result).sessions.map { s ->
            SessionSummary(
                id = s.id,
                title = null,
                updatedAtEpochMs = s.startedAt?.let { (it * 1000).toLong() },
                preview = s.preview?.takeIf { it.isNotBlank() },
            )
        }

    /** 1.0.3 rejects a title, so [title] is not sent. The server titles the session from its first prompt. */
    override fun createSession(title: String?) = RpcCall(V1Names.SESSION_CREATE, JsonObject(emptyMap()))

    override fun decodeCreatedSession(result: JsonElement?): String =
        decodeResult(V1Names.SESSION_CREATE, SessionCreateResult.serializer(), result).sessionId

    override fun listProjects() = RpcCall(V1Names.PROJECTS_LIST, JsonObject(emptyMap()))

    override fun decodeProjects(result: JsonElement?): List<GatewayProject> {
        val projects = (result as? JsonObject)?.get("projects") as? JsonArray
            ?: throw malformed(V1Names.PROJECTS_LIST)
        return projects.map { entry ->
            val project = entry as? JsonObject ?: throw malformed(V1Names.PROJECTS_LIST)
            val id = string(project, "id", V1Names.PROJECTS_LIST)
            val name = string(project, "name", V1Names.PROJECTS_LIST)
            val archivedValue = project["archived"]
            val archived = when (archivedValue) {
                null -> false
                is JsonPrimitive -> archivedValue.booleanOrNull ?: throw malformed(V1Names.PROJECTS_LIST)
                else -> throw malformed(V1Names.PROJECTS_LIST)
            }
            GatewayProject(id, name, optionalString(project, "primary_path", V1Names.PROJECTS_LIST))
                .takeUnless { archived }
        }.filterNotNull()
    }

    override fun projectSessions(projectId: String) = RpcCall(
        V1Names.PROJECT_SESSIONS,
        JsonObject(mapOf("project_id" to JsonPrimitive(projectId))),
    )

    override fun decodeProjectSessions(result: JsonElement?): List<ProjectSession> {
        val response = result as? JsonObject ?: throw malformed(V1Names.PROJECT_SESSIONS)
        val projectValue = response["project"]
        if (projectValue == null || projectValue == JsonNull) return emptyList()
        val project = projectValue as? JsonObject ?: throw malformed(V1Names.PROJECT_SESSIONS)
        val rows = linkedMapOf<String, ProjectSession>()
        fun addRows(array: JsonArray?) {
            array.orEmpty().forEach { entry ->
                val row = entry as? JsonObject ?: throw malformed(V1Names.PROJECT_SESSIONS)
                val id = string(row, "id", V1Names.PROJECT_SESSIONS)
                val updatedAt = optionalNumber(row, "last_active", V1Names.PROJECT_SESSIONS)
                    ?: optionalNumber(row, "started_at", V1Names.PROJECT_SESSIONS)
                rows[id] = ProjectSession(
                    id = id,
                    title = optionalString(row, "title", V1Names.PROJECT_SESSIONS),
                    updatedAtEpochMs = updatedAt?.let { (it * 1000).toLong() },
                    preview = optionalString(row, "preview", V1Names.PROJECT_SESSIONS),
                )
            }
        }
        addRows(optionalArray(project, "previewSessions", V1Names.PROJECT_SESSIONS))
        addRows(optionalArray(project, "shelfSessions", V1Names.PROJECT_SESSIONS))
        val repos = optionalArray(project, "repos", V1Names.PROJECT_SESSIONS)
        repos.orEmpty().forEach { repoEntry ->
            val repo = repoEntry as? JsonObject ?: throw malformed(V1Names.PROJECT_SESSIONS)
            val groups = optionalArray(repo, "groups", V1Names.PROJECT_SESSIONS)
            groups.orEmpty().forEach { groupEntry ->
                val group = groupEntry as? JsonObject ?: throw malformed(V1Names.PROJECT_SESSIONS)
                addRows(optionalArray(group, "sessions", V1Names.PROJECT_SESSIONS))
            }
        }
        val ids = optionalArray(project, "sessionIds", V1Names.PROJECT_SESSIONS) ?: JsonArray(emptyList())
        ids.forEach { idValue ->
            val id = (idValue as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.takeIf(String::isNotBlank)
                ?: throw malformed(V1Names.PROJECT_SESSIONS)
            rows.putIfAbsent(id, ProjectSession(id, null, null, null))
        }
        return rows.values.toList()
    }

    override fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean) = RpcCall(
        V1Names.SESSION_CREATE,
        JsonObject(
            mapOf(
                "project_id" to JsonPrimitive(projectId),
                "cwd" to JsonPrimitive(cwd),
                "cwd_explicit" to JsonPrimitive(cwdExplicit),
                "source" to JsonPrimitive("gui"),
            ),
        ),
    )

    override fun decodeScopedSession(result: JsonElement?): String {
        val body = result as? JsonObject ?: throw malformed(V1Names.SESSION_CREATE)
        return string(body, "session_id", V1Names.SESSION_CREATE)
    }

    override fun mutateSession(sessionId: String, operation: String, payload: JsonObject, expectedRevision: Long, requestId: String) = RpcCall(
        V1Names.SESSION_MUTATE,
        JsonObject(
            mapOf(
                "session_id" to JsonPrimitive(sessionId),
                "request_id" to JsonPrimitive(requestId),
                "expected_revision" to JsonPrimitive(expectedRevision),
                "operation" to JsonPrimitive(operation),
                "payload" to payload,
            ),
        ),
    )

    override fun decodeMutation(result: JsonElement?, sessionId: String, operation: String, payload: JsonObject): SessionMutationReceipt {
        val body = result as? JsonObject ?: throw malformed(V1Names.SESSION_MUTATE)
        val actualId = optionalString(body, "session_id", V1Names.SESSION_MUTATE)
        val actualOperation = optionalString(body, "operation", V1Names.SESSION_MUTATE)
        val revisionValue = body["revision"] as? JsonPrimitive
        val revision = revisionValue?.takeUnless(JsonPrimitive::isString)?.longOrNull
        if (actualId != sessionId || actualOperation != operation || revision == null || revision < 0) {
            throw malformed(V1Names.SESSION_MUTATE)
        }
        val title = optionalString(body, "title", V1Names.SESSION_MUTATE)
        val archivedValue = body["archived"]
        val archived = (archivedValue as? JsonPrimitive)?.booleanOrNull
        if (operation == "rename" && title != (payload["title"] as? JsonPrimitive)?.content) throw malformed(V1Names.SESSION_MUTATE)
        if (operation == "archive" && archived != (payload["archived"] as? JsonPrimitive)?.booleanOrNull) throw malformed(V1Names.SESSION_MUTATE)
        return SessionMutationReceipt(
            sessionId = actualId,
            revision = revision,
            archived = archived,
            title = title,
        )
    }

    override fun listRoutines() = cronCall("list", "include_disabled" to JsonPrimitive(true))

    override fun decodeRoutines(result: JsonElement?): List<GatewayRoutine> {
        val jobs = cronResult(result)["jobs"] as? JsonArray ?: throw malformed(V1Names.CRON_MANAGE)
        val routines = jobs.map(::routine)
        // A repeated ID would make pause or remove ambiguous.
        if (routines.distinctBy { it.jobId }.size != routines.size) throw malformed(V1Names.CRON_MANAGE)
        return routines
    }

    /** The gateway reads the job ID from `name`. No `profile` is sent: the connection's sign-in picks it. */
    override fun setRoutinePaused(jobId: String, paused: Boolean) =
        cronCall(if (paused) "pause" else "resume", "name" to JsonPrimitive(jobId))

    override fun decodeRoutineToggle(result: JsonElement?, jobId: String, paused: Boolean): GatewayRoutine {
        val routine = routine(cronResult(result)["job"])
        if (routine.jobId != jobId || routine.enabled == paused) throw malformed(V1Names.CRON_MANAGE)
        return routine
    }

    override fun removeRoutine(jobId: String) = cronCall("remove", "name" to JsonPrimitive(jobId))

    override fun decodeRoutineRemoval(result: JsonElement?, jobId: String) {
        val removed = cronResult(result)["removed_job"] as? JsonObject ?: throw malformed(V1Names.CRON_MANAGE)
        if (string(removed, "id", V1Names.CRON_MANAGE) != jobId) throw malformed(V1Names.CRON_MANAGE)
    }

    private fun cronCall(action: String, argument: Pair<String, JsonElement>) =
        RpcCall(V1Names.CRON_MANAGE, JsonObject(mapOf("action" to JsonPrimitive(action), argument)))

    /** A job-level failure is a normal result with `success: false`, not a JSON-RPC error. */
    private fun cronResult(result: JsonElement?): JsonObject {
        val body = result as? JsonObject ?: throw malformed(V1Names.CRON_MANAGE)
        return when (boolean(body, "success", V1Names.CRON_MANAGE)) {
            true -> body
            false -> throw GatewayException.Rejected(
                optionalString(body, "error", V1Names.CRON_MANAGE)?.takeIf(String::isNotBlank)
                    ?: "${V1Names.CRON_MANAGE} failed",
            )
            null -> throw malformed(V1Names.CRON_MANAGE)
        }
    }

    private fun routine(entry: JsonElement?): GatewayRoutine {
        val job = entry as? JsonObject ?: throw malformed(V1Names.CRON_MANAGE)
        val id = string(job, "job_id", V1Names.CRON_MANAGE)
        val enabled = boolean(job, "enabled", V1Names.CRON_MANAGE) ?: true
        val state = optionalString(job, "state", V1Names.CRON_MANAGE)
        return GatewayRoutine(
            jobId = id,
            name = optionalString(job, "name", V1Names.CRON_MANAGE)?.takeIf(String::isNotBlank) ?: id,
            // The gateway writes "?" when it has no schedule to show.
            schedule = optionalString(job, "schedule", V1Names.CRON_MANAGE)?.takeIf { it.isNotBlank() && it != "?" },
            nextRunAt = optionalString(job, "next_run_at", V1Names.CRON_MANAGE)?.takeIf(String::isNotBlank),
            enabled = enabled,
            status = when {
                state == "completed" -> RoutineStatus.COMPLETED
                state == "error" -> RoutineStatus.ERROR
                !enabled -> RoutineStatus.PAUSED
                else -> RoutineStatus.SCHEDULED
            },
        )
    }

    /** Null when [key] is absent. A string such as "true" is malformed. */
    private fun boolean(obj: JsonObject, key: String, method: String): Boolean? = when (val value = obj[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> value.takeUnless(JsonPrimitive::isString)?.booleanOrNull ?: throw malformed(method)
        else -> throw malformed(method)
    }

    private fun string(obj: JsonObject, key: String, method: String): String =
        (obj[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.takeIf(String::isNotBlank)
            ?: throw malformed(method)

    private fun optionalString(obj: JsonObject, key: String, method: String): String? = when (val value = obj[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> value.takeIf(JsonPrimitive::isString)?.content ?: throw malformed(method)
        else -> throw malformed(method)
    }

    private fun optionalNumber(obj: JsonObject, key: String, method: String): Double? = when (val value = obj[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> value.takeUnless(JsonPrimitive::isString)?.contentOrNull?.toDoubleOrNull() ?: throw malformed(method)
        else -> throw malformed(method)
    }

    private fun optionalArray(obj: JsonObject, key: String, method: String): JsonArray? = when (val value = obj[key]) {
        null, JsonNull -> null
        is JsonArray -> value
        else -> throw malformed(method)
    }

    private fun malformed(method: String) = GatewayException.Malformed("$method returned a malformed result")

    /** No `profile` is sent: the connection's sign-in picks it. */
    override fun listSkills() = RpcCall(V1Names.SKILLS_MANAGE, JsonObject(mapOf("action" to JsonPrimitive("list"))))

    /** The result maps each category to its skill names. */
    override fun decodeSkills(result: JsonElement?): List<GatewaySkill> {
        val method = V1Names.SKILLS_MANAGE
        val categories = (result as? JsonObject)?.get("skills") as? JsonObject ?: throw malformed(method)
        return categories.flatMap { (category, names) ->
            (names as? JsonArray ?: throw malformed(method)).mapNotNull { entry ->
                val name = (entry as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()
                if (name.isNullOrEmpty()) throw malformed(method)
                // A name goes into the prompt draft, so one that could hide or reorder text is left out.
                GatewaySkill(name, category).takeIf { isPlainLine(name) && isPlainLine(category) }
            }
        }.distinct()
    }

    private fun isPlainLine(text: String): Boolean =
        text.length <= MAX_SKILL_TEXT && text.codePoints().noneMatch { Character.getType(it).toByte() in HIDDEN_CHARACTERS }

    /** A session owner, never the account one, and no `profile`: the session decides both. */
    override fun listConnectors(sessionId: String) = RpcCall(
        V1Names.CONNECTORS_LIST,
        JsonObject(
            mapOf(
                "owner" to JsonObject(mapOf("type" to JsonPrimitive("session"), "session_id" to JsonPrimitive(sessionId))),
            ),
        ),
    )

    override fun decodeConnectors(result: JsonElement?): SessionConnectorStatus {
        val method = V1Names.CONNECTORS_LIST
        val obj = result as? JsonObject ?: throw malformed(method)
        val available = requiredBoolean(obj, "available", method)
        val rows = obj["connectors"] as? JsonArray ?: throw malformed(method)
        val (shown, unshown) = rows.map { entry ->
            val row = entry as? JsonObject ?: throw malformed(method)
            val name = string(row, "connector", method)
            GatewayConnector(name, connectorStatus(row, method))
        }.distinctBy(GatewayConnector::name)
            // A name that is not a slug could be anything, so the row is only counted.
            .partition { it.name.length <= MAX_CONNECTOR_NAME && CONNECTOR_SLUG.matches(it.name) }
        if (!available) return SessionConnectorStatus(false, emptyList())
        return SessionConnectorStatus(true, shown, unshown.size)
    }

    private fun connectorStatus(row: JsonObject, method: String): ConnectorStatus {
        val enabled = requiredBoolean(row, "enabled", method)
        val connected = requiredBoolean(row, "connected", method)
        if ("connection_status" !in row) throw malformed(method)
        val account = optionalString(row, "connection_status", method)
        return when {
            !enabled -> ConnectorStatus.TURNED_OFF
            account == null || account == "active" ->
                if (connected) ConnectorStatus.CONNECTED else ConnectorStatus.NOT_CONNECTED
            account == "pending" -> ConnectorStatus.PENDING
            account == "expired" -> ConnectorStatus.EXPIRED
            account == "failed" -> ConnectorStatus.FAILED
            account == "revoked" || account == "inactive" -> ConnectorStatus.NOT_CONNECTED
            else -> ConnectorStatus.UNKNOWN
        }
    }

    private fun requiredBoolean(obj: JsonObject, key: String, method: String): Boolean =
        (obj[key] as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.booleanOrNull ?: throw malformed(method)

    /** 1.0.3 rejects a per-prompt model, so [model] is not sent. */
    override fun attachDocument(sessionId: String, name: String, mimeType: String, bytes: ByteArray) = RpcCall(
        V1Names.FILE_ATTACH,
        JsonObject(
            mapOf(
                "session_id" to JsonPrimitive(sessionId),
                "name" to JsonPrimitive(name),
                "data_url" to JsonPrimitive("data:$mimeType;base64,${base64(bytes)}"),
            ),
        ),
    )

    override fun decodeDocumentAttachment(result: JsonElement?, sessionId: String): StagedDocument {
        val method = V1Names.FILE_ATTACH
        val body = acknowledged(result, method)
        // The reference goes into the prompt text, so only a single `@file:` line is taken from the server.
        val reference = string(body, "ref_text", method)
        if (!reference.startsWith(FILE_REF) || reference.length == FILE_REF.length || !isOneLine(reference)) {
            throw malformed(method)
        }
        return StagedDocument(sessionId, AttachmentRules.displayName(string(body, "name", method)), reference)
    }

    override fun attachImage(sessionId: String, name: String, bytes: ByteArray) = RpcCall(
        V1Names.IMAGE_ATTACH_BYTES,
        JsonObject(
            mapOf(
                "session_id" to JsonPrimitive(sessionId),
                "content_base64" to JsonPrimitive(base64(bytes)),
                "filename" to JsonPrimitive(name),
            ),
        ),
    )

    override fun decodeImageAttachment(result: JsonElement?, sessionId: String, name: String): StagedImage {
        val method = V1Names.IMAGE_ATTACH_BYTES
        val body = acknowledged(result, method)
        val path = string(body, "path", method)
        val mime = string(body, "mime", method)
        if (!isOneLine(path) || mime !in AttachmentRules.IMAGE_TYPES) throw malformed(method)
        return StagedImage(sessionId, name, path, mime)
    }

    /** `attached: true`, or the upload did not happen. */
    private fun acknowledged(result: JsonElement?, method: String): JsonObject {
        val body = result as? JsonObject ?: throw malformed(method)
        return when (boolean(body, "attached", method)) {
            true -> body
            false -> throw GatewayException.Rejected("$method did not attach the file")
            null -> throw malformed(method)
        }
    }

    private fun isOneLine(value: String) = value.length <= MAX_REFERENCE_CHARS && value.none { it.isISOControl() }

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    override fun submitPrompt(
        sessionId: String,
        text: String,
        model: String?,
        submissionId: String?,
        images: List<StagedImage>,
    ) = RpcCall(
        V1Names.PROMPT_SUBMIT,
        encode(
            PromptSubmitParams.serializer(),
            PromptSubmitParams(
                sessionId,
                text,
                submissionId,
                images.map { PromptAttachment(it.path, it.mimeType) }.takeIf { it.isNotEmpty() },
            ),
        ),
    )

    override fun decodeTurnId(result: JsonElement?): String? {
        val submission = decodeResult(V1Names.PROMPT_SUBMIT, PromptSubmitResult.serializer(), result)
        // Hermes 1.0.8 can cancel a goal resume before emitting message.start.
        if (submission.status == "cancelled") {
            throw GatewayException.PromptCancelled("The gateway cancelled the prompt before starting a turn")
        }
        return null
    }

    override fun cancel(sessionId: String, executionGeneration: Long?) = RpcCall(
        V1Names.SESSION_INTERRUPT,
        encode(SessionInterruptParams.serializer(), SessionInterruptParams(sessionId, executionGeneration)),
    )

    override fun subscribe(sessionId: String) =
        RpcCall(V1Names.SESSION_RESUME, encode(SessionResumeParams.serializer(), SessionResumeParams(sessionId)))

    override fun executionGeneration(result: JsonElement?): Long? =
        result?.let { decodeOrNull(ExecutionGeneration.serializer(), it) }?.executionGeneration

    override fun eventsSince(checkpoint: ReplayCheckpoint) = RpcCall(
        V1Names.SESSION_EVENTS_SINCE,
        encode(
            SessionEventsSinceParams.serializer(),
            SessionEventsSinceParams(checkpoint.sessionId, checkpoint.lastSeen, checkpoint.replayEpoch),
        ),
    )

    override fun decodeReplay(result: JsonElement?): ReplayPage? {
        val replay = result?.let { decodeOrNull(SessionEventsSinceResult.serializer(), it) } ?: return null
        return ReplayPage(
            events = replay.events.map { it.toWire() },
            latestSeq = replay.latestSeq,
            truncated = replay.truncated,
            // The older dispatcher has one gateway-wide epoch. A session authority has one per session, which
            // the transport keeps apart: the rest of the app compares epochs with the one in `gateway.ready`.
            epoch = replay.epoch.takeIf { replay.replayEpoch == null },
            replayEpoch = null,
            streamEpoch = replay.replayEpoch,
            openRequests = replay.openRequests.map { OpenRequest(it.id, it.method, it.params) },
        )
    }

    override fun decodeNotification(method: String, params: JsonElement?): GatewayNotification? {
        if (method != V1Names.EVENT) return null
        val event = params?.let { decodeOrNull(EventEnvelope.serializer(), it) } ?: return null
        val payload = event.payload ?: JsonObject(emptyMap())
        return when (event.type) {
            V1Names.GATEWAY_READY -> {
                val ready = decodeOrNull(ReadyPayload.serializer(), payload) ?: ReadyPayload()
                GatewayNotification.Ready(GatewayHello(replayEpoch = ready.replayEpoch, sessionAuthority = ready.sessionAuthority == true))
            }
            V1Names.APPROVAL_CANCELLED -> decodeOrNull(ApprovalCancelledPayload.serializer(), payload)
                ?.let { GatewayNotification.ApprovalCancelled(it.sessionId ?: event.sessionId, it.requestIds) }
            V1Names.REQUEST_CANCEL -> decodeOrNull(RequestCancelPayload.serializer(), payload)
                ?.let { GatewayNotification.RequestCancelled(event.sessionId, it.id) }
            else -> GatewayNotification.Turn(event.toWire())
        }
    }

    override fun toTurnEvent(event: WireTurnEvent, approvalsActionable: Boolean, replayEpoch: String?): TurnEvent? {
        val d = event.data ?: JsonObject(emptyMap())
        val session = event.sessionId
        val turn = event.turnId
        val seq = event.seq
        return when (event.type) {
            V1Names.MESSAGE_START -> TurnEvent.TurnStarted(session, turn, seq, replayEpoch)
            V1Names.MESSAGE_INTERIM, V1Names.STATUS_UPDATE -> d.str("text")?.takeIf { it.isNotBlank() }
                ?.let { TurnEvent.Commentary(session, turn, it, seq, replayEpoch) }
            V1Names.MESSAGE_DELTA -> d.str("text")?.takeIf { it.isNotEmpty() }
                ?.let { TurnEvent.TextDelta(session, turn, it, seq, replayEpoch) }
            V1Names.TOOL_START -> {
                val name = d.str("name") ?: "tool"
                TurnEvent.ToolStarted(session, turn, d.str("tool_id") ?: name, name, d.str("preview"), seq, replayEpoch)
            }
            V1Names.TOOL_COMPLETE -> {
                val name = d.str("name")
                val error = toolFailure(d["result"])
                TurnEvent.ToolFinished(
                    session, turn, d.str("tool_id") ?: name ?: "tool", name,
                    success = error == null,
                    summary = d.str("summary") ?: error?.takeIf { it.isNotBlank() },
                    seq = seq, replayEpoch = replayEpoch,
                )
            }
            V1Names.MESSAGE_COMPLETE -> when (d.str("status")) {
                STATUS_INTERRUPTED ->
                    TurnEvent.TurnFailed(session, turn, "Cancelled", cancelled = true, seq = seq, replayEpoch = replayEpoch)
                STATUS_ERROR -> TurnEvent.TurnFailed(
                    session, turn, d.str("error")?.takeIf { it.isNotBlank() } ?: "The turn failed",
                    seq = seq, replayEpoch = replayEpoch,
                )
                else -> TurnEvent.TurnCompleted(session, turn, d.str("text"), seq, replayEpoch)
            }
            V1Names.ERROR -> TurnEvent.TurnFailed(session, turn, d.str("message") ?: "Unknown error", seq = seq, replayEpoch = replayEpoch)
            else -> null
        }
    }

    override fun isApprovalRequest(method: String): Boolean = method == V1Names.APPROVAL

    override fun decodeApprovalRequest(rpcId: JsonElement, params: JsonElement?): WireApproval {
        val p = params?.let { decodeOrNull(ApprovalParams.serializer(), it) }
        return wireApproval(
            requestId = p?.requestId ?: (rpcId as? JsonPrimitive)?.contentOrNull ?: rpcId.toString(),
            params = p,
            kind = p?.kind,
            raw = params ?: JsonNull,
        )
    }

    /** [params] is null when the request could not be read. */
    private fun wireApproval(requestId: String, params: ApprovalParams?, kind: String?, raw: JsonElement): WireApproval {
        val p = params ?: ApprovalParams()
        val scheduling = kind == KIND_SCHEDULE || kind == KIND_SCHEDULE_EDIT
        // A scheduling card's command is a label such as `<cronjob_manage> (...)`; its description names the jobs.
        val text = if (scheduling) listOf(p.description, p.command) else listOf(p.command, p.description)
        val summary = text.firstOrNull { !it.isNullOrBlank() }
            ?: p.label?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(p.access?.takeIf { it.isNotBlank() }, p.path?.takeIf { it.isNotBlank() })
                .joinToString(" ").takeIf { it.isNotBlank() }
            ?: p.host?.takeIf { it.isNotBlank() }
            ?: p.toolName?.takeIf { it.isNotBlank() }
            ?: "Tool action"
        val jobs = jobs(p.jobs)
        val effect = effect(p.effect)
        val readable = params != null && jobs != null && effect != null && (kind == null || kind in KNOWN_KINDS)
        // Whatever an allow would cover is in the summary, so it is on screen before the user answers.
        val unnamed = jobs.orEmpty().filter { it.summary.ifBlank { it.name } !in summary }
        return WireApproval(
            requestId = requestId,
            sessionId = p.sessionId,
            // 1.0.3 approvals carry no turn id; the transport uses the turn in flight.
            turnId = null,
            toolName = when (kind) {
                KIND_SCHEDULE -> "scheduled job"
                KIND_SCHEDULE_EDIT -> "scheduled job change"
                else -> p.toolName ?: kind.takeUnless { it == KIND_COMMAND }
            },
            summary = (listOf(summary) + unnamed.map { "${it.index}. ${it.summary.ifBlank { it.name }}" } + effect.orEmpty())
                .joinToString("\n"),
            argumentsJson = HermesEventMapper.prettyJson(raw),
            decisions = if (readable) decisions(p) else setOf(ApprovalDecision.DECLINE),
            jobs = jobs.orEmpty(),
        )
    }

    /** Declining is always possible. The rest must be offered; without `choices` the gateway's own defaults apply. */
    private fun decisions(p: ApprovalParams): Set<ApprovalDecision> {
        val choices = p.choices
            ?: if (p.smartDenied == true || p.allowSession == false) listOf("once") else listOf("once", "session")
        return ApprovalDecision.entries.filter { it == ApprovalDecision.DECLINE || it.toChoice() in choices }.toSet()
    }

    /** Null when a row is not one this app can show and number. */
    private fun jobs(value: JsonElement?): List<ApprovalJob>? {
        if (value == null || value == JsonNull) return emptyList()
        val rows = (value as? JsonArray)?.map { row ->
            val job = decodeOrNull(ApprovalJobRow.serializer(), row) ?: return null
            if (job.name.isBlank() && job.summary.isBlank()) return null
            ApprovalJob(job.index, job.name, job.summary)
        } ?: return null
        return rows.takeIf { it.distinctBy(ApprovalJob::index).size == it.size }
    }

    /** Who a connector call reaches, one line per fact, or null when it cannot be read. */
    private fun effect(value: JsonElement?): List<String>? {
        if (value == null || value == JsonNull) return emptyList()
        val e = decodeOrNull(ApprovalEffect.serializer(), value) ?: return null
        return listOfNotNull(
            "Action: ${e.action}" + if (e.reversible == false) " (cannot be undone)" else "",
            e.recipients.takeIf { it.isNotEmpty() }?.let { "To: ${it.joinToString()}" },
            e.account?.takeIf { it.isNotBlank() }?.let { "Account: $it" },
            e.unreadable.takeIf { it.isNotEmpty() }?.let { "The gateway could not read: ${it.joinToString()}" },
        )
    }

    override fun approvalResult(decision: ApprovalDecision, jobs: List<ApprovalJob>): JsonElement =
        encode(ApprovalResult.serializer(), ApprovalResult(decision.toChoice(), include(decision, jobs)))

    private fun include(decision: ApprovalDecision, jobs: List<ApprovalJob>): List<Int>? =
        jobs.map(ApprovalJob::index).takeIf { it.isNotEmpty() && decision != ApprovalDecision.DECLINE }

    override fun approvalPrompt(event: WireTurnEvent): ApprovalPromptEvent? {
        val payload = event.data ?: return null
        return when (event.type) {
            V1Names.APPROVAL_REQUEST -> openedPrompt(payload)
            V1Names.APPROVAL_SETTLED ->
                decodeOrNull(ApprovalSettledPayload.serializer(), payload)?.let { ApprovalPromptEvent.Settled(it.promptId) }
            else -> null
        }
    }

    override fun openApprovalPrompts(result: JsonElement?): List<ApprovalPromptEvent.Opened> =
        result?.let { decodeOrNull(SessionResumePrompts.serializer(), it) }?.prompts.orEmpty().mapNotNull(::openedPrompt)

    /** Null for another kind of prompt, such as a question, and for one that cannot be answered by id. */
    private fun openedPrompt(payload: JsonObject): ApprovalPromptEvent.Opened? {
        val prompt = decodeOrNull(ApprovalPromptPayload.serializer(), payload)
            ?.takeIf { it.kind == V1Names.APPROVAL && it.promptId.isNotBlank() } ?: return null
        return ApprovalPromptEvent.Opened(
            PromptRef(prompt.promptId, prompt.executionGeneration),
            wireApproval(prompt.promptId, decodeOrNull(ApprovalParams.serializer(), payload), prompt.approvalKind, payload),
        )
    }

    override fun answerPrompt(
        sessionId: String,
        prompt: PromptRef,
        decision: ApprovalDecision,
        jobs: List<ApprovalJob>,
    ) = RpcCall(
        V1Names.APPROVAL_RESPOND,
        encode(
            PromptApprovalParams.serializer(),
            PromptApprovalParams(
                sessionId, prompt.executionGeneration, prompt.promptId, decision.toChoice(), include(decision, jobs),
            ),
        ),
    )

    override fun decodePromptAnswer(result: JsonElement?): Boolean =
        when (decodeResult(V1Names.APPROVAL_RESPOND, PromptApprovalResult.serializer(), result).status) {
            "resolved" -> true
            "already_resolved" -> false
            else -> throw malformed(V1Names.APPROVAL_RESPOND)
        }

    private fun ApprovalDecision.toChoice(): String = when (this) {
        ApprovalDecision.ALLOW_ONCE -> "once"
        ApprovalDecision.ALWAYS_ALLOW_SESSION -> "session"
        ApprovalDecision.DECLINE -> "deny"
    }

    /**
     * 1.0.3 has no failure flag on `tool.complete`. Like the gateway's own `_tool_result_needs_user`,
     * a `result` object with `success` or `ok` false, a non-blank `error`, or a non-zero integer
     * `exit_code` is a failed call. Returns the error text (blank when the result names none), or
     * null when the call succeeded.
     */
    private fun toolFailure(result: JsonElement?): String? {
        val r = result as? JsonObject ?: return null
        val error = r.str("error")?.takeIf { it.isNotBlank() }
        val flagged = listOf("success", "ok").any { (r[it] as? JsonPrimitive)?.takeIf { p -> !p.isString }?.content == "false" }
        val exitCode = (r["exit_code"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
        return when {
            error != null -> error
            flagged -> ""
            exitCode != null && exitCode != 0L -> "exit code $exitCode"
            else -> null
        }
    }

    private fun EventEnvelope.toWire() =
        WireTurnEvent(
            sessionId, payload?.str("turn_id"), seq, replayEpoch = null, type = type, data = payload, streamEpoch = replayEpoch,
        )

    private const val STATUS_ERROR = "error"
    private const val STATUS_INTERRUPTED = "interrupted"
    private const val FILE_REF = "@file:"
    private const val MAX_REFERENCE_CHARS = 2048

    /** Throws "Malformed [method] result" when [result] does not decode. */
    private fun <T> decodeResult(method: String, serializer: KSerializer<T>, result: JsonElement?): T = try {
        json.decodeFromJsonElement(serializer, result ?: JsonNull)
    } catch (e: Exception) {
        throw GatewayException("Malformed $method result")
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement = json.encodeToJsonElement(serializer, value)

    private fun <T> decodeOrNull(serializer: KSerializer<T>, element: JsonElement): T? =
        runCatching { json.decodeFromJsonElement(serializer, element) }.getOrNull()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
package com.hermes.watch.protocol

/** A project returned by the selected gateway profile. */
data class GatewayProject(val id: String, val name: String, val primaryFolder: String?)

/** A session row scoped to a project. */
data class ProjectSession(val id: String, val title: String?, val updatedAtEpochMs: Long?, val preview: String?)

/** A confirmed authority mutation receipt. */
data class SessionMutationReceipt(val sessionId: String, val revision: Long, val archived: Boolean? = null, val title: String? = null)

/** Result classes keep expected gateway outcomes separate from transport and parsing failures. */
sealed interface GatewayOpResult<out T> {
    data class Ok<T>(val value: T, val receipt: SessionMutationReceipt? = null) : GatewayOpResult<T>
    data object Unavailable : GatewayOpResult<Nothing>
    data object Denied : GatewayOpResult<Nothing>
    data object Malformed : GatewayOpResult<Nothing>
    data class Conflict(val currentRevision: Long?) : GatewayOpResult<Nothing>
    data class Failed(val redactedMessage: String) : GatewayOpResult<Nothing>
}

/** Optional project operations. Implementations must check each [GatewayFeature] independently. */
interface ProjectOperations {
    suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> = GatewayOpResult.Unavailable
    suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> = GatewayOpResult.Unavailable
    suspend fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean): GatewayOpResult<String> = GatewayOpResult.Unavailable
    suspend fun rename(sessionId: String, title: String, expectedRevision: Long, requestId: String): GatewayOpResult<Unit> = GatewayOpResult.Unavailable
    suspend fun setArchived(sessionId: String, archived: Boolean, expectedRevision: Long, requestId: String): GatewayOpResult<Unit> = GatewayOpResult.Unavailable
}

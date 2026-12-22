package com.hermes.watch.protocol

/** Deterministic operations fake backed only by sanitized local fixtures. */
class FakeProjectOperations(
    private val features: GatewayFeatures,
    private val projects: List<GatewayProject> = listOf(GatewayProject("project-demo", "Demo", "/workspace/demo")),
) : ProjectOperations {
    override suspend fun listProjects(): GatewayOpResult<List<GatewayProject>> =
        if (features.has(GatewayFeature.PROJECTS_LIST)) GatewayOpResult.Ok(projects) else GatewayOpResult.Unavailable

    override suspend fun projectSessions(projectId: String): GatewayOpResult<List<ProjectSession>> =
        if (!features.has(GatewayFeature.PROJECT_SESSIONS)) GatewayOpResult.Unavailable
        else if (projectId.isBlank()) GatewayOpResult.Malformed
        else if (projects.none { it.id == projectId }) GatewayOpResult.Denied
        else GatewayOpResult.Ok(listOf(ProjectSession("session-demo", "Demo session", 1_800_000_000_000, "Fixture preview")))

    override suspend fun createScopedSession(projectId: String, cwd: String, cwdExplicit: Boolean): GatewayOpResult<String> =
        if (!features.has(GatewayFeature.SESSION_CREATE_SCOPED)) GatewayOpResult.Unavailable
        else if (!cwdExplicit || projectId.isBlank() || cwd.isBlank()) GatewayOpResult.Malformed
        else if (projects.none { it.id == projectId }) GatewayOpResult.Denied
        else GatewayOpResult.Ok("session-created-demo")

    override suspend fun rename(sessionId: String, title: String, expectedRevision: Long, requestId: String): GatewayMutationResult =
        mutate(GatewayFeature.SESSION_RENAME, sessionId, expectedRevision, requestId, title = title)

    override suspend fun setArchived(sessionId: String, archived: Boolean, expectedRevision: Long, requestId: String): GatewayMutationResult =
        mutate(GatewayFeature.SESSION_ARCHIVE, sessionId, expectedRevision, requestId, archived = archived)

    private fun mutate(feature: GatewayFeature, id: String, revision: Long, requestId: String, title: String? = null, archived: Boolean? = null): GatewayMutationResult {
        if (!features.has(feature)) return GatewayMutationResult.Unavailable
        if (id.isBlank() || requestId.isBlank() || title?.isBlank() == true) return GatewayMutationResult.Malformed
        if (id != "session-demo") return GatewayMutationResult.Denied
        if (revision != 1L) return GatewayMutationResult.Conflict(1L)
        return GatewayMutationResult.Confirmed(SessionMutationReceipt(id, 2L, archived, title))
    }
}

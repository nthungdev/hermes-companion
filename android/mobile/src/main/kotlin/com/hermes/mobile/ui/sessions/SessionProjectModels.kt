package com.hermes.mobile.ui.sessions

import androidx.compose.runtime.Immutable
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.watch.protocol.GatewayFeature
import com.hermes.watch.protocol.GatewayFeatures
import com.hermes.watch.protocol.GatewayProject
import com.hermes.watch.protocol.SessionSummary

/** Independent gateway capability flags consumed by history, project filter, and chat details. */
@Immutable
data class SessionProjectCapabilities(
    val listProjects: Boolean = false,
    val projectSessions: Boolean = false,
    val createScopedSession: Boolean = false,
    val renameSession: Boolean = false,
    val archiveSession: Boolean = false,
) {
    /** True when the picker can list projects and filter sessions by project. */
    val filteringAvailable: Boolean get() = listProjects && projectSessions

    /** True when starting a new draft can bind to a selected project's verified primary folder. */
    val canCreateScopedDraft: Boolean get() = listProjects && createScopedSession

    companion object {
        val NONE = SessionProjectCapabilities()

        fun from(features: GatewayFeatures): SessionProjectCapabilities = SessionProjectCapabilities(
            listProjects = features.has(GatewayFeature.PROJECTS_LIST),
            projectSessions = features.has(GatewayFeature.PROJECT_SESSIONS),
            createScopedSession = features.has(GatewayFeature.SESSION_CREATE_SCOPED),
            renameSession = features.has(GatewayFeature.SESSION_RENAME),
            archiveSession = features.has(GatewayFeature.SESSION_ARCHIVE),
        )
    }
}

/** Provenance of the currently visible session list so cached history is never confused with live results. */
enum class SessionListSource {
    /** Confirmed by a live gateway fetch for the active profile and filter. */
    LIVE,

    /** Loaded from local Room cache while a live refresh is pending or has not completed. */
    CACHED,

    /** Retained from local Room cache because the gateway is offline or returned an error. */
    OFFLINE_CACHED,
}

/**
 * Target project context supplied by History (F) to Conversation (E) through Workspace routing (B)
 * when a user starts a new draft. Never calls `projects.set_active`.
 */
@Immutable
data class ScopedDraftTarget(
    val projectId: String?,
    val projectName: String?,
    val primaryFolder: String?,
    val usesGatewayDefault: Boolean,
)

/**
 * Read-only project and mutation metadata for an existing session, exposed for Chat header context
 * and Chat details without coupling E to project fetching or Room entities.
 */
@Immutable
data class SessionProjectContextInfo(
    val sessionId: String,
    val projectId: String?,
    val projectName: String?,
    val primaryFolder: String?,
    val isGatewayDefault: Boolean,
    val archived: Boolean,
    val revision: Long?,
    val updatedAtEpochMs: Long?,
) {
    /** Human-readable project or default label for conversation header subtitles. */
    val displayLabel: String
        get() = when {
            !projectName.isNullOrBlank() -> projectName
            isGatewayDefault -> "Gateway default"
            else -> "Gateway"
        }
}

/** Result status of a single rename or archive/restore mutation request. */
sealed interface SessionMutationState {
    data object Idle : SessionMutationState
    data class InProgress(val sessionId: String, val label: String) : SessionMutationState
    data class Conflict(
        val sessionId: String,
        val operation: String,
        val latestRevision: Long?,
        val message: String,
    ) : SessionMutationState
    data class Error(val sessionId: String, val message: String) : SessionMutationState
    data class Confirmed(val sessionId: String, val message: String) : SessionMutationState
}

/** Result of evaluating a session against the active profile's loaded search query. */
internal data class SessionSearchEvaluation(
    val matches: Boolean,
    val matchedInMessages: Boolean,
)

internal fun evaluateSessionSearch(
    query: String,
    session: SessionSummary,
    projectName: String?,
    loadedMessages: List<CachedMessage>,
): SessionSearchEvaluation {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return SessionSearchEvaluation(matches = true, matchedInMessages = false)
    val metadataMatch = listOfNotNull(session.title, session.preview, projectName)
        .any { it.lowercase().contains(needle) }
    if (metadataMatch) return SessionSearchEvaluation(matches = true, matchedInMessages = false)
    val contentMatch = loadedMessages.any { msg ->
        msg.text.lowercase().contains(needle) ||
            msg.tools.any { tool ->
                tool.toolName.lowercase().contains(needle) ||
                    tool.summary?.lowercase()?.contains(needle) == true
            }
    }
    return SessionSearchEvaluation(matches = contentMatch, matchedInMessages = contentMatch)
}

/** Builds a [ScopedDraftTarget] using verified project metadata, falling back to gateway defaults when unavailable. */
internal fun resolveScopedDraftTarget(
    selectedProjectId: String?,
    projects: List<GatewayProject>,
    capabilities: SessionProjectCapabilities,
): ScopedDraftTarget {
    if (selectedProjectId.isNullOrBlank() || !capabilities.canCreateScopedDraft) {
        return ScopedDraftTarget(
            projectId = null,
            projectName = null,
            primaryFolder = null,
            usesGatewayDefault = true,
        )
    }
    val project = projects.firstOrNull { it.id == selectedProjectId }
    val folder = project?.primaryFolder?.takeIf { it.isNotBlank() }
    return if (project != null && folder != null) {
        ScopedDraftTarget(
            projectId = project.id,
            projectName = project.name,
            primaryFolder = folder,
            usesGatewayDefault = false,
        )
    } else {
        ScopedDraftTarget(
            projectId = null,
            projectName = null,
            primaryFolder = null,
            usesGatewayDefault = true,
        )
    }
}

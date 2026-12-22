package com.hermes.mobile.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import java.util.UUID

/**
 * Shared workspace navigation callbacks for downstream assignments (E, F, G, H) and K's integration.
 * All identifiers are opaque strings so the routing contract stays independent of gateway DTOs.
 */
data class WorkspaceCallbacks(
    val openSession: (profileId: String, sessionId: String) -> Unit = { _, _ -> },
    val startScopedDraft: (profileId: String, projectId: String?) -> Unit = { _, _ -> },
    val reviewRequest: (profileId: String, sessionId: String, requestId: String) -> Unit = { _, _, _ -> },
)

/**
 * Stable key identifying a composer draft across fold, resize, rotation, and destination switches.
 * Existing sessions key by ([profileId], [sessionId]). Unsent drafts without a session use their
 * own stable [draftId] and the [projectId] captured when the draft started.
 */
@Immutable
data class DraftKey(
    val profileId: String,
    val sessionId: String? = null,
    val draftId: String? = null,
    val projectId: String? = null,
) {
    init {
        require(profileId.isNotBlank()) { "profileId must not be blank" }
        require(!sessionId.isNullOrBlank() || !draftId.isNullOrBlank()) {
            "DraftKey requires either a non-blank sessionId or a non-blank draftId"
        }
    }

    /** Stable serialization token for saveable state and draft maps. */
    val storageKey: String
        get() = if (!sessionId.isNullOrBlank()) {
            "session:$profileId:$sessionId"
        } else {
            "draft:$profileId:$draftId:${projectId.orEmpty()}"
        }

    companion object {
        fun forSession(profileId: String, sessionId: String): DraftKey =
            DraftKey(profileId = profileId, sessionId = sessionId)

        fun forNewDraft(
            profileId: String,
            draftId: String = nextDraftId(),
            projectId: String? = null,
        ): DraftKey = DraftKey(profileId = profileId, draftId = draftId, projectId = projectId)

        fun nextDraftId(): String = UUID.randomUUID().toString()

        val Saver: Saver<DraftKey?, Any> = listSaver(
            save = { key ->
                if (key == null) {
                    emptyList()
                } else {
                    listOf(
                        key.profileId,
                        key.sessionId.orEmpty(),
                        key.draftId.orEmpty(),
                        key.projectId.orEmpty(),
                    )
                }
            },
            restore = { saved ->
                if (saved.size != 4) {
                    null
                } else {
                    val profileId = saved[0]
                    val sessionId = saved[1].ifBlank { null }
                    val draftId = saved[2].ifBlank { null }
                    val projectId = saved[3].ifBlank { null }
                    if (profileId.isBlank() || (sessionId == null && draftId == null)) {
                        null
                    } else {
                        DraftKey(
                            profileId = profileId,
                            sessionId = sessionId,
                            draftId = draftId,
                            projectId = projectId,
                        )
                    }
                }
            },
        )
    }
}

/** Identity of an approval request routed between Tasks, Chat, alerts, and notifications. */
@Immutable
data class PendingRequestRef(
    val profileId: String,
    val sessionId: String,
    val requestId: String,
) {
    init {
        require(profileId.isNotBlank()) { "profileId must not be blank" }
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(requestId.isNotBlank()) { "requestId must not be blank" }
    }

    companion object {
        val Saver: Saver<PendingRequestRef?, Any> = listSaver(
            save = { ref ->
                if (ref == null) emptyList() else listOf(ref.profileId, ref.sessionId, ref.requestId)
            },
            restore = { saved ->
                if (saved.size != 3 || saved.any { it.isBlank() }) {
                    null
                } else {
                    PendingRequestRef(profileId = saved[0], sessionId = saved[1], requestId = saved[2])
                }
            },
        )
    }
}

/** Secondary pages reachable through the avatar Settings route. */
enum class SettingsPage {
    ROOT,
    APPEARANCE,
    QR_SCANNER,
}

/** Route model for the adaptive workspace shell. */
sealed interface WorkspaceRoute {
    data object Chat : WorkspaceRoute
    data object Tasks : WorkspaceRoute
    data class Settings(val page: SettingsPage = SettingsPage.ROOT) : WorkspaceRoute
}

/** Immutable snapshot of workspace navigation state. */
@Immutable
data class WorkspaceNavigationState(
    val destination: MobileDestination = MobileDestination.CHAT,
    val settingsOpen: Boolean = false,
    val settingsPage: SettingsPage = SettingsPage.ROOT,
    val activeDraftKey: DraftKey? = null,
    val pendingRequestRef: PendingRequestRef? = null,
    val actionableCount: Int = 0,
) {
    val activeRoute: WorkspaceRoute
        get() = if (settingsOpen) {
            WorkspaceRoute.Settings(settingsPage)
        } else {
            when (destination) {
                MobileDestination.CHAT -> WorkspaceRoute.Chat
                MobileDestination.TASKS -> WorkspaceRoute.Tasks
            }
        }
}

/** Result of reconciling workspace routing state against the latest active profile and session. */
@Immutable
internal data class WorkspaceRoutingUpdate(
    val draftKey: DraftKey,
    val pendingRequestRef: PendingRequestRef?,
    val lastSyncedProfileId: String,
    val lastSyncedSessionId: String?,
)

/**
 * Reconciles [currentDraftKey] and [currentPendingRequest] when observed profile or session state changes.
 * - Clears [currentPendingRequest] only on an actual profile switch to a non-matching profile so a
 *   cross-profile reviewRequest keeps its identity while awaiting the profile-switch confirmation.
 * - Preserves an explicitly assigned scoped draft key (and its captured projectId) while `newChat()`
 *   clears a lagging previous sessionId to null.
 */
internal fun reconcileWorkspaceRouting(
    currentDraftKey: DraftKey?,
    currentPendingRequest: PendingRequestRef?,
    lastSyncedProfileId: String?,
    lastSyncedSessionId: String?,
    activeProfileId: String,
    activeSessionId: String?,
): WorkspaceRoutingUpdate {
    val profileChanged = lastSyncedProfileId != null && lastSyncedProfileId != activeProfileId
    val normalizedSessionId = activeSessionId?.takeIf { it.isNotBlank() }
    val nextPendingRequest = if (profileChanged && currentPendingRequest?.profileId != activeProfileId) {
        null
    } else {
        currentPendingRequest
    }
    val nextDraftKey = when {
        profileChanged -> if (normalizedSessionId != null) {
            DraftKey.forSession(activeProfileId, normalizedSessionId)
        } else {
            DraftKey.forNewDraft(activeProfileId)
        }
        normalizedSessionId != null && normalizedSessionId != lastSyncedSessionId ->
            DraftKey.forSession(activeProfileId, normalizedSessionId)
        currentDraftKey == null || currentDraftKey.profileId != activeProfileId ->
            if (normalizedSessionId != null) {
                DraftKey.forSession(activeProfileId, normalizedSessionId)
            } else {
                DraftKey.forNewDraft(activeProfileId)
            }
        else -> currentDraftKey
    }
    return WorkspaceRoutingUpdate(
        draftKey = nextDraftKey,
        pendingRequestRef = nextPendingRequest,
        lastSyncedProfileId = activeProfileId,
        lastSyncedSessionId = normalizedSessionId,
    )
}

/** Resolves the stable profile key used for workspace routing, avoiding blank IDs. */
internal fun resolveWorkspaceProfileId(activeProfileId: String?, demoMode: Boolean): String =
    when {
        demoMode -> DEMO_WORKSPACE_PROFILE_ID
        !activeProfileId.isNullOrBlank() -> activeProfileId
        else -> DEFAULT_WORKSPACE_PROFILE_ID
    }

/** Resolves the profile key used by D's `ActivityTracker` and G's `TurnNotifications`. */
internal fun resolveActivityProfileId(activeProfileId: String?, demoMode: Boolean): String =
    if (demoMode || activeProfileId.isNullOrBlank()) {
        com.hermes.mobile.ui.activity.RequestKey.LOCAL_PROFILE
    } else {
        activeProfileId
    }

internal const val DEMO_WORKSPACE_PROFILE_ID = "demo"
internal const val DEFAULT_WORKSPACE_PROFILE_ID = "default"

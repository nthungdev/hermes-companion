package com.hermes.mobile.notifications

import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.watch.protocol.ApprovalRequest

internal data class ChatGateway(val profileId: String?, val gatewayUrl: String?, val demo: Boolean) {
    constructor(settings: MobileSettingsState) :
        this(
            settings.activeProfile?.id.takeUnless { settings.demoMode },
            settings.activeProfile?.gatewayUrl.takeUnless { settings.demoMode },
            settings.demoMode,
        )

    /** Matches the profile identifier used by [com.hermes.mobile.ui.activity.ActivityTracker]. */
    fun resolvedProfileId(): String =
        if (demo || profileId.isNullOrBlank()) RequestKey.LOCAL_PROFILE else profileId
}

internal data class ChatDestination(val gateway: ChatGateway, val sessionId: String)

internal interface ChatTurnNotifications {
    fun started()
    fun sessionReady(destination: ChatDestination)
    fun approvalChanged(approval: ApprovalRequest?, safeSummary: String = "")
    fun finished(result: TurnResult)
}

internal sealed interface TurnResult {
    data class Reply(val safeText: String) : TurnResult
    data object Failed : TurnResult
    data object Cancelled : TurnResult
}

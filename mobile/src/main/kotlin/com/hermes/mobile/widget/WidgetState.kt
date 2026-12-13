package com.hermes.mobile.widget

import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.history.ChatHistoryReader
import com.hermes.mobile.data.history.LatestReply
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.notifications.notificationPreview
import com.hermes.watch.protocol.Redaction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * What the home-screen widget shows. It holds no tokens and no gateway address. Reply text goes
 * through the same preview limit as reply notifications.
 */
internal sealed interface WidgetState {
    val prompts: List<String>

    /** The profile the widget was rendered for. Null when there is none, or in demo mode. */
    val profileId: String?

    /** No gateway profile is saved. */
    data object NoProfile : WidgetState {
        override val prompts: List<String> = emptyList()
        override val profileId: String? = null
    }

    /** A profile exists, or demo mode is on, but no reply is stored yet. */
    data class Empty(override val prompts: List<String>, override val profileId: String? = null) : WidgetState

    data class Reply(
        override val profileId: String,
        val sessionId: String,
        val preview: String,
        val repliedAtEpochMs: Long?,
        override val prompts: List<String>,
    ) : WidgetState
}

internal object WidgetStateMapper {
    const val MAX_PROMPTS = 3

    /**
     * [secret] is the active profile's gateway token. It is used only to mask the token in reply text,
     * as notifications do, and never stored in the state.
     */
    fun map(settings: MobileSettingsState, latest: LatestReply?, secret: String? = null): WidgetState {
        val prompts = normalizeQuickPrompts(settings.quickPrompts).take(MAX_PROMPTS)
        if (settings.demoMode) return WidgetState.Empty(prompts)
        val profile = settings.activeProfile ?: return WidgetState.NoProfile
        if (latest == null) return WidgetState.Empty(prompts, profile.id)
        return WidgetState.Reply(
            profileId = profile.id,
            sessionId = latest.sessionId,
            // Redact before truncating so a secret cut in half cannot slip past the masking.
            preview = notificationPreview(Redaction.redact(latest.text, secret)),
            repliedAtEpochMs = latest.repliedAtEpochMs,
            prompts = prompts,
        )
    }

    /** Emits again when the active profile, its latest reply, or the quick prompts change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun states(
        settings: Flow<MobileSettingsState>,
        history: ChatHistoryReader,
        readToken: suspend (profileId: String) -> String? = { null },
    ): Flow<WidgetState> =
        settings.flatMapLatest { current ->
            val profileId = current.activeProfile?.id.takeUnless { current.demoMode }
            if (profileId == null) {
                flowOf(map(current, null))
            } else {
                history.latestReplyDetails(profileId).map { map(current, it, readToken(profileId)) }
            }
        }.distinctUntilChanged()
}

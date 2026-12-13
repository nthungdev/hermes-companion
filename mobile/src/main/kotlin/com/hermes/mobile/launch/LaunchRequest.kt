package com.hermes.mobile.launch

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.hermes.mobile.config.ShareIntentParser
import com.hermes.watch.protocol.WatchSyncContract

/** A request from the widget, the Quick Settings tile, or a shortcut. It never carries credentials. */
internal sealed interface LaunchRequest {
    /** Show the chat tab without changing the chat. */
    data object OpenApp : LaunchRequest

    /** Open a stored chat. The profile id guards against a widget that is stale after a profile switch. */
    data class OpenChat(val profileId: String, val sessionId: String) : LaunchRequest

    /** Start a new chat with the composer focused, and listen when [voice] is set. */
    data class NewChat(val voice: Boolean) : LaunchRequest

    /**
     * Start a new chat and send [prompt]. Only the widget issues this request. [profileId] is the profile
     * the widget showed, or null in demo mode. The app sends only if that profile is still active and
     * [prompt] is still a saved quick prompt. Otherwise it fills the composer.
     */
    data class SendPrompt(val profileId: String?, val prompt: String) : LaunchRequest

    /** Start a new chat with [prompt] in the composer. The user decides whether to send. */
    data class DraftPrompt(val prompt: String) : LaunchRequest
}

/**
 * Builds and parses the intents that reach [RouteActivity]. That activity is not exported, so only
 * this app can start it. Prompts travel as plain text and are bounded again when parsed.
 */
internal object LaunchRoutes {
    const val ACTION = "com.hermes.mobile.launch.ROUTE"
    const val EXTRA_ROUTE = "route"
    const val EXTRA_PROFILE_ID = "profile_id"
    const val EXTRA_SESSION_ID = "session_id"
    const val EXTRA_PROMPT = "prompt"
    /** Names the request that [LaunchRequests] holds for the main activity. Not a credential. */
    const val EXTRA_LAUNCH_ID = "launch_id"

    const val ROUTE_OPEN_APP = "open_app"
    const val ROUTE_OPEN_CHAT = "open_chat"
    const val ROUTE_NEW_CHAT = "new_chat"
    const val ROUTE_NEW_CHAT_VOICE = "new_chat_voice"
    const val ROUTE_SEND_PROMPT = "send_prompt"
    const val ROUTE_DRAFT_PROMPT = "draft_prompt"

    private const val MAX_ID_LENGTH = 256

    fun intent(context: Context, request: LaunchRequest): Intent {
        val route: String
        val extras = mutableMapOf<String, String>()
        when (request) {
            LaunchRequest.OpenApp -> route = ROUTE_OPEN_APP
            is LaunchRequest.OpenChat -> {
                route = ROUTE_OPEN_CHAT
                extras[EXTRA_PROFILE_ID] = request.profileId
                extras[EXTRA_SESSION_ID] = request.sessionId
            }
            is LaunchRequest.NewChat -> route = if (request.voice) ROUTE_NEW_CHAT_VOICE else ROUTE_NEW_CHAT
            is LaunchRequest.SendPrompt -> {
                route = ROUTE_SEND_PROMPT
                request.profileId?.let { extras[EXTRA_PROFILE_ID] = it }
                extras[EXTRA_PROMPT] = request.prompt
            }
            is LaunchRequest.DraftPrompt -> {
                route = ROUTE_DRAFT_PROMPT
                extras[EXTRA_PROMPT] = request.prompt
            }
        }
        return Intent(context, RouteActivity::class.java).apply {
            action = ACTION
            putExtra(EXTRA_ROUTE, route)
            extras.forEach { (key, value) -> putExtra(key, value) }
            // PendingIntents match on action, data and component but not extras, so give each route its own data.
            // The data holds the payload itself, not a hash of it, so two prompts can never share an identity.
            data = Uri.Builder().scheme("hermes-route").authority(route).apply {
                extras.toSortedMap().forEach { (key, value) -> appendQueryParameter(key, value) }
            }.build()
        }
    }

    fun parse(intent: Intent?): LaunchRequest? {
        if (intent?.action != ACTION) return null
        return when (intent.getStringExtra(EXTRA_ROUTE)) {
            ROUTE_OPEN_APP -> LaunchRequest.OpenApp
            ROUTE_OPEN_CHAT -> {
                val profileId = id(intent, EXTRA_PROFILE_ID) ?: return null
                val sessionId = id(intent, EXTRA_SESSION_ID) ?: return null
                LaunchRequest.OpenChat(profileId, sessionId)
            }
            ROUTE_NEW_CHAT -> LaunchRequest.NewChat(voice = false)
            ROUTE_NEW_CHAT_VOICE -> LaunchRequest.NewChat(voice = true)
            ROUTE_SEND_PROMPT -> prompt(intent)?.let { LaunchRequest.SendPrompt(optionalId(intent, EXTRA_PROFILE_ID), it) }
            ROUTE_DRAFT_PROMPT -> prompt(intent)?.let(LaunchRequest::DraftPrompt)
            else -> null
        }
    }

    private fun id(intent: Intent, key: String): String? =
        intent.getStringExtra(key)?.takeIf { it.isNotBlank() && it.length <= MAX_ID_LENGTH }

    private fun optionalId(intent: Intent, key: String): String? = id(intent, key)

    /** Rejects text that needs trimming so a sent prompt is exactly the one the user saw. */
    private fun prompt(intent: Intent): String? {
        val raw = intent.getStringExtra(EXTRA_PROMPT) ?: return null
        val draft = ShareIntentParser.sanitize(raw, WatchSyncContract.MAX_QUICK_PROMPT_LENGTH) ?: return null
        return draft.text.takeUnless { draft.wasTruncated }
    }
}

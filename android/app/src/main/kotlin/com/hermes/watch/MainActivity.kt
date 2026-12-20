package com.hermes.watch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.wear.compose.material3.AppScaffold
import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.ui.navigation.HermesNavHost
import com.hermes.watch.ui.navigation.LaunchRequest
import com.hermes.watch.ui.theme.HermesTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val launchRequests = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Drop touches while another window covers ours, so an overlay cannot steer a tap onto "Allow".
        window.decorView.filterTouchesWhenObscured = true
        window.setHideOverlayWindows(true)
        if (savedInstanceState == null) launchRequests.value = parseLaunch(intent, appContainer.launchGuard.token)
        val container = appContainer
        setContent {
            HermesTheme {
                AppScaffold {
                    HermesNavHost(
                        container = container,
                        launchRequests = launchRequests,
                        onLaunchHandled = { launchRequests.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseLaunch(intent, appContainer.launchGuard.token)?.let { launchRequests.value = it }
    }

    companion object {
        const val EXTRA_ACTION = "com.hermes.watch.extra.ACTION"

        /**
         * Index into the user's saved quick prompts. Launchers pass an index, never prompt text,
         * so even a valid launch cannot submit arbitrary text.
         */
        const val EXTRA_PROMPT_INDEX = "com.hermes.watch.extra.PROMPT_INDEX"

        /** Must equal [LaunchGuard.token]; launches without it open the home screen and nothing else. */
        const val EXTRA_LAUNCH_TOKEN = "com.hermes.watch.extra.LAUNCH_TOKEN"
        const val EXTRA_SESSION_ID = "com.hermes.watch.extra.SESSION_ID"
        const val EXTRA_PROFILE_MISMATCH = "com.hermes.watch.extra.PROFILE_MISMATCH"
        const val ACTION_NEW_VOICE = "new_voice"
        const val ACTION_PROMPT = "prompt"
        const val ACTION_HANDOFF_SESSION = "handoff_session"

        fun newVoiceSessionIntent(context: Context, launchToken: String): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, ACTION_NEW_VOICE)
                .putExtra(EXTRA_LAUNCH_TOKEN, launchToken)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun handoffSessionIntent(
            context: Context,
            launchToken: String,
            sessionId: String,
            profileMismatch: Boolean = false,
        ): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, ACTION_HANDOFF_SESSION)
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_PROFILE_MISMATCH, profileMismatch)
                .putExtra(EXTRA_LAUNCH_TOKEN, launchToken)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun parseLaunch(intent: Intent?, expectedToken: String): LaunchRequest? =
            parseLaunch(
                action = runCatching { intent?.getStringExtra(EXTRA_ACTION) }.getOrNull(),
                promptIndex = runCatching { intent?.getIntExtra(EXTRA_PROMPT_INDEX, -1) }.getOrNull() ?: -1,
                token = runCatching { intent?.getStringExtra(EXTRA_LAUNCH_TOKEN) }.getOrNull(),
                expectedToken = expectedToken,
                sessionId = runCatching { intent?.getStringExtra(EXTRA_SESSION_ID) }.getOrNull(),
                profileMismatch = runCatching { intent?.getBooleanExtra(EXTRA_PROFILE_MISMATCH, false) }.getOrNull() ?: false,
            )

        /** Pure form of [parseLaunch] for tests. Extras from other apps (no valid token) are ignored. */
        fun parseLaunch(
            action: String?,
            promptIndex: Int,
            token: String?,
            expectedToken: String,
            sessionId: String? = null,
            profileMismatch: Boolean = false,
        ): LaunchRequest? {
            if (action == null || !LaunchGuard.matches(expectedToken, token)) return null
            return when (action) {
                ACTION_NEW_VOICE -> LaunchRequest.NewVoiceSession
                ACTION_PROMPT -> promptIndex.takeIf { it >= 0 }?.let { LaunchRequest.QuickPrompt(it) }
                ACTION_HANDOFF_SESSION -> sessionId?.takeIf { WatchSyncContract.isValidId(it) }?.let {
                    LaunchRequest.HandoffSession(it, profileMismatch = profileMismatch)
                }
                else -> null
            }
        }
    }
}

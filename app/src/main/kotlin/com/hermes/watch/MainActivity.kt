package com.hermes.watch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.wear.compose.material3.AppScaffold
import com.hermes.watch.ui.navigation.HermesNavHost
import com.hermes.watch.ui.navigation.LaunchRequest
import com.hermes.watch.ui.theme.HermesTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val launchRequests = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) launchRequests.value = parseLaunch(intent)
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
        parseLaunch(intent)?.let { launchRequests.value = it }
    }

    companion object {
        const val EXTRA_ACTION = "com.hermes.watch.extra.ACTION"

        /**
         * Index into the user's saved quick prompts. Launchers pass an index, never prompt text,
         * because this activity is exported: another app must not be able to submit arbitrary text.
         */
        const val EXTRA_PROMPT_INDEX = "com.hermes.watch.extra.PROMPT_INDEX"
        const val ACTION_NEW_VOICE = "new_voice"
        const val ACTION_PROMPT = "prompt"

        fun newVoiceSessionIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ACTION, ACTION_NEW_VOICE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun parseLaunch(intent: Intent?): LaunchRequest? = when (intent?.getStringExtra(EXTRA_ACTION)) {
            ACTION_NEW_VOICE -> LaunchRequest.NewVoiceSession
            ACTION_PROMPT -> intent.getIntExtra(EXTRA_PROMPT_INDEX, -1)
                .takeIf { it >= 0 }
                ?.let { LaunchRequest.QuickPrompt(it) }
            else -> null
        }
    }
}

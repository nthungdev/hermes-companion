package com.hermes.mobile.auth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.hermes.mobile.ui.theme.AppearanceHost
import com.hermes.mobile.ui.theme.HermesAppTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The application provides the sign-in manager through this. Tests use their own application. */
interface NativeSignInHost {
    val nativeSignInManager: NativeSignInManager
}

/**
 * Signs a profile in with the gateway's native PKCE flow.
 *
 * 1. It asks [NativeSignInManager.begin] for the authorize URL (which binds the loopback listener) and
 *    opens it in a Custom Tab, or the default browser when no browser supports Custom Tabs.
 * 2. When the listener gets the redirect, it starts itself with `CLEAR_TOP | SINGLE_TOP`. That brings
 *    it forward and closes the Custom Tab above it, while the manager redeems the code.
 * 3. It finishes with `RESULT_OK` once the grant is stored, or shows the error with Try again.
 *
 * Coming back from the browser while the listener still waits means the user closed the tab: the
 * attempt is cancelled. If the process died while the browser was open, the attempt is gone and the
 * screen asks the user to try again.
 */
class NativeSignInActivity : ComponentActivity() {
    private lateinit var manager: NativeSignInManager
    private lateinit var profileId: String

    /** True once this screen went to the background with the browser open. */
    private var leftForBrowser = false
    private var browserOpened = false
    private val localError = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = application as? NativeSignInHost
        val id = intent.getStringExtra(EXTRA_PROFILE_ID)
        if (host == null || id.isNullOrBlank()) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        manager = host.nativeSignInManager
        profileId = id
        browserOpened = savedInstanceState?.getBoolean(STATE_BROWSER_OPENED) ?: false
        leftForBrowser = savedInstanceState?.getBoolean(STATE_LEFT_FOR_BROWSER) ?: false

        val progress = manager.progress.value
        if (savedInstanceState == null) {
            startAttempt()
        } else if (browserOpened && progress.isIdleFor(profileId)) {
            // The process restarted while the browser was open: the verifier is gone.
            localError.value = "Sign-in was interrupted. Try again."
        }

        lifecycleScope.launch {
            manager.progress.collect(::onProgress)
        }

        setContent {
            HermesAppTheme(application as? AppearanceHost) {
                val state by manager.progress.collectAsStateWithLifecycle()
                val error by localError.collectAsStateWithLifecycle()
                SignInContent(
                    progress = state,
                    localError = error,
                    onRetry = ::startAttempt,
                    onClose = ::close,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Brought forward by the listener, or relaunched from the profile screen. The progress
        // collector does the rest.
    }

    override fun onResume() {
        super.onResume()
        if (!::manager.isInitialized) return
        manager.onScreenResumed()
        if (leftForBrowser) {
            leftForBrowser = false
            manager.cancelIfWaiting()
        }
    }

    override fun onPause() {
        super.onPause()
        if (::manager.isInitialized) manager.onScreenPaused()
    }

    override fun onStop() {
        super.onStop()
        if (::manager.isInitialized && browserOpened && manager.progress.value is SignInProgress.WaitingForBrowser) {
            leftForBrowser = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_BROWSER_OPENED, browserOpened)
        outState.putBoolean(STATE_LEFT_FOR_BROWSER, leftForBrowser)
    }

    private fun startAttempt() {
        localError.value = null
        browserOpened = false
        leftForBrowser = false
        lifecycleScope.launch {
            val url = manager.begin(profileId) ?: return@launch
            if (openBrowser(url)) {
                browserOpened = true
            } else {
                manager.cancel()
                localError.value = "No browser is installed to sign in with."
            }
        }
    }

    private fun onProgress(progress: SignInProgress) {
        when (progress) {
            is SignInProgress.Exchanging, is SignInProgress.Failed -> if (progress.profileIdOrNull() == profileId) bringForward()
            is SignInProgress.SignedIn -> if (progress.profileId == profileId) {
                bringForward()
                manager.acknowledge()
                setResult(Activity.RESULT_OK)
                finish()
            }
            is SignInProgress.Cancelled -> if (progress.profileId == profileId) {
                manager.acknowledge()
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
            else -> Unit
        }
    }

    /** Starting this activity again with CLEAR_TOP closes the Custom Tab that sits above it. */
    private fun bringForward() {
        if (!browserOpened) return
        browserOpened = false
        leftForBrowser = false
        startActivity(
            Intent(this, NativeSignInActivity::class.java)
                .putExtra(EXTRA_PROFILE_ID, profileId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    private fun close() {
        manager.cancel()
        manager.acknowledge()
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private fun openBrowser(url: String): Boolean {
        val uri = url.toUri()
        if (CustomTabsClient.getPackageName(this, null) != null) {
            try {
                CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, uri)
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall through to the default browser.
            }
        }
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    companion object {
        const val EXTRA_PROFILE_ID = "com.hermes.mobile.auth.PROFILE_ID"
        private const val STATE_BROWSER_OPENED = "browser_opened"
        private const val STATE_LEFT_FOR_BROWSER = "left_for_browser"

        fun intent(context: Context, profileId: String): Intent =
            Intent(context, NativeSignInActivity::class.java).putExtra(EXTRA_PROFILE_ID, profileId)
    }
}

private fun SignInProgress.profileIdOrNull(): String? = when (this) {
    SignInProgress.Idle -> null
    is SignInProgress.WaitingForBrowser -> profileId
    is SignInProgress.Exchanging -> profileId
    is SignInProgress.SignedIn -> profileId
    is SignInProgress.Failed -> profileId
    is SignInProgress.Cancelled -> profileId
}

private fun SignInProgress.isIdleFor(profileId: String): Boolean = profileIdOrNull() != profileId

@androidx.compose.runtime.Composable
private fun SignInContent(
    progress: SignInProgress,
    localError: String?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val error = localError ?: (progress as? SignInProgress.Failed)?.message
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Sign in with Hermes", style = MaterialTheme.typography.headlineSmall)
            if (error != null) {
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
            } else {
                // Static text, no spinner: this screen sits behind the browser almost all the time.
                Text(
                    if (progress is SignInProgress.Exchanging) "Finishing sign-in..." else "Continue in the browser...",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}

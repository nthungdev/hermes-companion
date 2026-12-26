package com.hermes.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hermes.mobile.data.MobileRoutines
import com.hermes.mobile.config.QrConfigureParser
import com.hermes.mobile.config.ShareIntentParser
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.launch.LaunchRoutes
import com.hermes.mobile.launch.PendingLaunch
import com.hermes.mobile.notifications.NotificationApprovalTarget
import com.hermes.mobile.notifications.NotificationChat
import com.hermes.mobile.ui.CompanionViewModel
import com.hermes.mobile.ui.HermesMobileRoot
import com.hermes.mobile.ui.MobileShortcut
import com.hermes.mobile.ui.MobileShortcuts
import com.hermes.mobile.ui.ShortcutRegistry
import com.hermes.mobile.ui.theme.HermesAppTheme
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.tasks.RoutinesViewModel
import com.hermes.watch.protocol.ProjectOperations

class MainActivity : ComponentActivity() {
    private val container get() = (application as HermesMobileApp).container
    private var incomingConfigureUri by mutableStateOf<String?>(null)
    private var incomingHandoffRequested by mutableStateOf(false)
    private var incomingSharedDraft by mutableStateOf<SharedDraft?>(null)
    private var notificationChat by mutableStateOf<NotificationChat?>(null)
    private var notificationApprovalTarget by mutableStateOf<NotificationApprovalTarget?>(null)
    private var launch by mutableStateOf<PendingLaunch?>(null)
    private val shortcuts = ShortcutRegistry()
    // The fragment version check applies to FragmentActivity. This activity uses ComponentActivity.
    @SuppressLint("InvalidFragmentVersionForActivityResult")
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        container.turnNotifications.refreshPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Hold the splash until the Appearance settings are read, so the first frame has the chosen theme.
        installSplashScreen().setKeepOnScreenCondition { container.appearanceSettings.value == null }
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            incomingConfigureUri = extractConfigureUri(intent)
            incomingHandoffRequested = isHandoffUri(intent)
            incomingSharedDraft = ShareIntentParser.parse(intent)
            val approvalTarget = container.turnNotifications.approvalTargetForIntent(intent)
            if (approvalTarget != null) {
                notificationApprovalTarget = approvalTarget
                notificationChat = null
            } else {
                notificationChat = container.turnNotifications.chatForIntent(intent)
            }
        }
        takeLaunchRequest()
        setContent {
            HermesAppTheme(application as HermesMobileApp) {
                val pendingHandoff by container.handoffCoordinator.pending.collectAsStateWithLifecycle()
                val companionVm = viewModel {
                    CompanionViewModel(
                        configStore = container.configStore,
                        gatewayClient = container.gatewayClient,
                        watchSync = container.watchSync,
                        gateway = container.gateway,
                        nativeAuth = container.nativeSignIn,
                        appearanceStore = container.appearance,
                        deferSettingsProbes = true,
                    )
                }
                val sessionsVm = viewModel {
                    SessionsViewModel(
                        gateway = container.gateway,
                        configStore = container.configStore,
                        history = container.history,
                        projectOperations = container.gateway as? ProjectOperations,
                    )
                }
                val routinesVm = (container.gateway as? MobileRoutines)?.let { routines ->
                    viewModel { RoutinesViewModel(routines) }
                }
                HermesMobileRoot(
                    companionViewModel = companionVm,
                    chatViewModel = container.chatViewModel,
                    appearance = container.appearance,
                    sessionsViewModel = sessionsVm,
                    routinesViewModel = routinesVm,
                    incomingConfigureUri = incomingConfigureUri,
                    onIncomingConfigureHandled = { incomingConfigureUri = null },
                    incomingHandoffRequested = incomingHandoffRequested,
                    onIncomingHandoffRequestedHandled = { incomingHandoffRequested = false },
                    pendingHandoff = pendingHandoff,
                    onPendingHandoffHandled = container.handoffCoordinator::markHandled,
                    incomingSharedDraft = incomingSharedDraft,
                    onIncomingSharedDraftHandled = { incomingSharedDraft = null },
                    notificationChat = notificationChat,
                    onNotificationChatHandled = { notificationChat = null },
                    notificationApprovalTarget = notificationApprovalTarget,
                    onNotificationApprovalTargetHandled = { notificationApprovalTarget = null },
                    launch = launch,
                    onLaunchHandled = { launch = null },
                    onFirstSend = ::requestNotificationPermission,
                    shortcuts = shortcuts,
                )
            }
        }
    }

    /**
     * Ctrl+N and Esc work even when nothing in the window has focus, for example while the composer is
     * disabled during a reply. Android calls this only for keys no view handled, so a focused composable
     * still sees the key first.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val shortcut = MobileShortcuts.match(androidx.compose.ui.input.key.KeyEvent(event))
        if (shortcut != null && shortcuts.handler?.invoke(shortcut) == true) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onProvideKeyboardShortcuts(
        data: MutableList<KeyboardShortcutGroup>,
        menu: Menu?,
        deviceId: Int,
    ) {
        data.add(
            KeyboardShortcutGroup(
                getString(R.string.app_name),
                listOf(
                    KeyboardShortcutInfo(MobileShortcut.NEW_CHAT.label, KeyEvent.KEYCODE_N, KeyEvent.META_CTRL_ON),
                    KeyboardShortcutInfo("Send", KeyEvent.KEYCODE_ENTER, 0),
                    KeyboardShortcutInfo("New line", KeyEvent.KEYCODE_ENTER, KeyEvent.META_SHIFT_ON),
                    KeyboardShortcutInfo(MobileShortcut.CANCEL_TURN.label, KeyEvent.KEYCODE_ESCAPE, 0),
                ),
            ),
        )
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    override fun onStart() {
        super.onStart()
        container.setForeground(true)
    }

    override fun onStop() {
        container.setForeground(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractConfigureUri(intent)?.let { incomingConfigureUri = it }
        if (isHandoffUri(intent)) incomingHandoffRequested = true
        ShareIntentParser.parse(intent)?.let { incomingSharedDraft = it }
        val approvalTarget = container.turnNotifications.approvalTargetForIntent(intent)
        if (approvalTarget != null) {
            notificationApprovalTarget = approvalTarget
            notificationChat = null
        } else {
            container.turnNotifications.chatForIntent(intent)?.let { notificationChat = it }
        }
        takeLaunchRequest()
    }

    /**
     * Requests from the widget, tile, and shortcuts arrive in process memory. The intent carries only the
     * id of the request, so this takes it before composition and no timer runs during a slow cold start.
     */
    private fun takeLaunchRequest() {
        container.launchRequests.take(intent?.getStringExtra(LaunchRoutes.EXTRA_LAUNCH_ID))?.let { launch = it }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) return
        val preferences = getSharedPreferences("notification_permission", MODE_PRIVATE)
        if (preferences.getBoolean("requested", false)) return
        preferences.edit().putBoolean("requested", true).apply()
        requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun extractConfigureUri(intent: Intent?): String? {
        val data = intent?.data ?: return null
        if (!data.scheme.equals(QrConfigureParser.DEEP_LINK_SCHEME, ignoreCase = true)) return null
        if (!data.host.equals(QrConfigureParser.DEEP_LINK_HOST, ignoreCase = true)) return null
        return data.toString()
    }

    private fun isHandoffUri(intent: Intent?): Boolean {
        val data = intent?.data ?: return false
        return data.scheme.equals(QrConfigureParser.DEEP_LINK_SCHEME, ignoreCase = true) &&
            data.host.equals(HANDOFF_DEEP_LINK_HOST, ignoreCase = true)
    }

    private companion object {
        const val HANDOFF_DEEP_LINK_HOST = "handoff"
    }
}

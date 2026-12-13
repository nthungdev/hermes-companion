package com.hermes.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hermes.mobile.sync.IncomingPhoneHandoff
import com.hermes.mobile.ui.chat.ChatScreen
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.qr.QrScannerScreen
import com.hermes.mobile.ui.sessions.SessionsScreen
import com.hermes.mobile.ui.sessions.SessionsViewModel

enum class MobileTab(val label: String) {
    CHAT("Chat"),
    SESSIONS("Sessions"),
    WATCH("Watch"),
}

@Composable
fun HermesMobileRoot(
    companionViewModel: CompanionViewModel,
    chatViewModel: ChatViewModel,
    sessionsViewModel: SessionsViewModel,
    incomingConfigureUri: String?,
    onIncomingConfigureHandled: () -> Unit,
    incomingHandoffRequested: Boolean = false,
    onIncomingHandoffRequestedHandled: () -> Unit = {},
    pendingHandoff: IncomingPhoneHandoff? = null,
    onPendingHandoffHandled: (Long) -> Unit = {},
) {
    var selectedTab by rememberSaveable { mutableStateOf(MobileTab.CHAT) }
    var showQrScanner by rememberSaveable { mutableStateOf(false) }

    val companionState by companionViewModel.state.collectAsStateWithLifecycle()
    val chatState by chatViewModel.state.collectAsStateWithLifecycle()
    val sessionsState by sessionsViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(incomingConfigureUri) {
        if (!incomingConfigureUri.isNullOrBlank()) {
            companionViewModel.importQrLink(incomingConfigureUri)
            showQrScanner = false
            selectedTab = MobileTab.WATCH
            onIncomingConfigureHandled()
        }
    }

    LaunchedEffect(incomingHandoffRequested) {
        if (incomingHandoffRequested) {
            showQrScanner = false
            selectedTab = MobileTab.CHAT
            onIncomingHandoffRequestedHandled()
        }
    }

    LaunchedEffect(pendingHandoff) {
        val handoff = pendingHandoff ?: return@LaunchedEffect
        showQrScanner = false
        selectedTab = MobileTab.CHAT
        chatViewModel.handleIncomingHandoff(handoff.sessionId, handoff.profileId)
        onPendingHandoffHandled(handoff.id)
    }

    if (showQrScanner) {
        Scaffold { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                QrScannerScreen(
                    errorMessage = companionState.qrError,
                    onImportRawLink = { raw ->
                        val ok = companionViewModel.importQrLink(raw)
                        if (ok) {
                            showQrScanner = false
                            selectedTab = MobileTab.WATCH
                        }
                        ok
                    },
                    onBack = {
                        companionViewModel.clearQrError()
                        showQrScanner = false
                    },
                )
            }
        }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == MobileTab.CHAT,
                    onClick = { selectedTab = MobileTab.CHAT },
                    icon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                    label = { Text(MobileTab.CHAT.label) },
                )
                NavigationBarItem(
                    selected = selectedTab == MobileTab.SESSIONS,
                    onClick = {
                        selectedTab = MobileTab.SESSIONS
                        sessionsViewModel.refresh()
                    },
                    icon = { Icon(Icons.Filled.History, contentDescription = null) },
                    label = { Text(MobileTab.SESSIONS.label) },
                )
                NavigationBarItem(
                    selected = selectedTab == MobileTab.WATCH,
                    onClick = { selectedTab = MobileTab.WATCH },
                    icon = { Icon(Icons.Filled.Watch, contentDescription = null) },
                    label = { Text(MobileTab.WATCH.label) },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (selectedTab) {
                MobileTab.CHAT -> ChatScreen(
                    state = chatState,
                    onDraftChange = chatViewModel::onDraftChange,
                    onSendPrompt = { chatViewModel.sendPrompt() },
                    onSelectQuickPrompt = { prompt -> chatViewModel.sendPrompt(prompt) },
                    onCancelTurn = chatViewModel::cancelTurn,
                    onRetryLast = chatViewModel::retryLast,
                    onRespondApproval = chatViewModel::respondToApproval,
                    onToggleApprovalDetails = chatViewModel::toggleApprovalDetails,
                    onNewChat = chatViewModel::newChat,
                    onOpenSetup = { selectedTab = MobileTab.WATCH },
                    onContinueOnWatch = chatViewModel::continueOnWatch,
                    onDismissHandoffMessage = chatViewModel::clearHandoffMessage,
                    onConfirmProfileSwitch = chatViewModel::confirmProfileSwitchAndOpen,
                    onOpenHandoffOnCurrentProfile = chatViewModel::openHandoffOnCurrentProfile,
                    onDismissHandoffPrompt = chatViewModel::dismissHandoffPrompt,
                )
                MobileTab.SESSIONS -> SessionsScreen(
                    state = sessionsState,
                    onRefresh = sessionsViewModel::refresh,
                    onSelectSession = sessionsViewModel::openTranscript,
                    onCloseTranscript = sessionsViewModel::closeTranscript,
                    onReloadTranscript = sessionsViewModel::reloadSelectedTranscript,
                    onContinueInChat = { session ->
                        sessionsViewModel.closeTranscript()
                        chatViewModel.openSession(session)
                        selectedTab = MobileTab.CHAT
                    },
                    onOpenSetup = { selectedTab = MobileTab.WATCH },
                )
                MobileTab.WATCH -> CompanionScreen(
                    state = companionState,
                    onProfileNameChange = companionViewModel::onProfileNameChange,
                    onUrlChange = companionViewModel::onUrlChange,
                    onTokenChange = companionViewModel::onTokenChange,
                    onModelChange = companionViewModel::onModelChange,
                    onTicketEndpointChange = companionViewModel::onTicketEndpointChange,
                    onSelectProfile = companionViewModel::selectProfile,
                    onNewProfile = companionViewModel::startNewProfile,
                    onSaveProfile = companionViewModel::saveProfileOnly,
                    onDeleteProfile = companionViewModel::deleteProfile,
                    onDemoModeChange = companionViewModel::setDemoMode,
                    onLoadModels = companionViewModel::loadRuntimeModels,
                    onNewQuickPromptChange = companionViewModel::onNewQuickPromptChange,
                    onAddQuickPrompt = companionViewModel::addQuickPrompt,
                    onRemoveQuickPrompt = companionViewModel::removeQuickPrompt,
                    onResetQuickPrompts = companionViewModel::resetQuickPrompts,
                    onSyncQuickPrompts = { companionViewModel.syncQuickPromptsToWatch() },
                    onOpenQrScanner = {
                        companionViewModel.clearQrError()
                        showQrScanner = true
                    },
                    onTestConnection = companionViewModel::testConnection,
                    onRefreshWatches = companionViewModel::refreshWatches,
                    onSyncToWatch = { companionViewModel.syncToWatch() },
                )
            }
        }
    }
}

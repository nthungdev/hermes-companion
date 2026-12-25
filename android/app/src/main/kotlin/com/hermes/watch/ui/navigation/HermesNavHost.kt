package com.hermes.watch.ui.navigation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.concurrent.futures.await
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.hermes.watch.protocol.WatchSyncContract
import com.hermes.watch.AppContainer
import com.hermes.watch.ui.approval.ApprovalOutcome
import com.hermes.watch.ui.approval.ApprovalScreen
import com.hermes.watch.ui.common.rememberTextInput
import com.hermes.watch.ui.conversation.ConversationActions
import com.hermes.watch.ui.conversation.ConversationArgs
import com.hermes.watch.ui.conversation.ConversationEffect
import com.hermes.watch.ui.conversation.ConversationScreen
import com.hermes.watch.ui.conversation.ConversationViewModel
import com.hermes.watch.ui.conversation.ListenPurpose
import com.hermes.watch.ui.home.HomeRequestSummary
import com.hermes.watch.ui.home.HomeScreen
import com.hermes.watch.ui.home.HomeViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import com.hermes.watch.ui.pairing.PhoneLinkScreen
import com.hermes.watch.ui.prompts.EditPromptsScreen
import com.hermes.watch.ui.prompts.QuickPromptsScreen
import com.hermes.watch.ui.prompts.QuickPromptsViewModel
import com.hermes.watch.ui.sessions.SessionsScreen
import com.hermes.watch.ui.sessions.SessionsViewModel
import com.hermes.watch.ui.settings.ChoiceScreen
import com.hermes.watch.ui.settings.SettingsActions
import com.hermes.watch.ui.settings.SettingsScreen
import com.hermes.watch.ui.settings.SettingsViewModel
import com.hermes.watch.voice.AndroidSpeechInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A request from outside the nav graph (tile, complication, launcher intent) to open a screen. */
sealed interface LaunchRequest {
    data object NewVoiceSession : LaunchRequest
    /** Index into the saved quick prompts. */
    data class QuickPrompt(val index: Int) : LaunchRequest
    /** Session handed off from the companion phone app. */
    data class HandoffSession(val sessionId: String, val profileMismatch: Boolean = false) : LaunchRequest
}

object Routes {
    const val HOME = "home"
    const val CONVERSATION = "conversation?session={session}&voice={voice}&prompt={prompt}&handoff={handoff}&mismatch={mismatch}"
    const val SESSIONS = "sessions"
    const val PROMPTS = "prompts"
    const val PROMPTS_EDIT = "prompts/edit"
    const val SETTINGS = "settings"
    const val SETTINGS_PAIR = "settings/pair"
    const val SETTINGS_MODEL = "settings/model"
    const val SETTINGS_VOICE = "settings/voice"

    fun conversation(
        session: String? = null,
        voice: Boolean = false,
        prompt: String? = null,
        handoff: Boolean = false,
        profileMismatch: Boolean = false,
    ): String = "conversation?session=${enc(session)}&voice=$voice&prompt=${enc(prompt)}&handoff=$handoff&mismatch=$profileMismatch"

    private fun enc(value: String?) = if (value == null) "" else android.net.Uri.encode(value)
}

@Composable
fun HermesNavHost(
    container: AppContainer,
    launchRequests: StateFlow<LaunchRequest?>,
    onLaunchHandled: () -> Unit,
    navController: NavHostController = rememberSwipeDismissableNavController(),
) {
    val pending by launchRequests.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        when (val request = pending) {
            null -> return@LaunchedEffect
            LaunchRequest.NewVoiceSession -> navController.navigate(Routes.conversation(voice = true))
            is LaunchRequest.QuickPrompt -> {
                val prompt = container.quickPrompts.prompts.first().getOrNull(request.index)
                navController.navigate(Routes.conversation(voice = prompt == null, prompt = prompt))
            }
            is LaunchRequest.HandoffSession -> {
                navController.navigate(
                    Routes.conversation(
                        session = request.sessionId,
                        handoff = true,
                        profileMismatch = request.profileMismatch,
                    ),
                ) {
                    popUpTo(Routes.HOME) { inclusive = false }
                }
            }
        }
        onLaunchHandled()
    }

    val lastResolvedOutcome = remember { MutableStateFlow<HomeRequestSummary.Resolved?>(null) }

    SwipeDismissableNavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val vm = viewModel { HomeViewModel(container.connection, container.settings, lastResolvedOutcome) }
            val state by vm.state.collectAsStateWithLifecycle()
            HoldConnection(container)
            HomeScreen(
                state = state,
                onNewSession = { navController.navigate(Routes.conversation(voice = true)) },
                onRecentSessions = { navController.navigate(Routes.SESSIONS) },
                onQuickPrompts = { navController.navigate(Routes.PROMPTS) },
                onSettings = { navController.navigate(Routes.SETTINGS) },
                onStatusClick = { if (state.configured) vm.retry() else navController.navigate(Routes.SETTINGS) },
                onReviewRequest = { sessionId ->
                    navController.navigate(Routes.conversation(session = sessionId, handoff = sessionId != null))
                },
            )
        }

        composable(
            Routes.CONVERSATION,
            arguments = listOf(
                navArgument("session") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("voice") { type = NavType.BoolType; defaultValue = false },
                navArgument("prompt") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("handoff") { type = NavType.BoolType; defaultValue = false },
                navArgument("mismatch") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            val bundle = entry.arguments
            val args = ConversationArgs(
                sessionId = bundle?.getString("session")?.takeIf { it.isNotEmpty() },
                startVoice = bundle?.getBoolean("voice") ?: false,
                prompt = bundle?.getString("prompt")?.takeIf { it.isNotEmpty() },
                fromHandoff = bundle?.getBoolean("handoff") ?: false,
                profileMismatch = bundle?.getBoolean("mismatch") ?: false,
            )
            ConversationRoute(
                container = container,
                args = args,
                onOutcomeChanged = { sessionId, outcome ->
                    lastResolvedOutcome.value = outcome?.let { HomeRequestSummary.Resolved(sessionId, it) }
                },
                onDone = { navController.popBackStack(Routes.HOME, inclusive = false) },
            )
        }

        composable(Routes.SESSIONS) {
            val vm = viewModel { SessionsViewModel(container.connection, container.sessionCache) }
            val state by vm.state.collectAsStateWithLifecycle()
            SessionsScreen(
                state = state,
                onOpen = { id -> navController.navigate(Routes.conversation(session = id)) },
                onRefresh = vm::refresh,
            )
        }

        composable(Routes.PROMPTS) {
            val vm = viewModel { QuickPromptsViewModel(container.quickPrompts) }
            val prompts by vm.prompts.collectAsStateWithLifecycle()
            val textInput = rememberTextInput { text -> navController.navigate(Routes.conversation(prompt = text)) }
            QuickPromptsScreen(
                prompts = prompts,
                onSend = { navController.navigate(Routes.conversation(prompt = it)) },
                onTypeOrDictate = { textInput("Ask Hermes") },
                onEdit = { navController.navigate(Routes.PROMPTS_EDIT) },
            )
        }

        composable(Routes.PROMPTS_EDIT) {
            val vm = viewModel { QuickPromptsViewModel(container.quickPrompts) }
            val prompts by vm.prompts.collectAsStateWithLifecycle()
            var editing by remember { mutableStateOf<Int?>(null) }
            val textInput = rememberTextInput { text ->
                val index = editing
                if (index == null) vm.add(text) else vm.replace(index, text)
                editing = null
            }
            EditPromptsScreen(
                prompts = prompts,
                onEditPrompt = { index -> editing = index; textInput("Edit prompt") },
                onDeletePrompt = vm::remove,
                onAdd = { editing = null; textInput("New prompt") },
                onReset = vm::resetDefaults,
            )
        }

        composable(Routes.SETTINGS) {
            val vm = settingsViewModel(container)
            val state by vm.state.collectAsStateWithLifecycle()
            var field by remember { mutableStateOf<String?>(null) }
            val textInput = rememberTextInput { text ->
                when (field) {
                    "url" -> vm.setGatewayUrl(text)
                    "token" -> vm.setToken(text)
                    "ticket" -> vm.setTicketEndpoint(text)
                }
                field = null
            }
            SettingsScreen(
                state = state,
                actions = SettingsActions(
                    onLinkPhone = { navController.navigate(Routes.SETTINGS_PAIR) },
                    onEditUrl = { field = "url"; textInput("Gateway URL (https://…)") },
                    onEditToken = { field = "token"; textInput("API token") },
                    onEditTicket = { field = "ticket"; textInput("Ticket endpoint, e.g. /api/auth/ws-ticket") },
                    onPickModel = { navController.navigate(Routes.SETTINGS_MODEL) },
                    onPickVoice = { navController.navigate(Routes.SETTINGS_VOICE) },
                    onSpeedDown = { vm.changeSpeed(-1) },
                    onSpeedUp = { vm.changeSpeed(1) },
                    onAutoListen = vm::setAutoListen,
                    onDemoMode = vm::setDemoMode,
                    onHealthCheck = vm::runHealthCheck,
                ),
            )
        }

        composable(Routes.SETTINGS_PAIR) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            var openedOnPhone by remember { mutableStateOf<Boolean?>(null) }
            PhoneLinkScreen(
                openedOnPhone = openedOnPhone,
                onOpenPhoneApp = {
                    scope.launch {
                        openedOnPhone = try {
                            RemoteActivityHelper(context).startRemoteActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(WatchSyncContract.LINK_WATCH_URI))
                                    .addCategory(Intent.CATEGORY_BROWSABLE),
                            ).await()
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }

        composable(Routes.SETTINGS_MODEL) {
            val vm = settingsViewModel(container)
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.loadModels() }
            ChoiceScreen(
                title = "Model",
                defaultLabel = "Server default",
                options = state.models.map { it to it },
                selected = state.settings.modelOverride,
                loading = state.modelsLoading,
                onSelect = { vm.setModel(it); navController.popBackStack() },
            )
        }

        composable(Routes.SETTINGS_VOICE) {
            val vm = settingsViewModel(container)
            val state by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.loadVoices() }
            ChoiceScreen(
                title = "Voice",
                defaultLabel = "System default",
                options = state.voices.map { it.name to it.label },
                selected = state.settings.ttsVoice,
                loading = state.voices.isEmpty(),
                onSelect = { vm.setVoice(it); navController.popBackStack() },
            )
        }
    }
}

@Composable
private fun settingsViewModel(container: AppContainer): SettingsViewModel =
    viewModel { SettingsViewModel(container.settings, container.tokens, container.connection, container.speechOutput) }

/** Keeps the gateway connected while the calling screen is started. */
@Composable
private fun HoldConnection(container: AppContainer) {
    LifecycleStartEffect(container) {
        container.connection.acquire()
        onStopOrDispose { container.connection.release() }
    }
}

@Composable
private fun ConversationRoute(
    container: AppContainer,
    args: ConversationArgs,
    onOutcomeChanged: (sessionId: String?, outcome: ApprovalOutcome?) -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val vm = viewModel {
        ConversationViewModel(
            args = args,
            connection = container.connection,
            settings = container.settings,
            sessionCache = container.sessionCache,
            speechInput = container.newSpeechInput(),
            speechOutput = container.speechOutput,
            earcons = container.earcons,
            haptics = container.haptics,
            micPermission = container.micPermission,
            handoffSender = container.handoffSender,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    HoldConnection(container)

    LaunchedEffect(state.sessionId, state.approvalOutcome) {
        onOutcomeChanged(state.sessionId, state.approvalOutcome)
    }

    var purpose by remember { mutableStateOf(ListenPurpose.PROMPT) }
    val keyboardFallback = rememberTextInput { text -> vm.onExternalTranscript(purpose, text) }
    val systemRecognizer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        vm.onExternalTranscript(purpose, text)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.onMicPermissionResult(purpose, granted)
    }

    LaunchedEffect(vm) {
        vm.effects.collect { effect ->
            when (effect) {
                is ConversationEffect.RequestMicPermission -> {
                    purpose = effect.purpose
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                }
                is ConversationEffect.LaunchSystemRecognizer -> {
                    purpose = effect.purpose
                    val prompt = if (effect.purpose == ListenPurpose.APPROVAL) "Yes, always, or no?" else "Ask Hermes"
                    try {
                        systemRecognizer.launch(AndroidSpeechInput.recognizerIntent(context, prompt))
                    } catch (_: ActivityNotFoundException) {
                        keyboardFallback(prompt)
                    }
                }
            }
        }
    }

    val approval = state.pendingApproval
    if (approval != null) {
        ApprovalScreen(
            request = approval,
            detailsExpanded = state.approvalDetailsExpanded,
            listeningForAnswer = state.listeningForApprovalAnswer,
            expired = state.approvalExpired,
            staleReason = state.approvalStaleReason,
            statusLine = state.statusLine.takeIf {
                state.listeningForApprovalAnswer ||
                    it == ConversationViewModel.SAY_YES_NO ||
                    it == ConversationViewModel.ANSWER_NOT_OFFERED ||
                    it == ConversationViewModel.LISTENING_CANCELLED ||
                    state.approvalExpired ||
                    state.approvalStaleReason != null
            },
            onDecision = { requestId, decision -> vm.respondToApproval(requestId, decision, sessionId = state.sessionId) },
            onToggleDetails = vm::toggleApprovalDetails,
            onAnswerByVoice = vm::listenForApprovalAnswer,
            onCancelVoice = vm::cancelListening,
            onDismiss = vm::dismissApproval,
            showContinueOnPhone = (approval.sessionId ?: state.sessionId) != null,
            continuingOnPhone = state.continuingOnPhone,
            handoffStatus = state.handoffStatus,
            handoffSucceeded = state.handoffSucceeded,
            onContinueOnPhone = vm::continueOnPhone,
        )
    } else {
        ConversationScreen(
            state = state,
            actions = ConversationActions(
                onTalk = vm::startListening,
                onFinishListening = vm::finishListening,
                onCancelListening = vm::cancelListening,
                onCancelTurn = vm::cancelTurn,
                onStopSpeaking = vm::stopSpeaking,
                onToggleMute = vm::toggleMute,
                onResume = vm::resumeSpeaking,
                onRetry = { vm.submit(state.userText) },
                onContinueOnPhone = vm::continueOnPhone,
                onDone = onDone,
            ),
        )
    }
}

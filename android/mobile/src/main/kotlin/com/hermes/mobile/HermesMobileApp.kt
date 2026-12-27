package com.hermes.mobile

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.glance.appwidget.updateAll
import androidx.room.Room
import androidx.work.Configuration
import com.hermes.mobile.auth.DataStoreNativeGrantStore
import com.hermes.mobile.auth.NativeCredentials
import com.hermes.mobile.auth.NativeGrantKeepAlive
import com.hermes.mobile.auth.NativeGrantKeepAliveHost
import com.hermes.mobile.auth.NativeGrantRepository
import com.hermes.mobile.auth.NativeSignInHost
import com.hermes.mobile.auth.NativeSignInManager
import com.hermes.mobile.auth.OkHttpGatewayAuthFlows
import com.hermes.mobile.auth.OkHttpGatewayLogout
import com.hermes.mobile.auth.OkHttpNativeAuthApi
import com.hermes.mobile.auth.WorkManagerKeepAliveScheduler
import com.hermes.mobile.data.AppearanceRepository
import com.hermes.mobile.data.DataStoreAppearanceRepository
import com.hermes.mobile.data.DataStoreMobileConfigRepository
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.MobileTinkAead
import com.hermes.mobile.sync.MobileHandoffCoordinator
import com.hermes.mobile.sync.MobilePairedNodeVerifier
import com.hermes.mobile.sync.PlayServicesMobilePairedNodeVerifier
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.launch.LaunchRequests
import com.hermes.mobile.notifications.TurnNotifications
import com.hermes.mobile.shortcuts.ShortcutPublisher
import com.hermes.mobile.widget.HermesWidget
import com.hermes.mobile.widget.HermesWidgetReceiver
import com.hermes.mobile.widget.SurfaceSync
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.theme.AppearanceHost
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.sync.PlayServicesWatchSyncGateway
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.mobile.voice.AndroidMobileSpeechInput
import com.hermes.mobile.voice.AndroidMobileSpeechOutput
import com.hermes.mobile.voice.MobileSpeechInput
import com.hermes.mobile.voice.MobileSpeechOutput
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.auth.NativeAuthClient
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.mobileDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes_mobile")
private val Context.appearanceDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes_appearance")

class MobileContainer(private val context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val configStore: MobileConfigRepository by lazy {
        DataStoreMobileConfigRepository(
            context.mobileDataStore,
            onProfileRemoved = { id ->
                nativeCredentials.forget(id, keepHistory = false)
                roomHistory.deleteProfile(id)
            },
        ) { MobileTinkAead.create(context) }
    }

    val appearance: AppearanceRepository by lazy { DataStoreAppearanceRepository(context.appearanceDataStore) }

    /** Null until the first read, so the splash screen can wait for it and the first frame has the right theme. */
    val appearanceSettings: StateFlow<AppearanceSettings?> by lazy {
        appearance.settings.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    private val nativeGrantStore: NativeGrantRepository by lazy {
        DataStoreNativeGrantStore(context.mobileDataStore) { MobileTinkAead.create(context) }
    }

    private val nativeCredentials: NativeCredentials by lazy {
        NativeCredentials(nativeGrantStore, refresherFor = { base -> NativeAuthClient(base, httpClient) })
    }

    val nativeSignIn: NativeSignInManager by lazy {
        NativeSignInManager(
            configStore = configStore,
            store = nativeGrantStore,
            credentials = nativeCredentials,
            authFlowsProbe = OkHttpGatewayAuthFlows(httpClient),
            apiFor = { base -> OkHttpNativeAuthApi(base, httpClient) },
            scope = appScope,
            onSignedIn = { id -> reconnectIfActive(id) },
            onSignedOut = { id -> reconnectIfActive(id) },
            logout = OkHttpGatewayLogout(httpClient),
        )
    }

    val nativeGrantKeepAlive: NativeGrantKeepAlive by lazy {
        NativeGrantKeepAlive(nativeGrantStore, nativeCredentials, WorkManagerKeepAliveScheduler(context))
    }

    /** Schedules the grant keep-alive job while any profile is signed in. Needs no main thread. */
    fun startNativeGrantKeepAlive() {
        nativeGrantKeepAlive.watch(CoroutineScope(appScope.coroutineContext + Dispatchers.Default))
    }

    private suspend fun reconnectIfActive(profileId: String) {
        val settings = configStore.settings.first()
        if (!settings.demoMode && settings.activeProfile?.id == profileId) gateway.reconnectActiveProfile()
    }

    private val httpClient by lazy(DefaultHermesGatewayClient::defaultHttpClient)

    private fun newGatewayClient(): HermesGatewayClient =
        DefaultHermesGatewayClient(
            httpClient = httpClient,
            identity = ClientIdentity(name = "hermes-mobile", version = BuildConfig.VERSION_NAME),
        )

    val gatewayClient: HermesGatewayClient by lazy(::newGatewayClient)

    val history: ChatHistoryRepository get() = roomHistory

    private val roomHistory: RoomChatHistoryRepository by lazy {
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, ChatHistoryDatabase.DATABASE_NAME)
            .addMigrations(*ChatHistoryDatabase.MIGRATIONS)
            .build()
        RoomChatHistoryRepository(database, configStore).also { history ->
            // Reconcile deletions on startup, including a process stopped between DataStore and Room writes.
            // Off the main thread: Room parks one of its shared IO threads until the caller resumes.
            appScope.launch(Dispatchers.IO) { history.purgeDeletedProfiles() }
        }
    }

    val demoClient: HermesGatewayClient by lazy {
        DemoHermesGatewayClient(scope = appScope)
    }

    private val gatewayManager: MobileGatewayManager by lazy {
        MobileGatewayManager(
            configStore = configStore,
            realClient = gatewayClient,
            newRealClient = ::newGatewayClient,
            demoClient = demoClient,
            scope = appScope,
            credentials = nativeCredentials,
            isTurnActive = {
                turnNotifications.activeKey.value != null ||
                    (chatViewModelLazy.isInitialized() && chatViewModelLazy.value.state.value.isTurnActive)
            },
        ).also(::reconnectWhenNetworkReturns)
    }

    val gateway: MobileGateway get() = gatewayManager

    fun setForeground(foreground: Boolean) {
        turnNotifications.setForeground(foreground)
        gatewayManager.setForeground(foreground)
    }

    private fun reconnectWhenNetworkReturns(gateway: MobileGatewayManager) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            // This container and registration live for the lifetime of the app process.
            override fun onAvailable(network: Network) {
                appScope.launch {
                    if (gateway.isDemoMode.value || !gateway.shouldAutoReconnectOnNetwork) return@launch
                    when (val state = gateway.connectionState.value) {
                        ConnectionState.Disconnected, is ConnectionState.Failed -> gateway.ensureConnected()
                        is ConnectionState.Connected -> {
                            if (state.mode == TransportMode.HTTP_SSE) gateway.reconnectActiveProfile()
                        }
                        else -> Unit
                    }
                }
            }
        })
    }

    internal val turnNotifications by lazy { TurnNotifications(context) }

    internal val speechInput: MobileSpeechInput by lazy { AndroidMobileSpeechInput(context) }

    internal val speechOutput: MobileSpeechOutput by lazy { AndroidMobileSpeechOutput(context) }

    private val chatViewModelLazy = lazy {
        ChatViewModel(
            gateway = gateway,
            configStore = configStore,
            history = history,
            notifications = turnNotifications,
            speechInput = speechInput,
            speechOutput = speechOutput,
            watchSync = watchSync,
        )
    }

    // The foreground service and every activity instance operate on the same phone chat.
    internal val chatViewModel: ChatViewModel get() = chatViewModelLazy.value

    val watchSync: WatchSyncGateway by lazy {
        PlayServicesWatchSyncGateway(context)
    }

    val pairedNodeVerifier: MobilePairedNodeVerifier by lazy {
        PlayServicesMobilePairedNodeVerifier(context)
    }

    val handoffCoordinator: MobileHandoffCoordinator by lazy {
        MobileHandoffCoordinator()
    }
    /** Requests from the widget, tile, and shortcuts, handed over inside this process. */
    internal val launchRequests = LaunchRequests()

    private val widgetsPinned = kotlinx.coroutines.flow.MutableStateFlow(false)

    private fun queryPinnedWidgets(): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context) ?: return@runCatching false
        manager.getAppWidgetIds(ComponentName(context, HermesWidgetReceiver::class.java)).isNotEmpty()
    }.getOrDefault(false)

    internal fun refreshWidgetPresence(pinned: Boolean? = null) {
        widgetsPinned.value = pinned ?: queryPinnedWidgets()
    }

    private val surfaceSync by lazy {
        val shortcuts = ShortcutPublisher(context)
        SurfaceSync(
            scope = appScope,
            settings = configStore.settings,
            history = history,
            readToken = configStore::readToken,
            dispatcher = Dispatchers.Default,
            refreshWidget = { HermesWidget().updateAll(context) },
            publishShortcuts = shortcuts::publish,
            widgetsPinned = widgetsPinned,
        )
    }

    fun startSurfaceSync() {
        appScope.launch(Dispatchers.IO) {
            if (!widgetsPinned.value) refreshWidgetPresence()
        }
        surfaceSync.start()
        // The widget draws with the chosen accent, so redraw it when the colors change.
        appearance.settings
            .map { it.colors }
            .distinctUntilChanged()
            .drop(1)
            .onEach { if (widgetsPinned.value) runCatching { HermesWidget().updateAll(context) } }
            .launchIn(appScope)
    }
}

class HermesMobileApp : Application(), NativeSignInHost, NativeGrantKeepAliveHost, Configuration.Provider, AppearanceHost {
    val container: MobileContainer by lazy { MobileContainer(this) }

    override val appearanceSettings: StateFlow<AppearanceSettings?> get() = container.appearanceSettings

    override val nativeSignInManager: NativeSignInManager get() = container.nativeSignIn

    override val nativeGrantKeepAlive: NativeGrantKeepAlive get() = container.nativeGrantKeepAlive

    /** WorkManager initializes on first use with this configuration; the manifest drops its startup initializer. */
    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        // Start reading appearance preferences immediately so MainActivity's splash guard finishes sooner.
        container.appearanceSettings
        container.startSurfaceSync()
        container.startNativeGrantKeepAlive()
    }
}

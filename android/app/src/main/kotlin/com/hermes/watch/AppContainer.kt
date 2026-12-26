package com.hermes.watch

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.hermes.watch.complication.HermesComplicationService
import com.hermes.watch.data.DataStoreQuickPromptsRepository
import com.hermes.watch.data.DataStoreSessionCache
import com.hermes.watch.data.DataStoreSettingsRepository
import com.hermes.watch.data.GatewayConnection
import com.hermes.watch.data.QuickPromptsRepository
import com.hermes.watch.data.SessionCache
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.data.TinkAead
import com.hermes.watch.data.TinkTokenStore
import com.hermes.watch.data.TokenStore
import com.hermes.watch.data.current
import com.hermes.watch.data.fake.FakeHermesGatewayClient
import com.hermes.watch.protocol.transport.ClientIdentity
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.sync.PlayServicesWatchPairedNodeVerifier
import com.hermes.watch.sync.PlayServicesWatchSessionHandoffSender
import com.hermes.watch.sync.WatchPairedNodeVerifier
import com.hermes.watch.sync.WatchSessionHandoffSender
import com.hermes.watch.voice.AndroidMicPermission
import com.hermes.watch.voice.AndroidSpeechInput
import com.hermes.watch.voice.AndroidSpeechOutput
import com.hermes.watch.voice.Earcons
import com.hermes.watch.voice.Haptics
import com.hermes.watch.voice.MicPermission
import com.hermes.watch.voice.SpeechInput
import com.hermes.watch.voice.SpeechOutput
import com.hermes.watch.voice.ToneEarcons
import com.hermes.watch.voice.VibratorHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.hermesDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes")

/** Manual dependency container. One instance lives in [HermesApp]. */
class AppContainer(private val context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val dataStore: DataStore<Preferences> get() = context.hermesDataStore

    val settings: SettingsRepository by lazy { DataStoreSettingsRepository(dataStore) }
    val tokens: TokenStore by lazy { TinkTokenStore(dataStore) { TinkAead.create(context) } }
    val sessionCache: SessionCache by lazy { DataStoreSessionCache(dataStore) }
    val quickPrompts: QuickPromptsRepository by lazy { DataStoreQuickPromptsRepository(dataStore) }

    /**
     * Demo mode is read once per process: switching it in Settings applies after the app restarts.
     * The read is a single small preferences file on first use.
     */
    val gatewayClient: HermesGatewayClient by lazy {
        val demo = runBlocking(Dispatchers.IO) { settings.current().demoMode }
        if (demo) FakeHermesGatewayClient(appScope) else createGatewayClient()
    }

    val connection: GatewayConnection by lazy {
        GatewayConnection(gatewayClient, settings, tokens, appScope) { status ->
            settings.setLinkStatus(status)
            requestComplicationUpdate()
        }
    }

    val speechOutput: SpeechOutput by lazy { AndroidSpeechOutput(context) }
    val earcons: Earcons by lazy { ToneEarcons() }
    val haptics: Haptics by lazy { VibratorHaptics(context) }
    val micPermission: MicPermission by lazy { AndroidMicPermission(context) }
    val launchGuard: LaunchGuard by lazy { LaunchGuard(context) }
    val pairedNodeVerifier: WatchPairedNodeVerifier by lazy { PlayServicesWatchPairedNodeVerifier(context) }
    val handoffSender: WatchSessionHandoffSender by lazy { PlayServicesWatchSessionHandoffSender(context) }

    fun newSpeechInput(): SpeechInput = AndroidSpeechInput(context)

    /**
     * Real transport: WebSocket JSON-RPC first, HTTP/SSE fallback. Runs on its own background
     * scope so socket reads and reconnect backoff never touch the main thread.
     */
    fun createGatewayClient(): HermesGatewayClient = DefaultHermesGatewayClient(
        identity = ClientIdentity(version = BuildConfig.VERSION_NAME),
    )

    private fun requestComplicationUpdate() {
        runCatching {
            ComplicationDataSourceUpdateRequester
                .create(context, ComponentName(context, HermesComplicationService::class.java))
                .requestUpdateAll()
        }
    }
}

class HermesApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Pre-warm DataStore off the main thread before MainActivity accesses gatewayClient.
        container.appScope.launch(Dispatchers.IO) {
            runCatching { container.settings.current() }
        }
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as HermesApp).container

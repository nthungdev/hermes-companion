package com.hermes.mobile

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.hermes.mobile.data.DataStoreMobileConfigRepository
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.MobileTinkAead
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.ChatHistoryRepository
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.sync.PlayServicesWatchSyncGateway
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val Context.mobileDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes_mobile")

class MobileContainer(context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val configStore: MobileConfigRepository by lazy {
        DataStoreMobileConfigRepository(context.mobileDataStore) { MobileTinkAead.create(context) }
    }

    private val httpClient by lazy(DefaultHermesGatewayClient::defaultHttpClient)

    private fun newGatewayClient(): HermesGatewayClient =
        DefaultHermesGatewayClient(
            httpClient = httpClient,
            identity = ClientIdentity(name = "hermes-mobile", version = BuildConfig.VERSION_NAME),
        )

    val gatewayClient: HermesGatewayClient by lazy(::newGatewayClient)

    val history: ChatHistoryRepository by lazy {
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, "chat_history.db").build()
        RoomChatHistoryRepository(database, configStore).also { history ->
            // Reconcile deletions on startup, including a process stopped between DataStore and Room writes.
            appScope.launch {
                configStore.settings.map { it.profiles.map { profile -> profile.id }.toSet() }
                    .distinctUntilChanged().collect { history.purgeDeletedProfiles() }
            }
        }
    }

    val demoClient: HermesGatewayClient by lazy {
        DemoHermesGatewayClient(scope = appScope)
    }

    val gateway: MobileGateway by lazy {
        MobileGatewayManager(
            configStore = configStore,
            realClient = gatewayClient,
            newRealClient = ::newGatewayClient,
            demoClient = demoClient,
            scope = appScope,
        )
    }

    val watchSync: WatchSyncGateway by lazy {
        PlayServicesWatchSyncGateway(context)
    }
}

class HermesMobileApp : Application() {
    val container: MobileContainer by lazy { MobileContainer(this) }
}

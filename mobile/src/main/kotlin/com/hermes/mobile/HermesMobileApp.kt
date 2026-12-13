package com.hermes.mobile

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.hermes.mobile.data.DataStoreMobileConfigRepository
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.MobileTinkAead
import com.hermes.mobile.sync.MobileHandoffCoordinator
import com.hermes.mobile.sync.MobilePairedNodeVerifier
import com.hermes.mobile.sync.PlayServicesMobilePairedNodeVerifier
import com.hermes.mobile.sync.PlayServicesWatchSyncGateway
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.transport.ClientIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private val Context.mobileDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes_mobile")

class MobileContainer(context: Context) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val configStore: MobileConfigRepository by lazy {
        DataStoreMobileConfigRepository(context.mobileDataStore) { MobileTinkAead.create(context) }
    }

    val gatewayClient: HermesGatewayClient by lazy {
        DefaultHermesGatewayClient(
            identity = ClientIdentity(name = "hermes-mobile", version = BuildConfig.VERSION_NAME),
        )
    }

    val demoClient: HermesGatewayClient by lazy {
        DemoHermesGatewayClient(scope = appScope)
    }

    val gateway: MobileGateway by lazy {
        MobileGatewayManager(
            configStore = configStore,
            realClient = gatewayClient,
            demoClient = demoClient,
            scope = appScope,
        )
    }

    val watchSync: WatchSyncGateway by lazy {
        PlayServicesWatchSyncGateway(context)
    }

    val pairedNodeVerifier: MobilePairedNodeVerifier by lazy {
        PlayServicesMobilePairedNodeVerifier(context)
    }

    val handoffCoordinator: MobileHandoffCoordinator by lazy {
        MobileHandoffCoordinator()
    }
}

class HermesMobileApp : Application() {
    val container: MobileContainer by lazy { MobileContainer(this) }
}

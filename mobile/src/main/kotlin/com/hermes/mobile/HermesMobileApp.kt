package com.hermes.mobile

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import com.hermes.mobile.data.DataStoreMobileConfigRepository
import com.hermes.mobile.data.MobileConfigRepository
import com.hermes.mobile.data.MobileTinkAead
import com.hermes.mobile.sync.PlayServicesWatchSyncGateway
import com.hermes.mobile.sync.WatchSyncGateway
import com.hermes.watch.protocol.DefaultHermesGatewayClient
import com.hermes.watch.protocol.HermesGatewayClient
import com.hermes.watch.protocol.transport.ClientIdentity

private val Context.mobileDataStore: DataStore<Preferences> by preferencesDataStore(name = "hermes_mobile")

class MobileContainer(context: Context) {
    val configStore: MobileConfigRepository by lazy {
        DataStoreMobileConfigRepository(context.mobileDataStore) { MobileTinkAead.create(context) }
    }

    val gatewayClient: HermesGatewayClient by lazy {
        DefaultHermesGatewayClient(
            identity = ClientIdentity(name = "hermes-mobile", version = BuildConfig.VERSION_NAME),
        )
    }

    val watchSync: WatchSyncGateway by lazy {
        PlayServicesWatchSyncGateway(context)
    }
}

class HermesMobileApp : Application() {
    val container: MobileContainer by lazy { MobileContainer(this) }
}

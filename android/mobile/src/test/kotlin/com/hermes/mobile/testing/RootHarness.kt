package com.hermes.mobile.testing

import android.graphics.Bitmap
import com.hermes.mobile.data.DemoHermesGatewayClient
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.InMemoryAppearanceRepository
import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.ui.CompanionViewModel
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.watch.protocol.HermesGatewayClient
import kotlinx.coroutines.CoroutineScope
import java.io.File

/** The view models behind [com.hermes.mobile.ui.HermesMobileRoot], wired to fakes and the demo gateway. */
class RootHarness(
    scope: CoroutineScope,
    initialDemoMode: Boolean = true,
    profiles: List<GatewayProfile>? = null,
    private val realClient: HermesGatewayClient = FakeRawGatewayClient(),
) {
    val configStore = FakeMobileConfigStore(initialDemoMode = initialDemoMode, initialProfiles = profiles)
    val gateway = MobileGatewayManager(
        configStore = configStore,
        realClient = realClient,
        demoClient = DemoHermesGatewayClient(scope = scope, stepDelayMs = 15L),
        scope = scope,
    )
    val appearance = InMemoryAppearanceRepository()
    val companion = CompanionViewModel(
        configStore = configStore,
        gatewayClient = realClient,
        watchSync = FakeWatchSync(),
        gateway = gateway,
        appearanceStore = appearance,
    )
    val chat = ChatViewModel(gateway = gateway, configStore = configStore)
    val sessions = SessionsViewModel(
        gateway = gateway,
        projectOperations = gateway,
    )
}

/** Saves a screenshot under `mobile/build/outputs/<folder>` for review in the PR. */
fun saveScreenshot(folder: String, name: String, bitmap: Bitmap) {
    val dir = listOf(File("build"), File("mobile/build")).first { it.isDirectory }.resolve("outputs/$folder")
    dir.mkdirs()
    dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

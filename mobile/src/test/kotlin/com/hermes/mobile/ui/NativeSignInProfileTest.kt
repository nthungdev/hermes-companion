package com.hermes.mobile.ui

import com.hermes.mobile.ui.settings.SettingsScreen
import com.hermes.mobile.ui.theme.HermesTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.auth.GatewayAuthFlows
import com.hermes.mobile.auth.NativeAuthController
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeRawGatewayClient
import com.hermes.mobile.testing.FakeWatchSync
import com.hermes.watch.protocol.auth.CredentialSource
import com.hermes.watch.protocol.auth.StaticToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage

private class FakeNativeAuthController(
    var flows: Set<String> = setOf("password", GatewayAuthFlows.NATIVE_PKCE),
) : NativeAuthController {
    override val statuses = MutableStateFlow<Map<String, NativeSignInStatus>>(emptyMap())
    val probed = mutableListOf<String>()
    val signedOut = mutableListOf<String>()
    val grant: CredentialSource = StaticToken("fake-native-access")

    override suspend fun authFlows(baseUrl: String): Set<String> {
        probed += baseUrl
        return flows
    }

    override suspend fun credentialsFor(profileId: String?, gatewayUrl: String): CredentialSource? =
        grant.takeIf { statuses.value[profileId] == NativeSignInStatus.SignedIn }

    override suspend fun signOut(profileId: String) {
        signedOut += profileId
        statuses.value = statuses.value - profileId
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class NativeSignInProfileTest {
    @get:Rule
    val rule = createComposeRule()

    private val profile = GatewayProfile("p1", "Home", "https://gw.example")

    private fun withViewModel(
        controller: FakeNativeAuthController,
        gatewayClient: FakeRawGatewayClient = FakeRawGatewayClient(),
        block: suspend kotlinx.coroutines.test.TestScope.(CompanionViewModel) -> Unit,
    ) {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val vm = CompanionViewModel(
                    configStore = FakeMobileConfigStore(initialProfiles = listOf(profile)),
                    gatewayClient = gatewayClient,
                    watchSync = FakeWatchSync(),
                    nativeAuth = controller,
                )
                advanceUntilIdle()
                block(vm)
                vm.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun offeredWhenStatusListsNativePkce() = withViewModel(FakeNativeAuthController()) { vm ->
        assertTrue(vm.state.value.nativeSignInAvailable)
        assertTrue(vm.state.value.showNativeSignIn)
        assertEquals(NativeSignInStatus.SignedOut, vm.state.value.nativeSignIn)
    }

    @Test
    fun hiddenWhenGatewayDoesNotOfferIt() {
        val controller = FakeNativeAuthController(flows = setOf("password"))
        withViewModel(controller) { vm ->
            assertEquals(listOf("https://gw.example"), controller.probed)
            assertFalse(vm.state.value.showNativeSignIn)
        }
    }

    @Test
    fun failedProbeIsRetriedOnSave() {
        val controller = FakeNativeAuthController(flows = emptySet())
        withViewModel(controller) { vm ->
            assertFalse(vm.state.value.nativeSignInAvailable)

            controller.flows = setOf(GatewayAuthFlows.NATIVE_PKCE)
            vm.saveProfileOnly()
            advanceUntilIdle()

            assertTrue(vm.state.value.nativeSignInAvailable)
            assertEquals(2, controller.probed.size)
        }
    }

    @Test
    fun followsStoreStatusAndSignsOut() {
        val controller = FakeNativeAuthController(flows = emptySet())
        withViewModel(controller) { vm ->
            controller.statuses.value = mapOf("p1" to NativeSignInStatus.SignedIn)
            advanceUntilIdle()
            assertEquals(NativeSignInStatus.SignedIn, vm.state.value.nativeSignIn)
            assertTrue("a signed-in profile keeps the block even if the probe fails", vm.state.value.showNativeSignIn)

            controller.statuses.value = mapOf("p1" to NativeSignInStatus.SignInRequired)
            advanceUntilIdle()
            assertEquals(NativeSignInStatus.SignInRequired, vm.state.value.nativeSignIn)

            controller.statuses.value = mapOf("p1" to NativeSignInStatus.SignedIn)
            advanceUntilIdle()
            vm.signOutOfHermes()
            advanceUntilIdle()
            assertEquals(listOf("p1"), controller.signedOut)
            assertEquals(NativeSignInStatus.SignedOut, vm.state.value.nativeSignIn)
        }
    }

    @Test
    fun signInSavesTheProfileThenLaunches() = withViewModel(FakeNativeAuthController()) { vm ->
        val launched = mutableListOf<String>()
        vm.signInWithHermes { launched += it }
        advanceUntilIdle()
        assertEquals(listOf("p1"), launched)
    }

    @Test
    fun testConnectionUsesTheGrant() {
        val controller = FakeNativeAuthController()
        val client = FakeRawGatewayClient()
        withViewModel(controller, client) { vm ->
            controller.statuses.value = mapOf("p1" to NativeSignInStatus.SignedIn)
            advanceUntilIdle()
            vm.testConnection()
            advanceUntilIdle()
            assertSame(controller.grant, client.lastHealthConfig!!.credentials)
        }
    }

    private fun render(state: CompanionUiState, onSignIn: () -> Unit = {}, onSignOut: () -> Unit = {}) {
        rule.setContent {
            HermesTheme {
                SettingsScreen(
                    state = state,
                    onProfileNameChange = {}, onUrlChange = {}, onTokenChange = {}, onModelChange = {},
                    onTicketEndpointChange = {}, onSelectProfile = {}, onNewProfile = {}, onSaveProfile = {},
                    onDeleteProfile = {}, onDemoModeChange = {}, onLoadModels = {}, onNewQuickPromptChange = {},
                    onAddQuickPrompt = {}, onRemoveQuickPrompt = {}, onResetQuickPrompts = {}, onSyncQuickPrompts = {},
                    onOpenQrScanner = {}, onTestConnection = {}, onRefreshWatches = {}, onSyncToWatch = {},
                    onSignInWithHermes = onSignIn,
                    onSignOutOfHermes = onSignOut,
                )
            }
        }
    }

    private val base = CompanionUiState(profiles = listOf(profile), editingProfileId = "p1", url = profile.gatewayUrl)

    @Test
    fun signedOutShowsSignInButtonAndKeepsTheApiKeyField() {
        var clicks = 0
        render(base.copy(nativeSignInAvailable = true), onSignIn = { clicks++ })

        rule.onNodeWithTag("native-sign-in").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Sign in with Hermes").performClick()
        rule.onNodeWithText("API key (optional)").assertIsDisplayed()
        assertEquals(1, clicks)
    }

    @Test
    fun signedInShowsSignOut() {
        var clicks = 0
        render(base.copy(nativeSignIn = NativeSignInStatus.SignedIn), onSignOut = { clicks++ })

        rule.onNodeWithText("Signed in with Hermes").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Sign out").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun signInRequiredAsksToSignInAgain() {
        var clicks = 0
        render(base.copy(nativeSignIn = NativeSignInStatus.SignInRequired, nativeSignInAvailable = true), onSignIn = { clicks++ })

        rule.onNodeWithTag("native-sign-in").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Session ended").assertIsDisplayed()
        rule.onNodeWithText("Sign in again").performClick()
        assertEquals(1, clicks)
    }

    /** Saves the Session ended card as rule B leaves it, under build/outputs/session-ended-screenshots. */
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun sessionEndedCardScreenshot() {
        val example = GatewayProfile("p1", "Home", "https://hermes.example.com")
        render(
            CompanionUiState(
                profiles = listOf(example),
                editingProfileId = "p1",
                url = example.gatewayUrl,
                nativeSignIn = NativeSignInStatus.SignInRequired,
                nativeSignInAvailable = true,
            ),
        )

        val card = rule.onNodeWithTag("native-sign-in").performScrollTo()
        card.assertIsDisplayed()
        rule.onNodeWithText("Session ended").assertIsDisplayed()
        com.hermes.mobile.testing.saveScreenshot(
            "session-ended-screenshots",
            "session-ended-card",
            card.captureToImage().asAndroidBitmap(),
        )
    }

    @Test
    fun notOfferedShowsOnlyTheTokenForm() {
        render(base)

        assertTrue(rule.onAllNodesWithTagCount("native-sign-in") == 0)
        rule.onNodeWithText("API Token").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}

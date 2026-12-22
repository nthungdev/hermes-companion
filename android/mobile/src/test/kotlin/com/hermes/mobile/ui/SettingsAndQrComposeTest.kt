package com.hermes.mobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.data.DevicePreferences
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.sync.WatchNode
import com.hermes.mobile.sync.WatchSyncOutcome
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.qr.QrScannerScreen
import com.hermes.mobile.ui.settings.AppearanceScreen
import com.hermes.mobile.ui.settings.SettingsScreen
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class SettingsAndQrComposeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun qrConfirmationIdentifiesHostHidesTokenAndSupportsCancelAndConfirm() {
        val imported = mutableListOf<String>()
        val raw = "hermes-watch://configure?url=https%3A%2F%2Fstudio.example.com&token=secret_should_never_render&model=hermes-default"
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                QrScannerScreen(
                    errorMessage = null,
                    onImportRawLink = {
                        imported += it
                        true
                    },
                    onBack = {},
                    requestPermissionOnLaunch = false,
                )
            }
        }

        rule.onNodeWithTag("qr-manual-link-input").performScrollTo().performTextInput(raw)
        rule.onNodeWithTag("qr-review-link").performScrollTo().performClick()

        rule.onNodeWithTag("qr-confirmation-card").assertIsDisplayed()
        rule.onNodeWithTag("qr-confirm-host").assertIsDisplayed()
        rule.onNodeWithText("studio.example.com").assertIsDisplayed()
        rule.onNodeWithText("Gateway token · Hidden").assertIsDisplayed()
        assertTrue(
            rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("secret_should_never_render"))))
                .fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(imported.isEmpty())

        // Cancel returns to input without saving/connecting.
        rule.onNodeWithTag("qr-confirm-cancel").performScrollTo().performClick()
        assertTrue(imported.isEmpty())
        rule.onNodeWithTag("qr-manual-link-input").performScrollTo().assertIsDisplayed()

        // Confirm invokes callback with exact raw URI.
        rule.onNodeWithTag("qr-review-link").performScrollTo().performClick()
        rule.onNodeWithTag("qr-confirm-save").performScrollTo().performClick()
        assertEquals(listOf(raw), imported)
    }

    @Test
    fun qrConfirmationFlagsLocalHttpAndRejectsInvalidLinks() {
        val imported = mutableListOf<String>()
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.LIGHT)) {
                QrScannerScreen(
                    errorMessage = null,
                    onImportRawLink = {
                        imported += it
                        true
                    },
                    onBack = {},
                    requestPermissionOnLaunch = false,
                )
            }
        }

        rule.onNodeWithTag("qr-manual-link-input").performScrollTo().performTextInput("https://not-a-qr.example.com")
        rule.onNodeWithTag("qr-review-link").performScrollTo().performClick()
        rule.onNodeWithTag("qr-error-banner").assertIsDisplayed()
        assertTrue(imported.isEmpty())

        rule.onNodeWithTag("qr-manual-link-input").performScrollTo().performTextClearance()
        rule.onNodeWithTag("qr-manual-link-input")
            .performTextInput("hermes-watch://configure?url=http%3A%2F%2F192.168.1.50%3A8643")
        rule.onNodeWithTag("qr-review-link").performScrollTo().performClick()
        rule.onNodeWithTag("qr-confirm-host").assertIsDisplayed()
        rule.onNodeWithText("LOCAL HTTP").assertIsDisplayed()
        rule.onNodeWithText("No token included").assertIsDisplayed()
        assertTrue(imported.isEmpty())
    }

    @Test
    fun settingsSeparatesCredentialsAgentOptionsAndDevicePreferencesAndWatchSelection() {
        val selectedWatches = mutableListOf<String>()
        var artworkChoice = BriefArtwork.SUNRISE
        var alertsEnabled = true
        var reduceMotion = false
        val home = GatewayProfile("p1", "Home", "https://home.example.com")
        val studio = GatewayProfile("p2", "Studio", "https://studio.example.com")

        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                SettingsScreen(
                    state = CompanionUiState(
                        profiles = listOf(home, studio),
                        activeProfileId = "p1",
                        editingProfileId = "p2",
                        profileName = "Studio",
                        url = studio.gatewayUrl,
                        hasSavedToken = true,
                        watches = listOf(
                            WatchNode("w-1", "Pixel Watch A", isNearby = true),
                            WatchNode("w-2", "Pixel Watch B", isNearby = false),
                        ),
                        selectedWatchId = "w-2",
                        devicePreferences = DevicePreferences(artworkChoice, reduceMotion, alertsEnabled),
                        syncStatus = "Watch rejected configuration",
                        syncOutcome = WatchSyncOutcome.Rejected("Watch rejected configuration"),
                    ),
                    onProfileNameChange = {}, onUrlChange = {}, onTokenChange = {}, onModelChange = {},
                    onTicketEndpointChange = {}, onSelectProfile = {}, onNewProfile = {}, onSaveProfile = {},
                    onDeleteProfile = {}, onDemoModeChange = {}, onLoadModels = {}, onNewQuickPromptChange = {},
                    onAddQuickPrompt = {}, onRemoveQuickPrompt = {}, onResetQuickPrompts = {}, onSyncQuickPrompts = {},
                    onOpenQrScanner = {}, onTestConnection = {}, onRefreshWatches = {}, onSyncToWatch = {},
                    onSelectWatch = { selectedWatches += it },
                    onBriefArtworkChange = { artworkChoice = it },
                    onInAppAlertsEnabledChange = { alertsEnabled = it },
                    onReduceMotionChange = { reduceMotion = it },
                )
            }
        }

        rule.onNodeWithTag("profile-auth-summary").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Model & ticket settings").performScrollTo().performClick()
        rule.onNodeWithTag("agent-options-panel").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("SUPPORTED AGENT OPTIONS").performScrollTo().assertIsDisplayed()

        rule.onNodeWithTag("watch-picker").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("watch-node-w-2").assertIsSelected()
        rule.onNodeWithTag("watch-node-w-1").performClick()
        assertEquals(listOf("w-1"), selectedWatches)
        rule.onNodeWithTag("watch-sync-status").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("REJECTED").assertIsDisplayed()

        rule.onNodeWithTag("device-preferences-section").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings-artwork-moonlight").performScrollTo().performClick()
        rule.onNodeWithTag("settings-in-app-alerts").performScrollTo().performClick()
        rule.onNodeWithTag("settings-reduce-motion").performScrollTo().performClick()
        assertEquals(BriefArtwork.MOONLIGHT, artworkChoice)
        assertFalse(alertsEnabled)
        assertTrue(reduceMotion)
    }

    @Test
    fun settingsShowsEmptyWatchAndBlocksNativeGrantSyncAndExpiredRecovery() {
        var signInClicks = 0
        var signOutClicks = 0
        val home = GatewayProfile("p1", "Home", "https://home.example.com")
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                SettingsScreen(
                    state = CompanionUiState(
                        profiles = listOf(home),
                        activeProfileId = "p1",
                        editingProfileId = "p1",
                        profileName = "Home",
                        url = home.gatewayUrl,
                        nativeSignInAvailable = true,
                        nativeSignIn = NativeSignInStatus.SignInRequired,
                        watches = emptyList(),
                        loadingWatches = false,
                    ),
                    onProfileNameChange = {}, onUrlChange = {}, onTokenChange = {}, onModelChange = {},
                    onTicketEndpointChange = {}, onSelectProfile = {}, onNewProfile = {}, onSaveProfile = {},
                    onDeleteProfile = {}, onDemoModeChange = {}, onLoadModels = {}, onNewQuickPromptChange = {},
                    onAddQuickPrompt = {}, onRemoveQuickPrompt = {}, onResetQuickPrompts = {}, onSyncQuickPrompts = {},
                    onOpenQrScanner = {}, onTestConnection = {}, onRefreshWatches = {}, onSyncToWatch = {},
                    onSignInWithHermes = { signInClicks++ },
                    onSignOutOfHermes = { signOutClicks++ },
                )
            }
        }

        rule.onNodeWithTag("native-sign-in").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Session ended").assertIsDisplayed()
        rule.onNodeWithText("Sign in again").performClick()
        rule.onNodeWithText("Sign out").performClick()
        assertEquals(1, signInClicks)
        assertEquals(1, signOutClicks)

        rule.onNodeWithTag("watch-empty-banner").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("watch-native-grant-warning").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("sync-to-watch-button").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun settingsRendersCleanlyWithScaledTextAndReducedMotionAndAccessibilitySemantics() {
        val home = GatewayProfile("p1", "Home", "https://home.example.com")
        rule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                HermesTheme(AppearanceSettings(mode = ThemeMode.LIGHT)) {
                    SettingsScreen(
                        state = CompanionUiState(
                            profiles = listOf(home),
                            activeProfileId = "p1",
                            editingProfileId = "p1",
                            profileName = "Home",
                            url = home.gatewayUrl,
                            watches = listOf(WatchNode("w-1", "Pixel Watch", isNearby = true)),
                            selectedWatchId = "w-1",
                            loadingWatches = true,
                            devicePreferences = DevicePreferences(reduceMotion = true),
                        ),
                        onProfileNameChange = {}, onUrlChange = {}, onTokenChange = {}, onModelChange = {},
                        onTicketEndpointChange = {}, onSelectProfile = {}, onNewProfile = {}, onSaveProfile = {},
                        onDeleteProfile = {}, onDemoModeChange = {}, onLoadModels = {}, onNewQuickPromptChange = {},
                        onAddQuickPrompt = {}, onRemoveQuickPrompt = {}, onResetQuickPrompts = {}, onSyncQuickPrompts = {},
                        onOpenQrScanner = {}, onTestConnection = {}, onRefreshWatches = {}, onSyncToWatch = {},
                        onBriefArtworkChange = {},
                        onInAppAlertsEnabledChange = {},
                        onReduceMotionChange = {},
                        reduceMotion = true,
                    )
                }
            }
        }

        rule.onNodeWithText("Profiles").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Watch").performScrollTo().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Checking connected watches...").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings-reduce-motion").performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))
        rule.onNodeWithTag("settings-in-app-alerts").performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))
    }

    @Test
    fun appearanceScreenShowsLocalPreferencesOnlyWhenWired() {
        var artwork = BriefArtwork.SUNRISE
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                AppearanceScreen(
                    settings = AppearanceSettings(mode = ThemeMode.DARK),
                    onModeChange = {},
                    onColorsChange = {},
                    onPureBlackChange = {},
                    onChatTextSizeChange = {},
                    onBack = {},
                    devicePreferences = DevicePreferences(briefArtwork = artwork),
                    onBriefArtworkChange = { artwork = it },
                )
            }
        }
        rule.onNodeWithTag("appearance-artwork-none").performScrollTo().performClick()
        assertEquals(BriefArtwork.NONE, artwork)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun captureOma187Screenshots() {
        val home = GatewayProfile("p1", "Home", "https://home.example.com")
        val studio = GatewayProfile("p2", "Studio", "https://studio.example.com")
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                SettingsScreen(
                    state = CompanionUiState(
                        profiles = listOf(home, studio),
                        activeProfileId = "p1",
                        editingProfileId = "p2",
                        profileName = "Studio",
                        url = studio.gatewayUrl,
                        hasSavedToken = true,
                        watches = listOf(
                            WatchNode("w-1", "Pixel Watch A", isNearby = true),
                            WatchNode("w-2", "Pixel Watch B", isNearby = false),
                        ),
                        selectedWatchId = "w-1",
                        devicePreferences = DevicePreferences(
                            briefArtwork = BriefArtwork.SUNRISE,
                            reduceMotion = false,
                            inAppAlertsEnabled = true,
                        ),
                        syncStatus = "Saved on watch (studio.example.com)",
                        syncOutcome = WatchSyncOutcome.Accepted("Saved on watch (studio.example.com)"),
                    ),
                    onProfileNameChange = {}, onUrlChange = {}, onTokenChange = {}, onModelChange = {},
                    onTicketEndpointChange = {}, onSelectProfile = {}, onNewProfile = {}, onSaveProfile = {},
                    onDeleteProfile = {}, onDemoModeChange = {}, onLoadModels = {}, onNewQuickPromptChange = {},
                    onAddQuickPrompt = {}, onRemoveQuickPrompt = {}, onResetQuickPrompts = {}, onSyncQuickPrompts = {},
                    onOpenQrScanner = {}, onTestConnection = {}, onRefreshWatches = {}, onSyncToWatch = {},
                    onSelectWatch = {},
                    onBriefArtworkChange = {},
                    onInAppAlertsEnabledChange = {},
                    onReduceMotionChange = {},
                )
            }
        }
        rule.waitForIdle()
        saveScreenshot(
            "oma187-screenshots",
            "settings-dark-gateways",
            rule.onNodeWithTag("settings-screen").captureToImage().asAndroidBitmap(),
        )
        rule.onNodeWithTag("watch-sync-status").performScrollTo()
        rule.waitForIdle()
        saveScreenshot(
            "oma187-screenshots",
            "settings-dark-watch-sync",
            rule.onNodeWithTag("settings-screen").captureToImage().asAndroidBitmap(),
        )
        rule.onNodeWithTag("device-preferences-section").performScrollTo()
        rule.waitForIdle()
        saveScreenshot(
            "oma187-screenshots",
            "settings-dark-preferences",
            rule.onNodeWithTag("settings-screen").captureToImage().asAndroidBitmap(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun captureQrConfirmationScreenshot() {
        val raw = "hermes-watch://configure?url=https%3A%2F%2Fstudio.example.com&token=tok_hidden&model=hermes-default"
        rule.setContent {
            HermesTheme(AppearanceSettings(mode = ThemeMode.DARK)) {
                QrScannerScreen(
                    errorMessage = null,
                    onImportRawLink = { true },
                    onBack = {},
                    requestPermissionOnLaunch = false,
                )
            }
        }
        rule.onNodeWithTag("qr-manual-link-input").performScrollTo().performTextInput(raw)
        rule.onNodeWithTag("qr-review-link").performScrollTo().performClick()
        rule.waitForIdle()
        saveScreenshot(
            "oma187-screenshots",
            "qr-confirm-host-dark",
            rule.onNodeWithTag("qr-scanner-screen").captureToImage().asAndroidBitmap(),
        )
    }
}

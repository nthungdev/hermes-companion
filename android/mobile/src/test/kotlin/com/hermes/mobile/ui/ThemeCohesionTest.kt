package com.hermes.mobile.ui

import android.graphics.Bitmap
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.window.core.layout.WindowSizeClass
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.testing.RootHarness
import com.hermes.mobile.testing.saveScreenshot
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The chrome and history draw from `MaterialTheme.colorScheme` while Chat and Tasks draw from
 * `HermesTheme.roles`. These tests render both side by side with demo data and check the drawn pixels come
 * from one palette. Screenshots go to `mobile/build/outputs/theme-cohesion`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeCohesionTest {
    @get:Rule
    val rule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
    }

    private fun launch(settings: AppearanceSettings, widthDp: Int, heightDp: Int): RootHarness {
        val harness = RootHarness(
            scope,
            initialDemoMode = true,
            profiles = listOf(GatewayProfile(id = "studio", name = "Studio", gatewayUrl = "https://studio.example.com")),
        )
        rule.setContent {
            HermesTheme(settings = settings) {
                HermesMobileRoot(
                    companionViewModel = harness.companion,
                    chatViewModel = harness.chat,
                    sessionsViewModel = harness.sessions,
                    appearance = harness.appearance,
                    incomingConfigureUri = null,
                    onIncomingConfigureHandled = {},
                    notificationChat = null,
                    onNotificationChatHandled = {},
                    onFirstSend = {},
                    windowAdaptiveInfo = WindowAdaptiveInfo(
                        windowSizeClass = WindowSizeClass.compute(widthDp.toFloat(), heightDp.toFloat()),
                        windowPosture = Posture(),
                    ),
                )
            }
        }
        settle()
        rule.onNodeWithText("Check homelab").performClick()
        val deadline = System.currentTimeMillis() + 5_000L
        while (harness.chat.activity.state.value.actionableCount != 1 && System.currentTimeMillis() < deadline) {
            settle()
            Thread.sleep(20)
        }
        assertEquals("demo approval is pending", 1, harness.chat.activity.state.value.actionableCount)
        settle()
        return harness
    }

    private fun capture(name: String): Bitmap =
        rule.onRoot().captureToImage().asAndroidBitmap().also { saveScreenshot("theme-cohesion", name, it) }

    /** Share of the pixels in columns [from, to) that are exactly [argb]. */
    private fun Bitmap.share(argb: Int, from: Int, to: Int): Double {
        var hits = 0
        var total = 0
        for (y in 0 until height step 4) {
            for (x in from until to step 4) {
                total++
                if (getPixel(x, y) == argb) hits++
            }
        }
        return hits.toDouble() / total
    }

    private fun unfolded(name: String, settings: AppearanceSettings, roles: HermesRoles) {
        launch(settings, 851, 882)
        val chat = capture("$name-unfolded-chat")
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        val tasks = capture("$name-unfolded-tasks")

        val split = (rule.onNodeWithTag("pane-list").fetchSemanticsNode().boundsInRoot.right).toInt()
        listOf("chat" to chat, "tasks" to tasks).forEach { (screen, bitmap) ->
            val sidebar = bitmap.share(roles.sidebar.toArgb(), 0, split)
            val content = bitmap.share(roles.background.toArgb(), split, bitmap.width)
            assertTrue("$name $screen: roles.sidebar covers only $sidebar of the sidebar", sidebar > 0.4)
            assertTrue("$name $screen: roles.background covers only $content of the content pane", content > 0.4)
        }
    }

    private fun cover(name: String, settings: AppearanceSettings, roles: HermesRoles) {
        launch(settings, 390, 844)
        val chat = capture("$name-cover-chat")
        rule.onNodeWithTag("nav-tasks").performClick()
        settle()
        capture("$name-cover-tasks")
        rule.onNodeWithContentDescription("Open history").performClick()
        settle()
        val history = capture("$name-cover-history")
        // Cards and the composer cover most of the cover chat; the navigation bar above it is chrome.
        assertTrue("$name chat ground", chat.share(roles.background.toArgb(), 0, chat.width) > 0.2)
        assertTrue("$name chrome ground", chat.share(roles.sidebar.toArgb(), 0, chat.width) > 0.02)
        assertTrue("$name history ground", history.share(roles.sidebar.toArgb(), 0, history.width) > 0.3)
    }

    private val light = AppearanceSettings(mode = ThemeMode.LIGHT)
    private val midnight = AppearanceSettings(mode = ThemeMode.DARK)
    private val pureBlack = AppearanceSettings(mode = ThemeMode.DARK, pureBlack = true)

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedLightSharesOnePalette() = unfolded("light", light, HermesRoles.Light)

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedMidnightSharesOnePalette() = unfolded("midnight", midnight, HermesRoles.Midnight)

    @Test
    @Config(sdk = [35], qualifiers = "w851dp-h882dp-xhdpi")
    fun unfoldedPureBlackSharesOnePalette() = unfolded("pure-black", pureBlack, HermesRoles.PureBlack)

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun coverLightSharesOnePalette() = cover("light", light, HermesRoles.Light)

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun coverMidnightSharesOnePalette() = cover("midnight", midnight, HermesRoles.Midnight)

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun coverPureBlackSharesOnePalette() = cover("pure-black", pureBlack, HermesRoles.PureBlack)
}

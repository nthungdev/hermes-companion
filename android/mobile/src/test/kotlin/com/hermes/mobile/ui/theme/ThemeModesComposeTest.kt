package com.hermes.mobile.ui.theme

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hermes.mobile.R
import com.hermes.mobile.data.InMemoryAppearanceRepository
import com.hermes.mobile.ui.chat.RichMessageBubble
import com.hermes.mobile.ui.settings.AppearanceScreen
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * One Compose test and one screenshot per mode: System light, System dark, Light, Dark and pure black.
 * Screenshots go to `mobile/build/outputs/theme-screenshots` for review; the test asserts the drawn ground.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-xhdpi")
class ThemeModesComposeTest {
    @get:Rule
    val rule = createComposeRule()

    private val transcript = "The backup finished at 02:14."

    @Composable
    private fun Sample(settings: AppearanceSettings) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                AppearanceScreen(
                    settings = settings,
                    onModeChange = {},
                    onColorsChange = {},
                    onPureBlackChange = {},
                    onChatTextSizeChange = {},
                    onBack = {},
                    dynamicColorAvailable = false,
                )
            }
        }
    }

    private fun renderAndCapture(name: String, settings: AppearanceSettings, systemNight: Boolean, expected: Color) {
        RuntimeEnvironment.setQualifiers(if (systemNight) "+night" else "+notnight")
        rule.setContent { HermesTheme(settings = settings) { Sample(settings) } }
        rule.waitForIdle()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        save(name, bitmap)
        assertEquals("$name ground", expected.toArgb(), bitmap.getPixel(4, bitmap.height / 2))
    }

    private fun save(name: String, bitmap: Bitmap) {
        val dir = listOf(File("build"), File("mobile/build")).first { it.isDirectory }.resolve("outputs/theme-screenshots")
        dir.mkdirs()
        dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun systemLight() = renderAndCapture("system-light", AppearanceSettings(), systemNight = false, HermesRoles.Light.background)

    @Test
    fun systemDark() = renderAndCapture("system-dark", AppearanceSettings(), systemNight = true, HermesRoles.Midnight.background)

    @Test
    fun lightOverridesDarkSystem() =
        renderAndCapture("light", AppearanceSettings(mode = ThemeMode.LIGHT), systemNight = true, HermesRoles.Light.background)

    @Test
    fun darkOverridesLightSystem() =
        renderAndCapture("dark", AppearanceSettings(mode = ThemeMode.DARK), systemNight = false, HermesRoles.Midnight.background)

    @Test
    fun pureBlack() = renderAndCapture(
        "dark-pure-black",
        AppearanceSettings(mode = ThemeMode.DARK, pureBlack = true),
        systemNight = false,
        HermesPalette.Black,
    )

    /** The launch window and widget preview are drawn from XML before Compose runs, so they copy the roles. */
    @Test
    fun xmlColorsMatchTheHermesRoles() {
        listOf("notnight" to HermesRoles.Light, "night" to HermesRoles.Midnight).forEach { (qualifier, roles) ->
            RuntimeEnvironment.setQualifiers("+$qualifier")
            val context = RuntimeEnvironment.getApplication()
            val scheme = hermesColorScheme(AccentPreset.HERMES, dark = roles.dark)
            assertEquals("$qualifier window", roles.background.toArgb(), context.getColor(R.color.hermes_window_background))
            assertEquals("$qualifier preview title", scheme.primary.toArgb(), context.getColor(R.color.widget_preview_title))
            assertEquals("$qualifier preview text", scheme.onSurface.toArgb(), context.getColor(R.color.widget_preview_text))
        }
    }

    @Test
    fun followsSystemModeChangeWithoutRestart() {
        var night by mutableStateOf(false)
        var ground = Color.Unspecified
        rule.setContent {
            val base = LocalConfiguration.current
            val configuration = Configuration(base).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                HermesTheme { ground = MaterialTheme.colorScheme.background }
            }
        }
        rule.waitForIdle()
        assertEquals(HermesRoles.Light.background, ground)
        night = true
        rule.waitForIdle()
        assertEquals(HermesRoles.Midnight.background, ground)
        night = false
        rule.waitForIdle()
        assertEquals(HermesRoles.Light.background, ground)
    }

    @Test
    fun themeExposesTheSettingsItWasBuiltFrom() {
        val settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.ROSE), chatTextSize = ChatTextSize.LARGE)
        var seen: AppearanceSettings? = null
        rule.setContent { HermesTheme(settings = settings) { seen = LocalAppearanceSettings.current } }
        rule.waitForIdle()
        assertEquals(settings, seen)
    }

    @Test
    fun chatTextSizeChangesTheTranscriptImmediately() {
        val repository = InMemoryAppearanceRepository()
        rule.setContent {
            val settings by repository.settings.collectAsState(AppearanceSettings())
            val scope = rememberCoroutineScope()
            HermesTheme(settings = settings) {
                Column {
                    RichMessageBubble(
                        authorLabel = "You",
                        isUser = true,
                        text = transcript,
                        onCopy = {},
                        onCopyCode = {},
                        onShare = {},
                        onSelectText = {},
                        onLinkBlocked = {},
                    )
                    AppearanceScreen(
                        settings = settings,
                        onModeChange = {},
                        onColorsChange = {},
                        onPureBlackChange = {},
                        onChatTextSizeChange = { scope.launch { repository.setChatTextSize(it) } },
                        onBack = {},
                        dynamicColorAvailable = false,
                    )
                }
            }
        }
        val medium = transcriptFontSize()
        rule.onNodeWithText(ChatTextSize.LARGE.label).performClick()
        rule.waitForIdle()
        val large = transcriptFontSize()
        assertNotEquals(medium, large, 0.01f)
        assertEquals(medium * ChatTextSize.LARGE.scale, large, 0.01f)
    }

    private fun transcriptFontSize(): Float {
        val results = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(transcript, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single().layoutInput.style.fontSize.value
    }
}

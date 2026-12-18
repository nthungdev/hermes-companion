package com.hermes.mobile.ui.theme

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The bar icons follow the resolved mode, including an in-app override of the system setting. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SystemBarsFollowThemeTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun lightBars(): Pair<Boolean, Boolean> {
        val window = rule.activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        return controller.isAppearanceLightStatusBars to controller.isAppearanceLightNavigationBars
    }

    @Test
    @Config(qualifiers = "notnight")
    fun darkModeOnALightSystemGivesLightIcons() {
        rule.setContent { HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) { SystemBarsFollowTheme() } }
        rule.waitForIdle()
        assertEquals(false to false, lightBars())
    }

    @Test
    @Config(qualifiers = "night")
    fun lightModeOnADarkSystemGivesDarkIcons() {
        rule.setContent { HermesTheme(settings = AppearanceSettings(mode = ThemeMode.LIGHT)) { SystemBarsFollowTheme() } }
        rule.waitForIdle()
        assertEquals(true to true, lightBars())
    }

    @Test
    fun iconsUpdateWhenTheModeChanges() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        rule.setContent { HermesTheme(settings = AppearanceSettings(mode = mode)) { SystemBarsFollowTheme() } }
        rule.waitForIdle()
        assertEquals(true to true, lightBars())
        mode = ThemeMode.DARK
        rule.waitForIdle()
        assertEquals(false to false, lightBars())
        mode = ThemeMode.LIGHT
        rule.waitForIdle()
        assertEquals(true to true, lightBars())
    }
}

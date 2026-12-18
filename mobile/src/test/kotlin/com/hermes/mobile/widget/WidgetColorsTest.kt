package com.hermes.mobile.widget

import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ColorSource
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetColorsTest {
    @Test
    fun presetsGiveHermesColorProviders() {
        AccentPreset.entries.forEach { preset ->
            assertNotNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Preset(preset)), dynamicAvailable = true))
        }
    }

    @Test
    fun wallpaperColorsUseTheGlanceDynamicDefault() {
        assertNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Dynamic), dynamicAvailable = true))
    }

    @Test
    fun wallpaperColorsFallBackToHermesBeforeAndroid12() {
        assertNotNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Dynamic), dynamicAvailable = false))
    }
}

package com.hermes.mobile.widget

import androidx.glance.color.ColorProviders
import androidx.glance.material3.ColorProviders
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.hermesColorScheme
import com.hermes.mobile.ui.theme.supportsDynamicColor

/**
 * Widget colors from the Appearance setting. The widget follows the launcher's light or dark mode, not the
 * app's mode choice, and never uses pure black. Returns null for wallpaper colors, so `GlanceTheme` uses its
 * dynamic default.
 */
internal fun widgetColorProviders(settings: AppearanceSettings, dynamicAvailable: Boolean = supportsDynamicColor): ColorProviders? {
    if (settings.colors == ColorSource.Dynamic && dynamicAvailable) return null
    val preset = settings.presetOrDefault
    return ColorProviders(
        light = hermesColorScheme(preset, dark = false),
        dark = hermesColorScheme(preset, dark = true),
    )
}

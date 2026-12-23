package com.hermes.mobile.widget

import androidx.compose.material3.ColorScheme
import androidx.glance.color.ColorProviders
import androidx.glance.material3.ColorProviders
import com.hermes.mobile.ui.theme.AccentPreset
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
        light = widgetScheme(preset, dark = false),
        dark = widgetScheme(preset, dark = true),
    )
}

/**
 * Glance derives the widget background from `secondaryContainer`. The Hermes one is bright enough to mark a
 * selection, which leaves the 12sp title under 4.5:1, so the widget uses the calmer selected fill instead.
 */
private fun widgetScheme(preset: AccentPreset, dark: Boolean): ColorScheme {
    val scheme = hermesColorScheme(preset, dark)
    if (preset != AccentPreset.HERMES) return scheme
    return scheme.copy(secondaryContainer = scheme.primaryContainer, onSecondaryContainer = scheme.onPrimaryContainer)
}

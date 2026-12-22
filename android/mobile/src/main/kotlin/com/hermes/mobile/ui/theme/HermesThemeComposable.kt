package com.hermes.mobile.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/** True when the device can produce Material You colors (Android 12, API 31, and later). */
val supportsDynamicColor: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Resolves the scheme for the given settings. Dynamic color falls back to the Hermes preset on API 30 and
 * lower. Pure black applies in dark mode only.
 */
fun resolveColorScheme(context: Context, settings: AppearanceSettings, dark: Boolean): ColorScheme {
    val source = settings.colors
    if (source is ColorSource.Dynamic && supportsDynamicColor) {
        val dynamic = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        val fixed = dynamic.withFixedErrorRoles(dark)
        return if (dark && settings.pureBlack) fixed.withPureBlack() else fixed
    }
    return hermesColorScheme(settings.presetOrDefault, dark, settings.pureBlack)
}

/**
 * The phone app theme: Hermes brand colors, the M3 type scale with a mono face for code, Hermes shapes and
 * spacing, fixed status colors and the chat text scale. [systemDark] is read from the current
 * configuration, so the app follows a system light or dark change without a restart.
 */
@Composable
fun HermesTheme(
    settings: AppearanceSettings = AppearanceSettings(),
    systemDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val dark = settings.isDark(systemDark)
    val context = LocalContext.current
    val scheme = remember(context, settings.colors, settings.pureBlack, dark) {
        resolveColorScheme(context, settings, dark)
    }
    val roles = remember(scheme, settings.colors, settings.pureBlack, dark) {
        resolveHermesRoles(scheme, settings, dark)
    }
    CompositionLocalProvider(
        LocalHermesRoles provides roles,
        LocalHermesStatusColors provides HermesStatusColors.forMode(dark),
        LocalHermesSpacing provides HermesSpacing(),
        LocalChatTextScale provides settings.chatTextSize.scale,
        LocalHermesDarkTheme provides dark,
        LocalAppearanceSettings provides settings,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = HermesTypography,
            shapes = HermesShapes,
            content = content,
        )
    }
}

/** The Appearance settings the current theme was built from. */
val LocalAppearanceSettings = staticCompositionLocalOf { AppearanceSettings() }

/** Whether the resolved theme is dark. System bars and previews read it. */
val LocalHermesDarkTheme = staticCompositionLocalOf { false }

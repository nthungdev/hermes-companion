package com.hermes.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Builds the full Material 3 scheme for a preset and mode from the committed tokens. No runtime color
 * library is involved, so the result is the same on every device and a plain unit test can check it.
 */
fun hermesColorScheme(preset: AccentPreset, dark: Boolean, pureBlack: Boolean = false): ColorScheme {
    val scheme = if (dark) darkScheme(preset.dark) else lightScheme(preset.light)
    return if (dark && pureBlack) scheme.withPureBlack() else scheme
}

private fun lightScheme(accent: AccentTones): ColorScheme = with(HermesPalette) {
    lightColorScheme(
        primary = accent.primary,
        onPrimary = accent.onPrimary,
        primaryContainer = accent.primaryContainer,
        onPrimaryContainer = accent.onPrimaryContainer,
        inversePrimary = lerp(accent.primaryContainer, accent.primary, 0.35f),
        secondary = lerp(accent.primary, PaperOnSurfaceVariant, 0.5f),
        onSecondary = White,
        secondaryContainer = lerp(accent.primaryContainer, PaperContainerHigh, 0.55f),
        onSecondaryContainer = PaperOnSurface,
        tertiary = WatchBlueLight,
        onTertiary = White,
        tertiaryContainer = WatchBlueLightContainer,
        onTertiaryContainer = WatchBlueLightOnContainer,
        background = PaperBackground,
        onBackground = PaperOnSurface,
        surface = PaperBackground,
        onSurface = PaperOnSurface,
        surfaceVariant = PaperContainerHigh,
        onSurfaceVariant = PaperOnSurfaceVariant,
        surfaceTint = accent.primary,
        inverseSurface = PaperInverseSurface,
        inverseOnSurface = PaperInverseOnSurface,
        error = ErrorLight,
        onError = White,
        errorContainer = ErrorLightContainer,
        onErrorContainer = ErrorLightOnContainer,
        outline = PaperOutline,
        outlineVariant = PaperOutlineVariant,
        scrim = Scrim,
        surfaceBright = PaperBackground,
        surfaceDim = PaperDim,
        surfaceContainerLowest = PaperContainerLowest,
        surfaceContainerLow = PaperContainerLow,
        surfaceContainer = PaperContainer,
        surfaceContainerHigh = PaperContainerHigh,
        surfaceContainerHighest = PaperContainerHighest,
    )
}

private fun darkScheme(accent: AccentTones): ColorScheme = with(HermesPalette) {
    darkColorScheme(
        primary = accent.primary,
        onPrimary = accent.onPrimary,
        primaryContainer = accent.primaryContainer,
        onPrimaryContainer = accent.onPrimaryContainer,
        inversePrimary = lerp(accent.primaryContainer, accent.primary, 0.35f),
        secondary = lerp(accent.primary, GraphiteOnSurfaceVariant, 0.5f),
        onSecondary = accent.onPrimary,
        secondaryContainer = lerp(accent.primaryContainer, GraphiteContainerHigh, 0.55f),
        onSecondaryContainer = GraphiteOnSurface,
        tertiary = WatchBlueDark,
        onTertiary = WatchBlueDarkOn,
        tertiaryContainer = WatchBlueDarkContainer,
        onTertiaryContainer = WatchBlueDarkOnContainer,
        background = GraphiteBackground,
        onBackground = GraphiteOnSurface,
        surface = GraphiteBackground,
        onSurface = GraphiteOnSurface,
        surfaceVariant = GraphiteContainerHigh,
        onSurfaceVariant = GraphiteOnSurfaceVariant,
        surfaceTint = accent.primary,
        inverseSurface = GraphiteInverseSurface,
        inverseOnSurface = GraphiteInverseOnSurface,
        error = ErrorDark,
        onError = ErrorDarkOn,
        errorContainer = ErrorDarkContainer,
        onErrorContainer = ErrorDarkOnContainer,
        outline = GraphiteOutline,
        outlineVariant = GraphiteOutlineVariant,
        scrim = Scrim,
        surfaceBright = GraphiteContainerHighest,
        surfaceDim = GraphiteBackground,
        surfaceContainerLowest = GraphiteContainerLowest,
        surfaceContainerLow = GraphiteContainerLow,
        surfaceContainer = GraphiteContainer,
        surfaceContainerHigh = GraphiteContainerHigh,
        surfaceContainerHighest = GraphiteContainerHighest,
    )
}

/** Black ground for OLED. Containers stay one step lighter than the ground so cards keep their edges. */
internal fun ColorScheme.withPureBlack(): ColorScheme = with(HermesPalette) {
    copy(
        background = Black,
        surface = Black,
        surfaceDim = Black,
        surfaceContainerLowest = Black,
        surfaceContainerLow = BlackContainerLow,
        surfaceContainer = BlackContainer,
        surfaceContainerHigh = BlackContainerHigh,
        surfaceContainerHighest = BlackContainerHighest,
        surfaceVariant = BlackContainerHigh,
        surfaceBright = BlackContainerHighest,
    )
}

/** Dynamic color replaces accent and surface roles. Error stays on the Hermes values, as do status colors. */
internal fun ColorScheme.withFixedErrorRoles(dark: Boolean): ColorScheme {
    val fixed = hermesColorScheme(AccentPreset.HERMES, dark)
    return copy(
        error = fixed.error,
        onError = fixed.onError,
        errorContainer = fixed.errorContainer,
        onErrorContainer = fixed.onErrorContainer,
    )
}

/** Fill and text for one status chip. The chip always shows a word and an icon too, never color alone. */
@Immutable
data class StatusColors(val fill: Color, val text: Color)

/** Status colors, fixed per mode. Accent presets and dynamic color do not change them. */
@Immutable
data class HermesStatusColors(
    val needsYou: StatusColors,
    val running: StatusColors,
    val done: StatusColors,
    val failed: StatusColors,
) {
    val all: List<StatusColors> get() = listOf(needsYou, running, done, failed)

    companion object {
        val Light = with(HermesPalette) {
            HermesStatusColors(
                needsYou = StatusColors(NeedsYouLightFill, NeedsYouLightText),
                running = StatusColors(RunningLightFill, RunningLightText),
                done = StatusColors(DoneLightFill, DoneLightText),
                failed = StatusColors(FailedLightFill, FailedLightText),
            )
        }
        val Dark = with(HermesPalette) {
            HermesStatusColors(
                needsYou = StatusColors(NeedsYouDarkFill, NeedsYouDarkText),
                running = StatusColors(RunningDarkFill, RunningDarkText),
                done = StatusColors(DoneDarkFill, DoneDarkText),
                failed = StatusColors(FailedDarkFill, FailedDarkText),
            )
        }

        fun forMode(dark: Boolean): HermesStatusColors = if (dark) Dark else Light
    }
}

val LocalHermesStatusColors = staticCompositionLocalOf { HermesStatusColors.Dark }

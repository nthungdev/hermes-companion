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
 *
 * The Hermes preset maps from [HermesRoles], so Material components share the palette of the screens that
 * read `HermesTheme.roles`. The other presets keep the paper and graphite grounds.
 */
fun hermesColorScheme(preset: AccentPreset, dark: Boolean, pureBlack: Boolean = false): ColorScheme {
    if (preset == AccentPreset.HERMES) return HermesRoles.forMode(dark, pureBlack).toColorScheme(pureBlack)
    val scheme = if (dark) darkScheme(preset.dark) else lightScheme(preset.light)
    return if (dark && pureBlack) scheme.withPureBlack() else scheme
}

/** How far `outline` moves from the separator toward secondary text. It keeps 3:1 on every container. */
private const val OUTLINE_BLEND = 0.7f

/**
 * Maps the design roles onto Material 3. Surfaces, text and `outlineVariant` are exact role values. The
 * container steps above the panel and the control `outline` have no token, so they blend two roles.
 * Tertiary and error stay on their fixed Hermes values.
 */
private fun HermesRoles.toColorScheme(pureBlack: Boolean): ColorScheme {
    val tones = if (dark) AccentPreset.HERMES.dark else AccentPreset.HERMES.light
    val inverse = if (dark) HermesRoles.Light else HermesRoles.Midnight
    // Light panels are white, so the steps above them start at the sidebar tint instead.
    val raised = if (dark) panel else sidebar
    val containerHigh = lerp(raised, separator, 1f / 3f)
    val containerHighest = lerp(raised, separator, 2f / 3f)
    val base = if (dark) darkScheme(tones) else lightScheme(tones)
    val scheme = base.copy(
        inversePrimary = inverse.focusRing,
        secondary = secondary,
        onSecondary = if (dark) background else onAction,
        onSecondaryContainer = onSelectedFill,
        background = background,
        onBackground = text,
        surface = background,
        onSurface = text,
        surfaceVariant = containerHigh,
        onSurfaceVariant = secondary,
        inverseSurface = inverse.background,
        inverseOnSurface = inverse.text,
        outline = lerp(separator, secondary, OUTLINE_BLEND),
        outlineVariant = separator,
        surfaceBright = if (dark) containerHighest else background,
        surfaceDim = if (dark) background else separator,
        surfaceContainerLowest = if (dark) background else panel,
        surfaceContainerLow = sidebar,
        surfaceContainer = panel,
        surfaceContainerHigh = containerHigh,
        surfaceContainerHighest = containerHighest,
    )
    // Pure black panels sit close to black, so the raised steps keep their wider spacing. The grounds it
    // also sets are the HermesRoles.PureBlack values already in the scheme.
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
        secondaryContainer = accent.selectedContainer,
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
        secondaryContainer = accent.selectedContainer,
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

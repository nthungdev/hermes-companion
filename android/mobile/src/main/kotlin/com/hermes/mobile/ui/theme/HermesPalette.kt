package com.hermes.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Raw color tokens for the phone app. This package is the only place in `ui` that may hold a color literal;
 * `HardcodedColorsTest` fails the build when one appears anywhere else.
 *
 * Values come from prototype C (Obsidian: "Hermes Watch prototype review", section 4.4). The Hermes
 * preset reads [HermesTokenColors] instead; the paper and graphite grounds serve the other presets.
 */
internal object HermesPalette {
    // Light ground: warm paper.
    val PaperBackground = Color(0xFFFBFAF7)
    val PaperContainerLowest = Color(0xFFFFFFFF)
    val PaperContainerLow = Color(0xFFF5F2EC)
    val PaperContainer = Color(0xFFFFFFFF)
    val PaperContainerHigh = Color(0xFFEFEBE4)
    val PaperContainerHighest = Color(0xFFE7E2DA)
    val PaperDim = Color(0xFFE2DED6)
    val PaperOnSurface = Color(0xFF1C1B1F)
    val PaperOnSurfaceVariant = Color(0xFF5F5B66)
    val PaperOutline = Color(0xFF77727E)
    val PaperOutlineVariant = Color(0xFFD9D4CC)
    val PaperInverseSurface = Color(0xFF313033)
    val PaperInverseOnSurface = Color(0xFFF4EFF4)

    // Dark ground: graphite.
    val GraphiteBackground = Color(0xFF0F1115)
    val GraphiteContainerLowest = Color(0xFF0A0C10)
    val GraphiteContainerLow = Color(0xFF13161C)
    val GraphiteContainer = Color(0xFF171A21)
    val GraphiteContainerHigh = Color(0xFF232733)
    val GraphiteContainerHighest = Color(0xFF2C3140)
    val GraphiteOnSurface = Color(0xFFE8EAF0)
    val GraphiteOnSurfaceVariant = Color(0xFFA0A7B4)
    val GraphiteOutline = Color(0xFF7D8494)
    val GraphiteOutlineVariant = Color(0xFF3A3F4B)
    val GraphiteInverseSurface = Color(0xFFE8EAF0)
    val GraphiteInverseOnSurface = Color(0xFF1C1E24)

    // Pure black: background and surface go to black, containers stay one step lighter so cards stay visible.
    val Black = Color(0xFF000000)
    val BlackContainerLow = Color(0xFF0B0B0D)
    val BlackContainer = Color(0xFF121318)
    val BlackContainerHigh = Color(0xFF1C1E25)
    val BlackContainerHighest = Color(0xFF262931)

    val White = Color(0xFFFFFFFF)
    val Scrim = Color(0xFF000000)

    // Tertiary from the watch palette (`HermesColorScheme.primary` on Wear OS).
    val WatchBlueLight = Color(0xFF1F5FBF)
    val WatchBlueLightContainer = Color(0xFFD8E6FF)
    val WatchBlueLightOnContainer = Color(0xFF0A2A5C)
    val WatchBlueDark = Color(0xFFA8C7FF)
    val WatchBlueDarkOn = Color(0xFF00172F)
    val WatchBlueDarkContainer = Color(0xFF1F3A66)
    val WatchBlueDarkOnContainer = Color(0xFFE3ECFF)

    // Error roles stay fixed across presets and dynamic color.
    val ErrorLight = Color(0xFFA1302B)
    val ErrorLightContainer = Color(0xFFF8E4E2)
    val ErrorLightOnContainer = Color(0xFF5C1A12)
    val ErrorDark = Color(0xFFFF8A80)
    val ErrorDarkOn = Color(0xFF2A0B08)
    val ErrorDarkContainer = Color(0xFF5C1A12)
    val ErrorDarkOnContainer = Color(0xFFFFDAD4)

    // Status fills and text (Needs you, Running, Done, Failed).
    val NeedsYouLightFill = Color(0xFFFFF4DC)
    val NeedsYouLightText = Color(0xFF7A4F00)
    val NeedsYouDarkFill = Color(0xFFF5B547)
    val NeedsYouDarkText = Color(0xFF1A1405)
    val RunningLightFill = Color(0xFFE4EFFC)
    val RunningLightText = Color(0xFF144A8F)
    val RunningDarkFill = Color(0xFF6CB6FF)
    val RunningDarkText = Color(0xFF0B1A2B)
    val DoneLightFill = Color(0xFFE6F1E8)
    val DoneLightText = Color(0xFF2F6B3F)
    val DoneDarkFill = Color(0xFF5FD38D)
    val DoneDarkText = Color(0xFF0B2014)
    val FailedLightFill = Color(0xFFF8E4E2)
    val FailedLightText = Color(0xFFA1302B)
    val FailedDarkFill = Color(0xFFFF8A80)
    val FailedDarkText = Color(0xFF2A0B08)
}

/**
 * The accent roles of one preset in one mode. [selectedContainer] is the secondary container that marks
 * a selected segment, chip or navigation item; it stands 3:1 apart from the ground so a selection reads
 * without its checkmark.
 */
internal data class AccentTones(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val selectedContainer: Color,
)

/**
 * The Hermes accent, taken from the design roles. Material draws text and icons in `primary`, and the dark
 * `action` fill is only 2.7:1 on midnight, so `primary` is the focus color. In light mode the two are equal.
 * `selectedFill` is under 1.6:1 on its ground, so [selectedBlend] moves the selected container toward the
 * focus color until it stands 3:1 apart on the background and the sidebar.
 */
private fun HermesRoles.accentTones(selectedBlend: Float) = AccentTones(
    primary = focusRing,
    onPrimary = if (dark) background else onAction,
    primaryContainer = selectedFill,
    onPrimaryContainer = onSelectedFill,
    selectedContainer = lerp(selectedFill, focusRing, selectedBlend),
)

/**
 * Accent presets. Hermes follows the design tokens; the others come from prototype C. There, light uses about
 * tone 40 for primary and tone 90 for its container, dark uses about tone 80 and tone 30. Each pair passes 4.5:1 on the ground; `HermesContrastTest` keeps it so.
 */
enum class AccentPreset(
    val label: String,
    internal val light: AccentTones,
    internal val dark: AccentTones,
) {
    HERMES(
        label = "Hermes",
        light = HermesRoles.Light.accentTones(selectedBlend = 0.65f),
        dark = HermesRoles.Midnight.accentTones(selectedBlend = 0.5f),
    ),
    BLUE(
        label = "Blue",
        light = AccentTones(Color(0xFF1F5FBF), Color(0xFFFFFFFF), Color(0xFFD8E6FF), Color(0xFF0A2A5C), Color(0xFF5F8ACA)),
        dark = AccentTones(Color(0xFFA9C7FF), Color(0xFF002F66), Color(0xFF133668), Color(0xFFD8E6FF), Color(0xFF576783)),
    ),
    TEAL(
        label = "Teal",
        light = AccentTones(Color(0xFF00696B), Color(0xFFFFFFFF), Color(0xFFB9F0EF), Color(0xFF002021), Color(0xFF4F9493)),
        dark = AccentTones(Color(0xFF7FD6D6), Color(0xFF003738), Color(0xFF004042), Color(0xFFB9F0EF), Color(0xFF436C6E)),
    ),
    GREEN(
        label = "Green",
        light = AccentTones(Color(0xFF2F6B3F), Color(0xFFFFFFFF), Color(0xFFC4ECC9), Color(0xFF0B2913), Color(0xFF699170)),
        dark = AccentTones(Color(0xFF98D4A4), Color(0xFF0B3A1A), Color(0xFF143F1C), Color(0xFFC4ECC9), Color(0xFF4F6D58)),
    ),
    AMBER(
        label = "Amber",
        light = AccentTones(Color(0xFF7A5300), Color(0xFFFFFFFF), Color(0xFFFFDEA6), Color(0xFF271900), Color(0xFFA1854B)),
        dark = AccentTones(Color(0xFFF2C66D), Color(0xFF402D00), Color(0xFF4A3400), Color(0xFFFFDEA6), Color(0xFF77643D)),
    ),
    ROSE(
        label = "Rose",
        light = AccentTones(Color(0xFFA3324F), Color(0xFFFFFFFF), Color(0xFFFFD9DF), Color(0xFF3F0017), Color(0xFFBE7383)),
        dark = AccentTones(Color(0xFFFFB1C2), Color(0xFF5E1129), Color(0xFF681A31), Color(0xFFFFD9DF), Color(0xFF805C66)),
    ),
}

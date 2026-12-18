package com.hermes.mobile.ui.theme

/** Light or dark choice. System follows the phone setting and is the default. */
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

/** Where the accent colors come from. */
sealed interface ColorSource {
    /** One of the committed presets. [AccentPreset.HERMES] is the default. */
    data class Preset(val preset: AccentPreset) : ColorSource

    /** Material You colors from the wallpaper. Android 12 (API 31) and later only. */
    data object Dynamic : ColorSource

    companion object {
        val Default: ColorSource = Preset(AccentPreset.HERMES)
    }
}

/** Chat text size. It scales chat message styles only; the system font scale still applies on top. */
enum class ChatTextSize(val label: String, val scale: Float) {
    SMALL("Small", 0.875f),
    MEDIUM("Medium", 1f),
    LARGE("Large", 1.2f),
}

data class AppearanceSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val colors: ColorSource = ColorSource.Default,
    /** Black background and surface. Applies in dark mode only. */
    val pureBlack: Boolean = false,
    val chatTextSize: ChatTextSize = ChatTextSize.MEDIUM,
) {
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    /** The preset to use where dynamic color is unavailable (widget fallback, API 30 and lower). */
    val presetOrDefault: AccentPreset
        get() = (colors as? ColorSource.Preset)?.preset ?: AccentPreset.HERMES
}

package com.hermes.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Hermes preset's Material scheme is the design role palette in Light, Midnight and Pure Black. */
class HermesPresetSchemeTest {
    private data class Mode(val name: String, val roles: HermesRoles, val scheme: ColorScheme)

    private val modes = listOf(
        Mode("Light", HermesRoles.Light, hermesColorScheme(AccentPreset.HERMES, dark = false)),
        Mode("Midnight", HermesRoles.Midnight, hermesColorScheme(AccentPreset.HERMES, dark = true)),
        Mode("PureBlack", HermesRoles.PureBlack, hermesColorScheme(AccentPreset.HERMES, dark = true, pureBlack = true)),
    )

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun materialRolesEqualDesignRoles() = modes.forEach { (name, r, s) ->
        mapOf(
            "background" to (r.background to s.background),
            "surface" to (r.background to s.surface),
            "surfaceContainerLow" to (r.sidebar to s.surfaceContainerLow),
            "surfaceContainer" to (r.panel to s.surfaceContainer),
            "outlineVariant" to (r.separator to s.outlineVariant),
            "onBackground" to (r.text to s.onBackground),
            "onSurface" to (r.text to s.onSurface),
            "onSurfaceVariant" to (r.secondary to s.onSurfaceVariant),
            "secondary" to (r.secondary to s.secondary),
            "primary" to (r.focusRing to s.primary),
            "primaryContainer" to (r.selectedFill to s.primaryContainer),
            "onPrimaryContainer" to (r.onSelectedFill to s.onPrimaryContainer),
            "onSecondaryContainer" to (r.onSelectedFill to s.onSecondaryContainer),
        ).forEach { (role, colors) -> assertEquals("$name $role", colors.first, colors.second) }
    }

    @Test
    fun lightPrimaryIsTheActionColor() {
        // primary maps from focusRing. Light relies on that token equalling action, so buttons match Send.
        assertEquals(
            "Light focusRing and action differ, so Material buttons no longer match action buttons. Revisit accentTones()",
            HermesRoles.Light.action,
            modes.first().scheme.primary,
        )
    }

    @Test
    fun midnightActionIsTooDarkForMaterialPrimaryText() {
        // Keeps the reason visible for mapping dark primary to the focus color instead of the action fill.
        val r = HermesRoles.Midnight
        assertTrue(contrast(r.action, r.background) < 4.5)
        assertTrue(contrast(r.focusRing, r.background) >= 4.5)
    }

    @Test
    fun controlOutlinePassesThreeToOneOnEveryContainer() = modes.forEach { (name, _, s) ->
        listOf(s.surface, s.surfaceContainerLow, s.surfaceContainer, s.surfaceContainerHigh, s.surfaceContainerHighest).forEach {
            val ratio = contrast(s.outline, it)
            assertTrue("$name outline on $it is $ratio", ratio >= 3.0)
        }
    }

    @Test
    fun materialSelectionStandsThreeToOneFromContentAndSidebar() = modes.forEach { (name, r, s) ->
        listOf("background" to r.background, "sidebar" to r.sidebar).forEach { (ground, color) ->
            val ratio = contrast(s.secondaryContainer, color)
            assertTrue("$name selection on $ground is $ratio", ratio >= 3.0)
        }
    }

    @Test
    fun otherPresetsKeepTheirOwnGrounds() {
        AccentPreset.entries.filter { it != AccentPreset.HERMES }.forEach { preset ->
            assertEquals(HermesPalette.PaperBackground, hermesColorScheme(preset, dark = false).background)
            assertEquals(HermesPalette.GraphiteBackground, hermesColorScheme(preset, dark = true).background)
            assertNotEquals(HermesRoles.Midnight.focusRing, hermesColorScheme(preset, dark = true).primary)
        }
    }
}

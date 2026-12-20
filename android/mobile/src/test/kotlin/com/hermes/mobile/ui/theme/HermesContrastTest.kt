package com.hermes.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.hermes.mobile.ui.ConnectionWord
import com.hermes.mobile.ui.statusIconColor
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG contrast over every preset in light, dark and pure black: 4.5:1 for text, 3:1 for outlines. */
class HermesContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private data class Variant(val name: String, val dark: Boolean, val scheme: ColorScheme)

    private val variants: List<Variant> = AccentPreset.entries.flatMap { preset ->
        listOf(
            Variant("${preset.name} light", dark = false, hermesColorScheme(preset, dark = false)),
            Variant("${preset.name} dark", dark = true, hermesColorScheme(preset, dark = true)),
            Variant("${preset.name} dark pure black", dark = true, hermesColorScheme(preset, dark = true, pureBlack = true)),
        )
    }

    private fun ColorScheme.textPairs(): List<Triple<String, Color, Color>> {
        val grounds = listOf(
            "background" to background,
            "surface" to surface,
            "surfaceContainerLowest" to surfaceContainerLowest,
            "surfaceContainerLow" to surfaceContainerLow,
            "surfaceContainer" to surfaceContainer,
            "surfaceContainerHigh" to surfaceContainerHigh,
            "surfaceContainerHighest" to surfaceContainerHighest,
            "surfaceVariant" to surfaceVariant,
        )
        return grounds.flatMap { (name, ground) ->
            listOf(
                Triple("onSurface on $name", onSurface, ground),
                Triple("onSurfaceVariant on $name", onSurfaceVariant, ground),
                Triple("primary on $name", primary, ground),
                Triple("error on $name", error, ground),
            )
        } + listOf(
            Triple("onBackground on background", onBackground, background),
            Triple("onPrimary on primary", onPrimary, primary),
            Triple("onPrimaryContainer on primaryContainer", onPrimaryContainer, primaryContainer),
            Triple("onSurfaceVariant on primaryContainer", onSurfaceVariant, primaryContainer),
            Triple("secondary on surface", secondary, surface),
            Triple("onSecondary on secondary", onSecondary, secondary),
            Triple("onSecondaryContainer on secondaryContainer", onSecondaryContainer, secondaryContainer),
            Triple("tertiary on surface", tertiary, surface),
            Triple("onTertiary on tertiary", onTertiary, tertiary),
            Triple("onTertiaryContainer on tertiaryContainer", onTertiaryContainer, tertiaryContainer),
            Triple("onError on error", onError, error),
            Triple("onErrorContainer on errorContainer", onErrorContainer, errorContainer),
            Triple("inverseOnSurface on inverseSurface", inverseOnSurface, inverseSurface),
        )
    }

    @Test
    fun everyPresetPassesTextContrastInLightAndDark() {
        val failures = variants.flatMap { variant ->
            variant.scheme.textPairs().mapNotNull { (pair, fg, bg) ->
                val ratio = contrast(fg, bg)
                if (ratio < 4.5) "${variant.name}: $pair is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Text below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun outlineIsAtLeastThreeToOneOnItsSurfaces() {
        val failures = variants.flatMap { variant ->
            val s = variant.scheme
            listOf("surface" to s.surface, "surfaceContainer" to s.surfaceContainer, "surfaceContainerHigh" to s.surfaceContainerHigh)
                .mapNotNull { (name, ground) ->
                    val ratio = contrast(s.outline, ground)
                    if (ratio < 3.0) "${variant.name}: outline on $name is ${"%.2f".format(ratio)}:1" else null
                }
        }
        assertTrue("Outline below 3:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun selectedListRowTextPassesOnItsFill() {
        // The session open next to the chat: title, preview and date all sit on the selected fill.
        val failures = variants.flatMap { variant ->
            val row = variant.scheme.selectedItemColors()
            listOf("title" to row.label, "preview" to row.supporting, "date" to row.supporting).mapNotNull { (part, fg) ->
                val ratio = contrast(fg, row.container)
                if (ratio < 4.5) "${variant.name}: selected row $part is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Selected row text below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun selectedSegmentStandsThreeToOneFromTheGround() {
        // Segmented buttons, filter chips and the navigation indicator fill the selected item with
        // secondaryContainer and leave the others on the ground.
        val failures = variants.flatMap { variant ->
            val s = variant.scheme
            listOf("background" to s.background, "surface" to s.surface).mapNotNull { (name, ground) ->
                val ratio = contrast(s.secondaryContainer, ground)
                if (ratio < 3.0) "${variant.name}: secondaryContainer on $name is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Selection below 3:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun statusChipsPassTextContrastInBothModes() {
        val failures = listOf("light" to HermesStatusColors.Light, "dark" to HermesStatusColors.Dark).flatMap { (mode, colors) ->
            colors.all.mapNotNull { status ->
                val ratio = contrast(status.text, status.fill)
                if (ratio < 4.5) "$mode: $status is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun profileStatusChipIconsPassContrastOnChipSurface() {
        val failures = variants.flatMap { variant ->
            val status = HermesStatusColors.forMode(variant.dark)
            val ground = variant.scheme.surfaceContainerHigh
            ConnectionWord.entries.mapNotNull { word ->
                val fg = statusIconColor(word, status, variant.dark, variant.scheme.onSurfaceVariant)
                val ratio = contrast(fg, ground)
                if (ratio < 3.0) "${variant.name}: $word icon is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Profile status chip icon below 3:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun pureBlackOnlyChangesDarkGround() {
        val black = hermesColorScheme(AccentPreset.HERMES, dark = true, pureBlack = true)
        assertTrue(black.background == HermesPalette.Black && black.surface == HermesPalette.Black)
        assertTrue("containers stay lighter than the ground", black.surfaceContainer != HermesPalette.Black)
        val light = hermesColorScheme(AccentPreset.HERMES, dark = false, pureBlack = true)
        assertTrue(light.background == HermesPalette.PaperBackground)
    }
}

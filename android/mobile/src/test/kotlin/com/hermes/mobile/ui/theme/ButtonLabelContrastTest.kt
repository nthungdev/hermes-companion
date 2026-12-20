package com.hermes.mobile.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Text and outlined buttons that sit on a container, checked at 4.5:1 for text over every preset in
 * light, dark and pure black. Wallpaper colors are out of scope, as in [HermesContrastTest].
 */
class ButtonLabelContrastTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val variants: List<Pair<String, ColorScheme>> = AccentPreset.entries.flatMap { preset ->
        listOf(
            "${preset.name} light" to hermesColorScheme(preset, dark = false),
            "${preset.name} dark" to hermesColorScheme(preset, dark = true),
            "${preset.name} dark pure black" to hermesColorScheme(preset, dark = true, pureBlack = true),
        )
    }

    /**
     * Each button, the container it sits on, and its label color. Text buttons keep Material's `primary`
     * label; outlined buttons on a container use [outlinedButtonLabelOn].
     */
    private fun ColorScheme.buttons(): List<Triple<String, Color, Color>> = listOf(
        Triple("Sign out on the signed-in card", secondaryContainer, outlinedButtonLabelOn(secondaryContainer)),
        Triple("Show in the API key field on the profile card", surfaceContainerHighest, primary),
        Triple("Show details on the approval card", tertiaryContainer, primary),
        Triple("Show details on the tool notice card", surfaceContainerHighest, primary),
        Triple("Review in the appearance preview", surfaceContainer, primary),
        Triple("Sign in again on the session ended card", primary, onPrimary),
        Triple("Sign in with Hermes on the signed-out card", primary, onPrimary),
    )

    @Test
    fun buttonLabelsOnContainersPassTextContrast() {
        val failures = variants.flatMap { (name, scheme) ->
            scheme.buttons().mapNotNull { (button, container, label) ->
                val ratio = contrast(label, container)
                if (ratio < 4.5) "$name: $button is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Button labels below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun onAPlainSurfaceTheOutlinedLabelKeepsMaterialsDefault() {
        val scheme = hermesColorScheme(AccentPreset.HERMES, dark = true)
        assertEquals(scheme.onSurfaceVariant, scheme.outlinedButtonLabelOn(scheme.surface))
        assertEquals(scheme.onErrorContainer, scheme.outlinedButtonLabelOn(scheme.errorContainer))
    }

    @Test
    fun theDefaultOutlinedLabelFailsOnTheSignedInCard() {
        // The F1 device check measured 2.36:1 here; this keeps the reason for buttonLabelOn visible.
        val scheme = hermesColorScheme(AccentPreset.HERMES, dark = true)
        assertTrue(contrast(scheme.onSurfaceVariant, scheme.secondaryContainer) < 4.5)
    }
}

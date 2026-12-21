package com.hermes.mobile.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Verifies live recomposition of [HermesTheme.roles] across preset, dynamic, Midnight, Light, and Pure Black
 * transitions (including switching back), and audits selected vs unselected visibility, focus ring, and text
 * contrast on Pure Black against Midnight with simulated captures.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-xhdpi")
class ThemeRecompositionAndPureBlackTest {
    @get:Rule
    val rule = createComposeRule()

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun pixelColor(bitmap: Bitmap, x: Int, y: Int): Color = Color(bitmap.getPixel(x, y))

    private fun save(name: String, bitmap: Bitmap) {
        val dir = listOf(File("build"), File("mobile/build")).first { it.isDirectory }
            .resolve("outputs/pureblack-audit")
        dir.mkdirs()
        dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun hermesThemeRecomposesCleanlyAcrossPresetsDynamicMidnightPureBlackAndBack() {
        var settings by mutableStateOf(AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES)))
        var observedRoles: HermesRoles? = null
        var observedPrimary: Color = Color.Unspecified

        rule.setContent {
            HermesTheme(settings = settings) {
                observedRoles = HermesTheme.roles
                observedPrimary = MaterialTheme.colorScheme.primary
            }
        }
        rule.waitForIdle()
        assertEquals(HermesRoles.Midnight, observedRoles)

        // Midnight -> Pure Black
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES), pureBlack = true)
        rule.waitForIdle()
        assertEquals(HermesRoles.PureBlack, observedRoles)
        assertEquals(Color.Black, observedRoles!!.background)

        // Pure Black -> Non-default preset (Rose dark)
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.ROSE), pureBlack = false)
        rule.waitForIdle()
        assertEquals(observedPrimary, observedRoles!!.action)
        assertEquals(AccentPreset.ROSE.dark.primary, observedRoles!!.action)
        assertEquals(HermesStatusRoles.Dark, observedRoles!!.status)

        // Rose dark -> Teal light
        settings = AppearanceSettings(mode = ThemeMode.LIGHT, colors = ColorSource.Preset(AccentPreset.TEAL), pureBlack = false)
        rule.waitForIdle()
        assertEquals(false, observedRoles!!.dark)
        assertEquals(AccentPreset.TEAL.light.primary, observedRoles!!.action)
        assertEquals(HermesStatusRoles.Light, observedRoles!!.status)

        // Teal light -> Dynamic (SDK 35 supports dynamic color)
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic, pureBlack = false)
        rule.waitForIdle()
        assertEquals(true, observedRoles!!.dark)
        assertEquals(observedPrimary, observedRoles!!.action)
        assertEquals(HermesStatusRoles.Dark, observedRoles!!.status)

        // Dynamic -> Light (Hermes default)
        settings = AppearanceSettings(mode = ThemeMode.LIGHT, colors = ColorSource.Preset(AccentPreset.HERMES), pureBlack = false)
        rule.waitForIdle()
        assertEquals(HermesRoles.Light, observedRoles)

        // Light -> Pure Black (switch back)
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES), pureBlack = true)
        rule.waitForIdle()
        assertEquals(HermesRoles.PureBlack, observedRoles)

        // Pure Black -> Midnight (switch back)
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES), pureBlack = false)
        rule.waitForIdle()
        assertEquals(HermesRoles.Midnight, observedRoles)
    }

    @Test
    fun resolveHermesRolesRememberKeysNeverStayStaleWithSimulatedDynamicSeed() {
        val dynamicTeal = darkColorScheme(
            primary = Color(0xFF4FD8C4),
            onPrimary = Color(0xFF003731),
            background = Color(0xFF0E1513),
            surfaceContainerLow = Color(0xFF161D1B),
            surfaceContainer = Color(0xFF1A211F),
            secondaryContainer = Color(0xFF2B4D47),
            onSecondaryContainer = Color(0xFFD5F7F0),
            onSurface = Color(0xFFDEE4E1),
            onSurfaceVariant = Color(0xFFBFC9C5),
            outlineVariant = Color(0xFF3F4946),
        )
        var settings by mutableStateOf(AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES)))
        var dynamicActive by mutableStateOf(false)
        var observed: HermesRoles? = null

        rule.setContent {
            val dark = settings.isDark(systemDark = true)
            val scheme = if (dynamicActive) dynamicTeal else hermesColorScheme(settings.presetOrDefault, dark, settings.pureBlack)
            // Mirrors the exact remember key list in HermesThemeComposable.kt.
            val roles = remember(scheme, settings.colors, settings.pureBlack, dark) {
                resolveHermesRoles(scheme, settings, dark, dynamicActive = dynamicActive)
            }
            CompositionLocalProvider(LocalHermesRoles provides roles) {
                observed = LocalHermesRoles.current
            }
        }

        rule.waitForIdle()
        assertEquals(HermesRoles.Midnight, observed)

        // Switch to simulated dynamic seed
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic)
        dynamicActive = true
        rule.waitForIdle()
        assertEquals(Color(0xFF4FD8C4), observed!!.action)
        assertEquals(Color(0xFF0E1513), observed!!.background)
        assertEquals(HermesStatusRoles.Dark, observed!!.status)

        // Switch from dynamic directly to Pure Black
        dynamicActive = false
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES), pureBlack = true)
        rule.waitForIdle()
        assertEquals(HermesRoles.PureBlack, observed)

        // Switch to Blue preset then back to dynamic then back to Midnight
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.BLUE))
        rule.waitForIdle()
        assertEquals(AccentPreset.BLUE.dark.primary, observed!!.action)

        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic)
        dynamicActive = true
        rule.waitForIdle()
        assertEquals(Color(0xFF4FD8C4), observed!!.action)

        dynamicActive = false
        settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(AccentPreset.HERMES))
        rule.waitForIdle()
        assertEquals(HermesRoles.Midnight, observed)
    }

    @Composable
    private fun VisibilityComparisonCard(title: String, surfaceLabel: String, surfaceColor: Color, roles: HermesRoles) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surfaceColor, RoundedCornerShape(roles.radii.panel))
                .padding(roles.spacing.md),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
        ) {
            Text("$title · $surfaceLabel", style = roles.typography.metadata, color = roles.secondary)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("unselected-$surfaceLabel")
                    .background(surfaceColor, RoundedCornerShape(roles.radii.row))
                    .padding(roles.spacing.md),
            ) {
                Column {
                    Text("Unselected chat row", style = roles.typography.label, color = roles.text)
                    Text("Supporting text on $surfaceLabel", style = roles.typography.metadata, color = roles.secondary)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("selected-$surfaceLabel")
                    .hermesSelectedFill(selected = true, fill = roles.selectedFill, shape = RoundedCornerShape(roles.radii.row))
                    .padding(roles.spacing.md),
            ) {
                Column {
                    Text("Selected chat row (fill only)", style = roles.typography.label, color = roles.onSelectedFill)
                    Text("Supporting text on selectedFill", style = roles.typography.metadata, color = roles.selectedSupporting)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("focused-$surfaceLabel")
                    .hermesFocusRing(
                        focused = true,
                        color = roles.focusRing,
                        shape = RoundedCornerShape(roles.radii.row),
                        width = 2.dp,
                        offset = 2.dp,
                    )
                    .hermesSelectedFill(selected = true, fill = roles.selectedFill, shape = RoundedCornerShape(roles.radii.row))
                    .padding(roles.spacing.md),
            ) {
                Text("Selected + focused (2dp gap, 2dp ring)", style = roles.typography.label, color = roles.onSelectedFill)
            }
        }
    }

    @Composable
    private fun VisibilityShowcase(label: String, roles: HermesRoles) {
        CompositionLocalProvider(LocalHermesRoles provides roles) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(roles.background)
                    .padding(roles.spacing.lg),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("AUDIT · SIMULATED", style = roles.typography.metadata, color = roles.secondary)
                        Text(label, style = roles.typography.title, color = roles.text)
                    }
                    Box(
                        modifier = Modifier
                            .background(roles.status.badge, CircleShape)
                            .padding(horizontal = roles.spacing.sm, vertical = 2.dp),
                    ) {
                        Text("2", style = roles.typography.metadata, color = roles.status.onBadge)
                    }
                }
                VisibilityComparisonCard(label, "background", roles.background, roles)
                VisibilityComparisonCard(label, "sidebar", roles.sidebar, roles)
                VisibilityComparisonCard(label, "panel", roles.panel, roles)
                Button(
                    onClick = {},
                    colors = ButtonDefaults.buttonColors(containerColor = roles.action, contentColor = roles.onAction),
                    shape = RoundedCornerShape(roles.radii.panel),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(roles.controls.primary),
                ) {
                    Text("Allow once", style = roles.typography.label)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HermesStatusLabel(status = HermesStatusKind.NeedsInput)
                        HermesStatusLabel(status = HermesStatusKind.Working)
                        HermesStatusLabel(status = HermesStatusKind.ReadyForReview)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HermesStatusLabel(status = HermesStatusKind.OnHold)
                        HermesStatusLabel(status = HermesStatusKind.Error)
                    }
                }
            }
        }
    }

    private fun captureAndMeasure(fileName: String, label: String, roles: HermesRoles): Map<String, Double> {
        rule.setContent { VisibilityShowcase(label, roles) }
        rule.waitForIdle()
        val root = rule.onRoot().captureToImage().asAndroidBitmap()
        save(fileName, root)

        val ratios = linkedMapOf<String, Double>()
        listOf("background" to roles.background, "sidebar" to roles.sidebar, "panel" to roles.panel).forEach { (surfaceName, expectedSurface) ->
            val unselectedBmp = rule.onNodeWithTag("unselected-$surfaceName").captureToImage().asAndroidBitmap()
            val selectedBmp = rule.onNodeWithTag("selected-$surfaceName").captureToImage().asAndroidBitmap()
            val unselectedPx = pixelColor(unselectedBmp, 4, unselectedBmp.height / 2)
            val selectedLeftPx = pixelColor(selectedBmp, 2, selectedBmp.height / 2)
            val selectedInnerPx = pixelColor(selectedBmp, 14, selectedBmp.height / 2)

            assertEquals("$label unselected $surfaceName", expectedSurface.toArgb(), unselectedPx.toArgb())
            assertEquals("$label selected $surfaceName has no left stripe", selectedInnerPx.toArgb(), selectedLeftPx.toArgb())
            assertEquals("$label selected fill on $surfaceName", roles.selectedFill.toArgb(), selectedInnerPx.toArgb())
            assertNotEquals("$label selected distinct from $surfaceName", unselectedPx.toArgb(), selectedInnerPx.toArgb())

            ratios["selected_vs_$surfaceName"] = contrast(selectedInnerPx, unselectedPx)
            ratios["text_on_$surfaceName"] = contrast(roles.text, unselectedPx)
            ratios["secondary_on_$surfaceName"] = contrast(roles.secondary, unselectedPx)
            ratios["focusRing_vs_$surfaceName"] = contrast(roles.focusRing, unselectedPx)
        }
        ratios["text_on_selectedFill"] = contrast(roles.text, roles.selectedFill)
        ratios["secondary_on_selectedFill"] = contrast(roles.secondary, roles.selectedFill)
        ratios["focusRing_vs_selectedFill"] = contrast(roles.focusRing, roles.selectedFill)
        ratios["onAction_on_action"] = contrast(roles.onAction, roles.action)
        ratios["onBadge_on_badge"] = contrast(roles.status.onBadge, roles.status.badge)
        return ratios
    }

    @Test
    fun pureBlackSelectedVisibilityAndContrastCapture() {
        val pureBlackRatios = captureAndMeasure("pure-black-visibility", "Pure Black", HermesRoles.PureBlack)

        listOf("background" to HermesRoles.Midnight.background, "sidebar" to HermesRoles.Midnight.sidebar, "panel" to HermesRoles.Midnight.panel).forEach { (surface, midnightGround) ->
            val pbSep = pureBlackRatios.getValue("selected_vs_$surface")
            val midSep = contrast(HermesRoles.Midnight.selectedFill, midnightGround)
            assertTrue(
                "Pure Black selected separation on $surface ($pbSep) should be >= Midnight ($midSep)",
                pbSep >= midSep - 0.001,
            )
            assertTrue(
                "Pure Black text on $surface (${pureBlackRatios.getValue("text_on_$surface")}) < 4.5",
                pureBlackRatios.getValue("text_on_$surface") >= 4.5,
            )
            assertTrue(
                "Pure Black secondary on $surface (${pureBlackRatios.getValue("secondary_on_$surface")}) < 4.5",
                pureBlackRatios.getValue("secondary_on_$surface") >= 4.5,
            )
            assertTrue(
                "Pure Black focusRing on $surface (${pureBlackRatios.getValue("focusRing_vs_$surface")}) < 3.0",
                pureBlackRatios.getValue("focusRing_vs_$surface") >= 3.0,
            )
        }
        assertTrue(pureBlackRatios.getValue("text_on_selectedFill") >= 4.5)
        assertTrue(pureBlackRatios.getValue("secondary_on_selectedFill") >= 4.5)
        assertTrue(pureBlackRatios.getValue("focusRing_vs_selectedFill") >= 3.0)
        assertTrue(pureBlackRatios.getValue("onAction_on_action") >= 4.5)
        assertTrue(pureBlackRatios.getValue("onBadge_on_badge") >= 4.5)
    }

    @Test
    fun midnightSelectedVisibilityAndContrastCapture() {
        val midnightRatios = captureAndMeasure("midnight-visibility", "Midnight", HermesRoles.Midnight)
        listOf("background", "sidebar", "panel").forEach { surface ->
            assertTrue(midnightRatios.getValue("text_on_$surface") >= 4.5)
            assertTrue(midnightRatios.getValue("secondary_on_$surface") >= 4.5)
            assertTrue(midnightRatios.getValue("focusRing_vs_$surface") >= 3.0)
        }
        assertTrue(midnightRatios.getValue("text_on_selectedFill") >= 4.5)
        assertTrue(midnightRatios.getValue("secondary_on_selectedFill") >= 4.5)
        assertTrue(midnightRatios.getValue("focusRing_vs_selectedFill") >= 3.0)
        assertTrue(midnightRatios.getValue("onAction_on_action") >= 4.5)
        assertTrue(midnightRatios.getValue("onBadge_on_badge") >= 4.5)
    }
}

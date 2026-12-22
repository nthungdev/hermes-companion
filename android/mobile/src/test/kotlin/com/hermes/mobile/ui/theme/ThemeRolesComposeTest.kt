package com.hermes.mobile.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Simulated captures for all five phone palettes (light, midnight, pure black, system, and dynamic seed).
 * Screenshots are written untracked to `mobile/build/outputs/role-screenshots/`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-xhdpi")
class ThemeRolesComposeTest {
    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun RolesShowcase(paletteName: String) {
        val roles = HermesTheme.roles
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(roles.background)
                .padding(roles.spacing.lg),
            verticalArrangement = Arrangement.spacedBy(roles.spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("HERMES ROLES · SIMULATED", style = roles.typography.metadata, color = roles.secondary)
                    Text(paletteName, style = roles.typography.greeting, color = roles.text)
                }
                HermesAvatarCrop(
                    contentDescription = "Hermes settings",
                    modifier = Modifier.testTag("avatar-crop"),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp),
                contentAlignment = Alignment.Center,
            ) {
                HermesPortrait(
                    faded = true,
                    contentDescription = "Hermes placeholder portrait",
                    modifier = Modifier.size(144.dp),
                )
            }

            Button(
                onClick = {},
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                ),
                shape = RoundedCornerShape(roles.radii.panel),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(roles.controls.primary),
            ) {
                Text("Allow once", style = roles.typography.label)
            }

            Column(verticalArrangement = Arrangement.spacedBy(roles.spacing.sm)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("selected-row")
                        .hermesSelectedFill(selected = true, fill = roles.selectedFill, shape = RoundedCornerShape(roles.radii.row))
                        .padding(roles.spacing.md),
                ) {
                    Column {
                        Text("Selected chat (fill only, no stripe)", style = roles.typography.label, color = roles.onSelectedFill)
                        Text("Supporting line on selectedFill", style = roles.typography.metadata, color = roles.selectedSupporting)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .hermesFocusRing(focused = true, color = roles.focusRing, shape = RoundedCornerShape(roles.radii.row))
                        .background(roles.panel, RoundedCornerShape(roles.radii.row))
                        .padding(roles.spacing.md),
                ) {
                    Text("Focused row (2dp outer focusRing)", style = roles.typography.label, color = roles.text)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(roles.panel, RoundedCornerShape(roles.radii.panel))
                    .padding(roles.spacing.md),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Labeled status roles", style = roles.typography.label, color = roles.text)
                    Box(
                        modifier = Modifier
                            .background(roles.status.badge, CircleShape)
                            .padding(horizontal = roles.spacing.sm, vertical = 2.dp),
                    ) {
                        Text("2", style = roles.typography.metadata, color = roles.status.onBadge)
                    }
                }
                HermesStatusKind.entries.forEach { kind ->
                    HermesStatusLabel(status = kind)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(roles.sidebar, RoundedCornerShape(roles.radii.panel))
                    .padding(roles.spacing.md),
                verticalArrangement = Arrangement.spacedBy(roles.spacing.xs),
            ) {
                Text("Reading serif 17sp", style = roles.typography.reading, color = roles.text)
                Text("System sans 16sp", style = roles.typography.body, color = roles.text)
                Text("Code mono 12sp floor", style = roles.typography.code, color = roles.secondary)
                Spacer(Modifier.height(roles.spacing.xs))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        roles.spacing.xs,
                        roles.spacing.sm,
                        roles.spacing.md,
                        roles.spacing.lg,
                        roles.spacing.xl,
                        roles.spacing.xxl,
                    ).forEach { dp ->
                        Box(
                            modifier = Modifier
                                .width(dp)
                                .height(10.dp)
                                .background(roles.action, RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }
        }
    }

    private fun capture(name: String, bitmap: Bitmap) {
        val dir = listOf(File("build"), File("mobile/build")).first { it.isDirectory }.resolve("outputs/role-screenshots")
        dir.mkdirs()
        dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun verifyAndCapture(
        fileName: String,
        paletteName: String,
        settings: AppearanceSettings,
        systemNight: Boolean,
        expectedBg: Color,
        expectedSelectedFill: Color,
    ) {
        RuntimeEnvironment.setQualifiers(if (systemNight) "+night" else "+notnight")
        rule.setContent {
            HermesTheme(settings = settings) {
                RolesShowcase(paletteName)
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Hermes settings").assertIsDisplayed()
        val rootBitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        capture(fileName, rootBitmap)
        assertEquals("$fileName background", expectedBg.toArgb(), rootBitmap.getPixel(4, 4))

        // Confirm selected row has a uniform fill with no left border stripe.
        val rowBitmap = rule.onNodeWithTag("selected-row").captureToImage().asAndroidBitmap()
        val leftEdge = rowBitmap.getPixel(2, rowBitmap.height / 2)
        val innerFill = rowBitmap.getPixel(18, rowBitmap.height / 2)
        assertEquals("$fileName selected row has no left stripe", innerFill, leftEdge)
        assertEquals("$fileName selected row fill", expectedSelectedFill.toArgb(), innerFill)

        // Confirm circular avatar corners show the surrounding background, not artwork.
        val avatarBitmap = rule.onNodeWithTag("avatar-crop").captureToImage().asAndroidBitmap()
        assertEquals("$fileName avatar corner stays circular", expectedBg.toArgb(), avatarBitmap.getPixel(0, 0))
    }

    @Test
    fun lightPalette() = verifyAndCapture(
        fileName = "phone-light",
        paletteName = "Light",
        settings = AppearanceSettings(mode = ThemeMode.LIGHT),
        systemNight = true,
        expectedBg = HermesRoles.Light.background,
        expectedSelectedFill = HermesRoles.Light.selectedFill,
    )

    @Test
    fun midnightPalette() = verifyAndCapture(
        fileName = "phone-midnight",
        paletteName = "Midnight",
        settings = AppearanceSettings(mode = ThemeMode.DARK),
        systemNight = false,
        expectedBg = HermesRoles.Midnight.background,
        expectedSelectedFill = HermesRoles.Midnight.selectedFill,
    )

    @Test
    fun pureBlackPalette() = verifyAndCapture(
        fileName = "phone-pure-black",
        paletteName = "Pure Black",
        settings = AppearanceSettings(mode = ThemeMode.DARK, pureBlack = true),
        systemNight = false,
        expectedBg = HermesRoles.PureBlack.background,
        expectedSelectedFill = HermesRoles.PureBlack.selectedFill,
    )

    @Test
    fun systemPalette() = verifyAndCapture(
        fileName = "phone-system",
        paletteName = "System (Dark)",
        settings = AppearanceSettings(mode = ThemeMode.SYSTEM),
        systemNight = true,
        expectedBg = HermesRoles.Midnight.background,
        expectedSelectedFill = HermesRoles.Midnight.selectedFill,
    )

    @Test
    fun dynamicSeedPaletteKeepsStatusRolesFixed() {
        val tealSeed = darkColorScheme(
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
        val settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic)
        val roles = resolveHermesRoles(tealSeed, settings, dark = true, dynamicActive = true)
        assertEquals(HermesStatusRoles.Dark, roles.status)
        rule.setContent {
            CompositionLocalProvider(LocalHermesRoles provides roles) {
                RolesShowcase("Dynamic (#008978)")
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Hermes settings").assertIsDisplayed()
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        capture("phone-dynamic", bitmap)
        assertEquals(Color(0xFF0E1513).toArgb(), bitmap.getPixel(4, 4))
    }
}

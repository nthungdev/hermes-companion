package com.hermes.mobile.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

/**
 * Verifies [Modifier.hermesFocusRing] renders a true 2 dp transparent gap followed by a 2 dp stroke
 * across mdpi (1x), xhdpi (2x), and xxhdpi (3x) screen densities.
 * Captures go untracked to `mobile/build/outputs/focus-ring-screenshots/`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class FocusRingGeometryComposeTestBase(private val densityScale: Float, private val bucket: String) {
    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun Sample() {
        val roles = HermesTheme.roles
        Column(
            modifier = Modifier
                .background(roles.background)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Focus ring $bucket (${densityScale}x)",
                style = roles.typography.metadata,
                color = roles.secondary,
            )
            Box(
                modifier = Modifier
                    .testTag("ring-rounded")
                    .background(roles.background)
                    .padding(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 120.dp, height = 44.dp)
                        .hermesFocusRing(
                            focused = true,
                            color = roles.focusRing,
                            shape = RoundedCornerShape(14.dp),
                            width = 2.dp,
                            offset = 2.dp,
                        )
                        .background(roles.panel, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Rounded 14dp", style = roles.typography.label, color = roles.text)
                }
            }
            Box(
                modifier = Modifier
                    .testTag("ring-rect")
                    .background(roles.background)
                    .padding(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 120.dp, height = 36.dp)
                        .hermesFocusRing(
                            focused = true,
                            color = roles.focusRing,
                            shape = RectangleShape,
                            width = 2.dp,
                            offset = 2.dp,
                        )
                        .background(roles.panel, RectangleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Rectangle", style = roles.typography.label, color = roles.text)
                }
            }
            Box(
                modifier = Modifier
                    .testTag("ring-circle")
                    .background(roles.background)
                    .padding(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .hermesFocusRing(
                            focused = true,
                            color = roles.focusRing,
                            shape = CircleShape,
                            width = 2.dp,
                            offset = 2.dp,
                        )
                        .background(roles.panel, CircleShape),
                )
            }
        }
    }

    private fun colorDistSq(a: Int, b: Int): Int {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return dr * dr + dg * dg + db * db
    }

    private fun measureRay(
        bitmap: Bitmap,
        startX: Int,
        startY: Int,
        dx: Int,
        dy: Int,
        bgArgb: Int,
        ringArgb: Int,
        panelArgb: Int,
    ): Triple<Int, Int, Int> {
        fun isRing(px: Int) = colorDistSq(px, ringArgb) < colorDistSq(px, bgArgb)
        fun isPanel(px: Int) = !isRing(px) && colorDistSq(px, panelArgb) < colorDistSq(px, bgArgb)

        var x = startX
        var y = startY
        var outerBgPx = 0
        while (x in 0 until bitmap.width && y in 0 until bitmap.height && !isRing(bitmap.getPixel(x, y))) {
            outerBgPx++
            x += dx
            y += dy
        }
        var strokePx = 0
        while (x in 0 until bitmap.width && y in 0 until bitmap.height && isRing(bitmap.getPixel(x, y))) {
            strokePx++
            x += dx
            y += dy
        }
        var gapPx = 0
        while (x in 0 until bitmap.width && y in 0 until bitmap.height && !isRing(bitmap.getPixel(x, y)) && !isPanel(bitmap.getPixel(x, y))) {
            gapPx++
            x += dx
            y += dy
        }
        val actual = if (x in 0 until bitmap.width && y in 0 until bitmap.height) bitmap.getPixel(x, y) else 0
        assertEquals(
            "ray must terminate on panel fill ($bucket)",
            true,
            isPanel(actual),
        )
        return Triple(outerBgPx, strokePx, gapPx)
    }

    private fun assertRingGeometry(tag: String) {
        val expectedStrokeAndGap = (2f * densityScale).roundToInt()
        val expectedOuterPadding = (8f * densityScale).roundToInt() // 12dp padding - (2dp gap + 2dp stroke)
        val bg = HermesRoles.Midnight.background.toArgb()
        val ring = HermesRoles.Midnight.focusRing.toArgb()
        val panel = HermesRoles.Midnight.panel.toArgb()
        val bitmap = rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val midX = bitmap.width / 2
        val midY = bitmap.height / 2

        val left = measureRay(bitmap, 0, midY, 1, 0, bg, ring, panel)
        val right = measureRay(bitmap, bitmap.width - 1, midY, -1, 0, bg, ring, panel)
        val top = measureRay(bitmap, midX, 0, 0, 1, bg, ring, panel)
        val bottom = measureRay(bitmap, midX, bitmap.height - 1, 0, -1, bg, ring, panel)

        listOf("left" to left, "right" to right, "top" to top, "bottom" to bottom).forEach { (edge, measured) ->
            assertEquals("$bucket $tag $edge outer padding px (8dp)", expectedOuterPadding, measured.first)
            assertEquals("$bucket $tag $edge stroke px (2dp)", expectedStrokeAndGap, measured.second)
            assertEquals("$bucket $tag $edge gap px (2dp)", expectedStrokeAndGap, measured.third)
        }
    }

    @Test
    fun focusRingHasTrueTwoDpGapAndTwoDpStroke() {
        rule.setContent {
            HermesTheme(settings = AppearanceSettings(mode = ThemeMode.DARK)) {
                Sample()
            }
        }
        rule.waitForIdle()
        assertEquals(densityScale, rule.density.density, 0.01f)

        assertRingGeometry("ring-rounded")
        assertRingGeometry("ring-rect")
        assertRingGeometry("ring-circle")

        val capture = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = listOf(File("build"), File("mobile/build")).first { it.isDirectory }
            .resolve("outputs/focus-ring-screenshots")
        dir.mkdirs()
        dir.resolve("phone-focus-ring-$bucket.png").outputStream().use {
            capture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}

@Config(sdk = [35], qualifiers = "w240dp-h300dp-mdpi")
class FocusRingGeometryMdpiTest : FocusRingGeometryComposeTestBase(1f, "mdpi")

@Config(sdk = [35], qualifiers = "w240dp-h300dp-xhdpi")
class FocusRingGeometryXhdpiTest : FocusRingGeometryComposeTestBase(2f, "xhdpi")

@Config(sdk = [35], qualifiers = "w240dp-h300dp-xxhdpi")
class FocusRingGeometryXxhdpiTest : FocusRingGeometryComposeTestBase(3f, "xxhdpi")

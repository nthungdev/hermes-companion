package com.hermes.watch.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

/**
 * Verifies watch [Modifier.hermesFocusRing] renders a true 2 dp transparent gap followed by a 2 dp stroke
 * across xhdpi (2x) and xxhdpi (3x) round displays.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class WatchFocusRingGeometryComposeTestBase(private val densityScale: Float, private val bucket: String) {
    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun Sample() {
        val roles = HermesTheme.roles
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(roles.background)
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Text("Ring $bucket (${densityScale}x)", style = roles.typography.metadata, color = roles.secondary)
            Box(
                modifier = Modifier
                    .testTag("watch-ring-rounded")
                    .background(roles.background)
                    .padding(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 112.dp, height = 38.dp)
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
                    Text("Rounded", style = roles.typography.label, color = roles.text)
                }
            }
            Box(
                modifier = Modifier
                    .testTag("watch-ring-circle")
                    .background(roles.background)
                    .padding(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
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
        assertEquals("ray must terminate on panel fill ($bucket)", true, isPanel(actual))
        return Triple(outerBgPx, strokePx, gapPx)
    }

    private fun assertRingGeometry(tag: String) {
        val expectedStrokeAndGap = (2f * densityScale).roundToInt()
        val expectedOuterPadding = (6f * densityScale).roundToInt() // 10dp padding - (2dp gap + 2dp stroke)
        val bg = HermesRoles.Watch.background.toArgb()
        val ring = HermesRoles.Watch.focusRing.toArgb()
        val panel = HermesRoles.Watch.panel.toArgb()
        val bitmap = rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val midX = bitmap.width / 2
        val midY = bitmap.height / 2

        listOf(
            "left" to measureRay(bitmap, 0, midY, 1, 0, bg, ring, panel),
            "right" to measureRay(bitmap, bitmap.width - 1, midY, -1, 0, bg, ring, panel),
            "top" to measureRay(bitmap, midX, 0, 0, 1, bg, ring, panel),
            "bottom" to measureRay(bitmap, midX, bitmap.height - 1, 0, -1, bg, ring, panel),
        ).forEach { (edge, measured) ->
            assertEquals("$bucket $tag $edge outer padding px (6dp)", expectedOuterPadding, measured.first)
            assertEquals("$bucket $tag $edge stroke px (2dp)", expectedStrokeAndGap, measured.second)
            assertEquals("$bucket $tag $edge gap px (2dp)", expectedStrokeAndGap, measured.third)
        }
    }

    @Test
    fun focusRingHasTrueTwoDpGapAndTwoDpStroke() {
        rule.setContent {
            HermesTheme {
                AppScaffold { Sample() }
            }
        }
        rule.waitForIdle()
        assertEquals(densityScale, rule.density.density, 0.01f)

        assertRingGeometry("watch-ring-rounded")
        assertRingGeometry("watch-ring-circle")

        val capture = rule.onRoot().captureToImage().asAndroidBitmap()
        val dir = listOf(File("build"), File("app/build")).first { it.isDirectory }
            .resolve("outputs/focus-ring-screenshots")
        dir.mkdirs()
        dir.resolve("watch-focus-ring-$bucket.png").outputStream().use {
            capture.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}

@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xhdpi")
class WatchFocusRingGeometryXhdpiTest : WatchFocusRingGeometryComposeTestBase(2f, "xhdpi")

@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xxhdpi")
class WatchFocusRingGeometryXxhdpiTest : WatchFocusRingGeometryComposeTestBase(3f, "xxhdpi")

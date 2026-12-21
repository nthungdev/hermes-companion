package com.hermes.watch.ui.theme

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Simulated Wear OS design-role captures at both Pixel Watch 5 round sizes (408 px and 456 px).
 * Verifies dark-only rendering even when the system qualifier is `notnight`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class WatchRolesComposeTestBase(private val expectedPx: Int) {
    @get:Rule
    val rule = createComposeRule()

    @Composable
    private fun WatchRolesShowcase() {
        val roles = HermesTheme.roles
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(roles.background)
                .padding(horizontal = 26.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(roles.spacing.xs),
            ) {
                HermesAvatarCrop(
                    contentDescription = "Hermes watch avatar",
                    size = 24.dp,
                    modifier = Modifier.testTag("watch-avatar"),
                )
                Text("Roles ${expectedPx}px", style = roles.typography.label, color = roles.text)
                HermesPortrait(
                    faded = true,
                    contentDescription = "Hermes portrait",
                    modifier = Modifier.size(28.dp),
                )
            }
            Button(
                onClick = {},
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(roles.controls.primary),
            ) {
                Text("Allow once", style = roles.typography.label)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("watch-selected")
                    .hermesSelectedFill(selected = true, fill = roles.selectedFill, shape = RoundedCornerShape(roles.radii.row))
                    .hermesFocusRing(focused = true, color = roles.focusRing, shape = RoundedCornerShape(roles.radii.row))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    HermesStatusLabel(status = HermesStatusKind.NeedsInput)
                    HermesStatusLabel(status = HermesStatusKind.Working)
                    HermesStatusLabel(status = HermesStatusKind.ReadyForReview)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun rendersDarkRolesAndCaptures() {
        rule.setContent {
            HermesTheme {
                AppScaffold {
                    WatchRolesShowcase()
                }
            }
        }
        rule.waitForIdle()
        val root = rule.onRoot().fetchSemanticsNode().size
        assertEquals(expectedPx, root.width)
        assertEquals(expectedPx, root.height)

        rule.onNodeWithContentDescription("Hermes watch avatar").assertIsDisplayed()
        rule.onNodeWithText("Allow once").assertIsDisplayed()
        rule.onNodeWithText("NEEDS INPUT").assertIsDisplayed()
        rule.onNodeWithText("WORKING").assertIsDisplayed()
        rule.onNodeWithText("READY FOR REVIEW").assertIsDisplayed()

        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals("Wear OS stays dark", Color.Black.toArgb(), bitmap.getPixel(4, bitmap.height / 2))

        val rowBitmap = rule.onNodeWithTag("watch-selected").captureToImage().asAndroidBitmap()
        val left = rowBitmap.getPixel(2, rowBitmap.height / 2)
        val inside = rowBitmap.getPixel(10, rowBitmap.height / 2)
        assertEquals("watch selected fill has no left stripe", inside, left)
        assertEquals("watch selected fill color", HermesRoles.Watch.selectedFill.toArgb(), inside)

        val dir = listOf(File("build"), File("app/build")).first { it.isDirectory }.resolve("outputs/role-screenshots")
        dir.mkdirs()
        dir.resolve("watch-roles-${expectedPx}px.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}

@Config(sdk = [35], qualifiers = "w204dp-h204dp-round-xhdpi")
class WatchRoles408ComposeTest : WatchRolesComposeTestBase(408)

@Config(sdk = [35], qualifiers = "w228dp-h228dp-round-xhdpi")
class WatchRoles456ComposeTest : WatchRolesComposeTestBase(456)

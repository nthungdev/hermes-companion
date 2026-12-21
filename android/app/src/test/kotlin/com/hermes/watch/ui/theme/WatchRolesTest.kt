package com.hermes.watch.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class WatchRolesTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun watchRolesPassTextAndStatusContrast() {
        val r = HermesRoles.Watch
        val grounds = listOf("background" to r.background, "panel" to r.panel, "selectedFill" to r.selectedFill)
        val pairs = grounds.flatMap { (gName, bg) ->
            listOf(
                Triple("text on $gName", r.text, bg),
                Triple("secondary on $gName", r.secondary, bg),
            ) + r.status.all.map { (kind, fg) ->
                Triple("${kind.name} on $gName", fg, bg)
            }
        } + listOf(
            Triple("onAction on action", r.onAction, r.action),
            Triple("onSelectedFill on selectedFill", r.onSelectedFill, r.selectedFill),
            Triple("selectedSupporting on selectedFill", r.selectedSupporting, r.selectedFill),
            Triple("onBadge on badge", r.status.onBadge, r.status.badge),
        )
        val failures = pairs.mapNotNull { (name, fg, bg) ->
            val ratio = contrast(fg, bg)
            if (ratio < 4.5) "$name is ${"%.2f".format(ratio)}:1" else null
        }
        assertTrue("Watch contrast below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(contrast(r.focusRing, r.background) >= 3.0)
        assertTrue(contrast(r.focusRing, r.panel) >= 3.0)
    }

    @Test
    fun watchTypographyEnforcesTwelveSpFloorAndUsesSystemFamilyForReading() {
        val t = HermesRoleTypography.Watch
        t.all.forEach { style ->
            assertTrue("Expected sp units for $style", style.fontSize.isSp)
            assertTrue("Watch style below 12.sp: $style", style.fontSize.value >= 12f)
        }
        assertEquals(t.systemFamily, t.title.fontFamily)
        assertEquals(t.systemFamily, t.reading.fontFamily)
        assertEquals(t.codeFamily, t.metadata.fontFamily)
        val lifted = enforceMinTextSize(TextStyle(fontSize = 9.sp, lineHeight = 12.sp))
        assertEquals(12f, lifted.fontSize.value, 0.01f)
        assertEquals(16f, lifted.lineHeight.value, 0.01f)
    }

    @Test
    fun watchStaysDarkAndMatchesColorSchemeTokens() {
        val r = HermesRoles.Watch
        assertTrue(r.dark)
        assertEquals(Color.Black, r.background)
        assertEquals(HermesColorScheme.primary, r.action)
        assertEquals(HermesColorScheme.onPrimary, r.onAction)
        assertEquals(HermesColorScheme.surfaceContainer, r.panel)
        assertEquals(HermesColorScheme.onBackground, r.text)
        assertEquals(HermesColorScheme.onSurfaceVariant, r.secondary)
        assertEquals(48.dp, r.controls.target)
        assertEquals(48.dp, r.controls.primary)
    }

    @Test
    fun watchTokensMatchDesignTokensJson() {
        val file = listOf(
            File("../../design/tokens/hermes.tokens.json"),
            File("../design/tokens/hermes.tokens.json"),
            File("design/tokens/hermes.tokens.json"),
        ).firstOrNull { it.isFile } ?: error("Cannot locate design/tokens/hermes.tokens.json")
        val text = file.readText()
        fun extractComponents(name: String): Color {
            val pattern = "\"" + Regex.escape(name) + "\"\\s*:\\s*\\{\\s*\"\\\$value\"\\s*:\\s*\\{\\s*\"colorSpace\"\\s*:\\s*\"srgb\"\\s*,\\s*\"components\"\\s*:\\s*\\[([^\\]]+)]"
            val block = Regex(pattern).find(text) ?: error("Missing palette.$name")
            val parts = block.groupValues[1].split(',').map { it.trim().toFloat() }
            return Color(
                red = (parts[0] * 255f).roundToInt(),
                green = (parts[1] * 255f).roundToInt(),
                blue = (parts[2] * 255f).roundToInt(),
            )
        }
        val r = HermesRoles.Watch
        assertEquals(extractComponents("black"), r.background)
        assertEquals(extractComponents("graphite"), r.panel)
        assertEquals(extractComponents("white"), r.text)
        assertEquals(extractComponents("mist"), r.secondary)
        assertEquals(extractComponents("sky"), r.action)
        assertEquals(extractComponents("navy"), r.onAction)
        assertEquals(extractComponents("apricot"), r.status.needsInput)
        assertEquals(extractComponents("periwinkle"), r.status.working)
        assertEquals(extractComponents("mint"), r.status.readyForReview)
        assertEquals(extractComponents("peach"), r.status.error)
    }
}

package com.hermes.mobile.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTextScaleTest {
    @Test
    fun scalesSizeAndLineHeight() {
        val style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp).scaledBy(ChatTextSize.LARGE.scale)
        assertEquals(16.8f, style.fontSize.value, 0.01f)
        assertEquals(24f, style.lineHeight.value, 0.01f)
    }

    @Test
    fun neverGoesBelowTheTwelveSpFloor() {
        val style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp).scaledBy(ChatTextSize.SMALL.scale)
        assertEquals(12f, style.fontSize.value, 0.01f)
        assertEquals(16f, style.lineHeight.value, 0.01f)
    }

    @Test
    fun typographyHasNoTextUnderTwelveSp() {
        val t = HermesTypography
        val styles = listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall,
            t.labelLarge, t.labelMedium, t.labelSmall,
        )
        styles.forEach { assert(it.fontSize.value >= 12f) { "style under 12sp: $it" } }
    }
}

package com.hermes.mobile.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.R
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ColorSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetColorsTest {
    @Test
    fun presetsGiveHermesColorProviders() {
        AccentPreset.entries.forEach { preset ->
            assertNotNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Preset(preset)), dynamicAvailable = true))
        }
    }

    @Test
    fun wallpaperColorsUseTheGlanceDynamicDefault() {
        assertNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Dynamic), dynamicAvailable = true))
    }

    @Test
    fun wallpaperColorsFallBackToHermesBeforeAndroid12() {
        assertNotNull(widgetColorProviders(AppearanceSettings(colors = ColorSource.Dynamic), dynamicAvailable = false))
    }

    @Test
    fun hermesWidgetTextPassesContrastOnTheGlanceBackground() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val colors = widgetColorProviders(AppearanceSettings(), dynamicAvailable = false)!!
        listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).forEach { night ->
            val context = base.createConfigurationContext(
                Configuration(base.resources.configuration).apply { uiMode = Configuration.UI_MODE_TYPE_NORMAL or night },
            )
            val ground = colors.widgetBackground.getColor(context)
            listOf(
                Triple("title", colors.primary, ground),
                Triple("time", colors.onSurfaceVariant, ground),
                Triple("reply", colors.onSurface, ground),
                Triple("chip", colors.onSecondaryContainer, colors.secondaryContainer.getColor(context)),
            ).forEach { (name, color, on) ->
                val ratio = contrast(color.getColor(context), on)
                assertTrue("night=$night $name is $ratio", ratio >= 4.5)
            }
            // The widget picker preview is a static layout, so its background is a copy of the derived color.
            assertEquals(ground.toArgb(), context.getColor(R.color.widget_preview_background))
        }
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }
}

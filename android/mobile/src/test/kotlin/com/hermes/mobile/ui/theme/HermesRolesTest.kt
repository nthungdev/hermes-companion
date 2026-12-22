package com.hermes.mobile.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

class HermesRolesTest {
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private val rolePalettes = listOf(
        "Midnight" to HermesRoles.Midnight,
        "Light" to HermesRoles.Light,
        "PureBlack" to HermesRoles.PureBlack,
    )

    @Test
    fun textActionSelectionAndStatusRolesPassContrast() {
        val failures = rolePalettes.flatMap { (name, r) ->
            val grounds = listOf(
                "background" to r.background,
                "sidebar" to r.sidebar,
                "panel" to r.panel,
                "selectedFill" to r.selectedFill,
            )
            val basePairs = grounds.flatMap { (gName, bg) ->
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
            basePairs.mapNotNull { (pair, fg, bg) ->
                val ratio = contrast(fg, bg)
                if (ratio < 4.5) "$name: $pair is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Role contrast below 4.5:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun allPresetsAndSimulatedDynamicSeedsPassRoleContrast() {
        val presetRoles = AccentPreset.entries.flatMap { preset ->
            listOf(
                Triple("${preset.name} light", false, AppearanceSettings(mode = ThemeMode.LIGHT, colors = ColorSource.Preset(preset))),
                Triple("${preset.name} dark", true, AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(preset))),
                Triple("${preset.name} pureBlack", true, AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Preset(preset), pureBlack = true)),
            ).map { (name, dark, settings) ->
                val scheme = hermesColorScheme(preset, dark = dark, pureBlack = settings.pureBlack)
                name to resolveHermesRoles(scheme, settings, dark = dark, dynamicActive = false)
            }
        }
        val dynamicDark = resolveHermesRoles(
            scheme = darkColorScheme(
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
            ),
            settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic),
            dark = true,
            dynamicActive = true,
        )
        val dynamicLight = resolveHermesRoles(
            scheme = lightColorScheme(
                primary = Color(0xFF9C4128),
                onPrimary = Color(0xFFFFFFFF),
                background = Color(0xFFFFF8F6),
                surfaceContainerLow = Color(0xFFFFF1ED),
                surfaceContainer = Color(0xFFFCEAE5),
                secondaryContainer = Color(0xFFFFDBD1),
                onSecondaryContainer = Color(0xFF3B0901),
                onSurface = Color(0xFF231917),
                onSurfaceVariant = Color(0xFF53433F),
                outlineVariant = Color(0xFFD8C2BC),
            ),
            settings = AppearanceSettings(mode = ThemeMode.LIGHT, colors = ColorSource.Dynamic),
            dark = false,
            dynamicActive = true,
        )
        val all = presetRoles + listOf("Dynamic dark (#008978)" to dynamicDark, "Dynamic light (#A53F25)" to dynamicLight)
        val textFailures = all.flatMap { (name, r) ->
            val grounds = listOf("background" to r.background, "sidebar" to r.sidebar, "panel" to r.panel)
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
            pairs.mapNotNull { (pair, fg, bg) ->
                val ratio = contrast(fg, bg)
                if (ratio < 4.5) "$name: $pair is ${"%.2f".format(ratio)}:1" else null
            }
        }
        val focusFailures = all.flatMap { (name, r) ->
            listOf("background" to r.background, "sidebar" to r.sidebar, "panel" to r.panel).mapNotNull { (gName, bg) ->
                val ratio = contrast(r.focusRing, bg)
                if (ratio < 3.0) "$name: focusRing on $gName is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue(
            "Preset/dynamic text contrast below 4.5:1:\n" + textFailures.joinToString("\n"),
            textFailures.isEmpty(),
        )
        assertTrue(
            "Preset/dynamic focusRing contrast below 3:1:\n" + focusFailures.joinToString("\n"),
            focusFailures.isEmpty(),
        )
    }

    @Test
    fun focusRingPassesThreeToOneOnAllSurfaces() {
        val failures = rolePalettes.flatMap { (name, r) ->
            listOf(
                "background" to r.background,
                "sidebar" to r.sidebar,
                "panel" to r.panel,
                "selectedFill" to r.selectedFill,
            ).mapNotNull { (gName, bg) ->
                val ratio = contrast(r.focusRing, bg)
                if (ratio < 3.0) "$name: focusRing on $gName is ${"%.2f".format(ratio)}:1" else null
            }
        }
        assertTrue("Focus ring below 3:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun statusRolesExposeRequiredLabels() {
        assertEquals(
            listOf("Needs input", "Working", "Ready for review", "On hold", "Error"),
            HermesStatusKind.entries.map { it.label },
        )
    }

    @Test
    fun typographyEnforcesTwelveSpFloor() {
        HermesRoleTypography.Default.all.forEach { style ->
            assertTrue("Expected sp units for $style", style.fontSize.isSp)
            assertTrue("Style below 12.sp: $style", style.fontSize.value >= 12f)
        }
        val lifted = enforceMinTextSize(TextStyle(fontSize = 10.sp, lineHeight = 14.sp))
        assertEquals(12f, lifted.fontSize.value, 0.01f)
        assertEquals(16.8f, lifted.lineHeight.value, 0.01f)
    }

    @Test
    fun dynamicAndPresetColorsKeepStatusRolesIndependent() {
        val seeded = darkColorScheme(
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
        val dynamicDark = resolveHermesRoles(
            scheme = seeded,
            settings = AppearanceSettings(mode = ThemeMode.DARK, colors = ColorSource.Dynamic),
            dark = true,
            dynamicActive = true,
        )
        assertEquals(Color(0xFF4FD8C4), dynamicDark.action)
        assertEquals(Color(0xFF003731), dynamicDark.onAction)
        assertEquals(HermesStatusRoles.Dark, dynamicDark.status)

        val roseLightScheme = hermesColorScheme(AccentPreset.ROSE, dark = false)
        val roseLight = resolveHermesRoles(
            scheme = roseLightScheme,
            settings = AppearanceSettings(mode = ThemeMode.LIGHT, colors = ColorSource.Preset(AccentPreset.ROSE)),
            dark = false,
            dynamicActive = false,
        )
        assertEquals(roseLightScheme.primary, roseLight.action)
        assertEquals(HermesStatusRoles.Light, roseLight.status)
    }

    @Test
    fun controlTargetMeetsAndroidMinimumTouchTarget() {
        assertEquals(48.dp, HermesRoles.Midnight.controls.target)
        assertEquals(48.dp, HermesRoles.Midnight.controls.primary)
    }

    @Test
    fun tokenColorsMatchDesignTokensJson() {
        val file = listOf(
            File("../../design/tokens/hermes.tokens.json"),
            File("../design/tokens/hermes.tokens.json"),
            File("design/tokens/hermes.tokens.json"),
        ).firstOrNull { it.isFile } ?: error("Cannot locate design/tokens/hermes.tokens.json")

        val root = Json.parseToJsonElement(file.readText()).jsonObject
        val palette = root.getValue("palette").jsonObject
        fun resolveColor(group: String, key: String): Color {
            val raw = root.getValue(group).jsonObject.getValue(key).jsonObject.getValue("\$value").jsonPrimitive.content
            val target = raw.removePrefix("{palette.").removeSuffix("}")
            val comps = palette.getValue(target).jsonObject.getValue("\$value").jsonObject.getValue("components").jsonArray
            val r = (comps[0].jsonPrimitive.float * 255f).roundToInt()
            val g = (comps[1].jsonPrimitive.float * 255f).roundToInt()
            val b = (comps[2].jsonPrimitive.float * 255f).roundToInt()
            return Color(red = r, green = g, blue = b)
        }

        val midnight = HermesRoles.Midnight
        assertEquals(resolveColor("phone", "background"), midnight.background)
        assertEquals(resolveColor("phone", "sidebar"), midnight.sidebar)
        assertEquals(resolveColor("phone", "panel"), midnight.panel)
        assertEquals(resolveColor("phone", "separator"), midnight.separator)
        assertEquals(resolveColor("phone", "selection"), midnight.selectedFill)
        assertEquals(resolveColor("phone", "text"), midnight.text)
        assertEquals(resolveColor("phone", "secondary"), midnight.secondary)
        assertEquals(resolveColor("phone", "action"), midnight.action)
        assertEquals(resolveColor("phone", "onAction"), midnight.onAction)
        assertEquals(resolveColor("phone", "focus"), midnight.focusRing)
        assertEquals(resolveColor("status", "pending"), midnight.status.needsInput)
        assertEquals(resolveColor("status", "working"), midnight.status.working)
        assertEquals(resolveColor("status", "review"), midnight.status.readyForReview)
        assertEquals(resolveColor("status", "held"), midnight.status.onHold)
        assertEquals(resolveColor("status", "warning"), midnight.status.error)
        assertEquals(resolveColor("status", "badge"), midnight.status.badge)
        assertEquals(resolveColor("status", "onBadge"), midnight.status.onBadge)

        val light = HermesRoles.Light
        assertEquals(resolveColor("light", "background"), light.background)
        assertEquals(resolveColor("light", "sidebar"), light.sidebar)
        assertEquals(resolveColor("light", "panel"), light.panel)
        assertEquals(resolveColor("light", "separator"), light.separator)
        assertEquals(resolveColor("light", "selection"), light.selectedFill)
        assertEquals(resolveColor("light", "text"), light.text)
        assertEquals(resolveColor("light", "secondary"), light.secondary)
        assertEquals(resolveColor("light", "action"), light.action)
        assertEquals(resolveColor("light", "onAction"), light.onAction)
        assertEquals(resolveColor("light", "focus"), light.focusRing)
        assertEquals(resolveColor("dayStatus", "pending"), light.status.needsInput)
        assertEquals(resolveColor("dayStatus", "working"), light.status.working)
        assertEquals(resolveColor("dayStatus", "review"), light.status.readyForReview)
        assertEquals(resolveColor("dayStatus", "held"), light.status.onHold)
        assertEquals(resolveColor("dayStatus", "warning"), light.status.error)
    }
}

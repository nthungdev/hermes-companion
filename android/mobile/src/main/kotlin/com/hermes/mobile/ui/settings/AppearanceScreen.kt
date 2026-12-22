package com.hermes.mobile.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hermes.mobile.data.DevicePreferences
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.theme.AccentPreset
import com.hermes.mobile.ui.theme.AppearanceSettings
import com.hermes.mobile.ui.theme.ChatTextSize
import com.hermes.mobile.ui.theme.ColorSource
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.LocalHermesDarkTheme
import com.hermes.mobile.ui.theme.ThemeMode
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.resolveColorScheme
import com.hermes.mobile.ui.theme.supportsDynamicColor

/**
 * Appearance settings. Every control writes straight to the store and the app theme collects it, so a change
 * shows on this screen and in the chat at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    settings: AppearanceSettings,
    onModeChange: (ThemeMode) -> Unit,
    onColorsChange: (ColorSource) -> Unit,
    onPureBlackChange: (Boolean) -> Unit,
    onChatTextSizeChange: (ChatTextSize) -> Unit,
    onBack: () -> Unit,
    dynamicColorAvailable: Boolean = supportsDynamicColor,
    devicePreferences: DevicePreferences? = null,
    onBriefArtworkChange: ((BriefArtwork) -> Unit)? = null,
    onReduceMotionChange: ((Boolean) -> Unit)? = null,
    onInAppAlertsEnabledChange: ((Boolean) -> Unit)? = null,
) {
    val spacing = HermesTheme.spacing
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize().testTag("appearance-screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                // Lines up with the settings column under it, as on the Settings page.
                modifier = Modifier.readableWidth(),
                title = { Text("Appearance") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .readableWidth()
                    .padding(horizontal = spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.xl),
            ) {
            AppearancePreview()

            Section(title = "Mode") {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = settings.mode == mode,
                            onClick = { onModeChange(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                            modifier = Modifier.heightIn(min = spacing.touchTarget),
                        ) { Text(mode.label) }
                    }
                }
                if (settings.mode == ThemeMode.SYSTEM) {
                    Hint("Follows the light or dark setting of this phone.")
                }
            }

            Section(title = "Colors") {
                ColorSwatches(
                    selected = settings.colors,
                    dynamicColorAvailable = dynamicColorAvailable,
                    pureBlack = settings.pureBlack,
                    onSelect = onColorsChange,
                )
                Hint(
                    if (settings.colors == ColorSource.Dynamic) {
                        "Colors come from your wallpaper. Status colors stay fixed."
                    } else {
                        "Status colors stay fixed, so a status always reads the same."
                    },
                )
            }

            Section(title = "Background") {
                val darkActive = LocalHermesDarkTheme.current
                SwitchRow(
                    title = "Pure black",
                    detail = if (darkActive) "Black background in dark mode." else "Applies in dark mode only.",
                    checked = settings.pureBlack,
                    onCheckedChange = onPureBlackChange,
                )
            }

            Section(title = "Chat text size") {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ChatTextSize.entries.forEachIndexed { index, size ->
                        SegmentedButton(
                            selected = settings.chatTextSize == size,
                            onClick = { onChatTextSizeChange(size) },
                            shape = SegmentedButtonDefaults.itemShape(index, ChatTextSize.entries.size),
                            modifier = Modifier.heightIn(min = spacing.touchTarget),
                        ) { Text(size.label) }
                    }
                }
                Hint("Changes chat messages only. The system font size still applies on top.")
            }

            if (
                devicePreferences != null &&
                (onBriefArtworkChange != null || onReduceMotionChange != null || onInAppAlertsEnabledChange != null)
            ) {
                if (onBriefArtworkChange != null) {
                    Section(
                        title = "Brief artwork",
                        subtitle = "Display choice stored on this phone only. Never sent to your gateway.",
                    ) {
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            BriefArtwork.entries.forEachIndexed { index, artwork ->
                                SegmentedButton(
                                    selected = devicePreferences.briefArtwork == artwork,
                                    onClick = { onBriefArtworkChange(artwork) },
                                    shape = SegmentedButtonDefaults.itemShape(index, BriefArtwork.entries.size),
                                    modifier = Modifier
                                        .heightIn(min = spacing.touchTarget)
                                        .testTag("appearance-artwork-${artwork.name.lowercase()}"),
                                ) { Text(artwork.label) }
                            }
                        }
                        Hint("Applies to verified routine brief messages only.")
                    }
                }
                if (onInAppAlertsEnabledChange != null || onReduceMotionChange != null) {
                    Section(
                        title = "Device preferences",
                        subtitle = "Local to this phone.",
                    ) {
                        onInAppAlertsEnabledChange?.let { onChange ->
                            SwitchRow(
                                title = "In-app alerts",
                                detail = "Show in-app banners for actionable requests. Foreground service and Android notifications stay active.",
                                checked = devicePreferences.inAppAlertsEnabled,
                                onCheckedChange = onChange,
                                modifier = Modifier.testTag("appearance-in-app-alerts"),
                            )
                        }
                        onReduceMotionChange?.let { onChange ->
                            SwitchRow(
                                title = "Reduce motion",
                                detail = "Minimize animations and transitions across chats, tasks, and alerts.",
                                checked = devicePreferences.reduceMotion,
                                onCheckedChange = onChange,
                                modifier = Modifier.testTag("appearance-reduce-motion"),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.size(spacing.lg))
        }
        }
    }
}

/** A live sample: one exchange at the chosen chat size, and a Needs you chip next to the accent. */
@Composable
private fun AppearancePreview() {
    val spacing = HermesTheme.spacing
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(top = spacing.sm).testTag("appearance-preview"),
    ) {
        Column(modifier = Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.widthIn(max = 280.dp),
                ) {
                    Text(
                        "Is the backup done?",
                        style = MaterialTheme.typography.bodyMedium.forChat(),
                        modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm),
                    )
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Text(
                    "It finished at 02:14. One folder needs your approval to prune.",
                    style = MaterialTheme.typography.bodyMedium.forChat(),
                    modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm).testTag("appearance-preview-reply"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                NeedsYouChip()
                Text(
                    "Review",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun NeedsYouChip() {
    val status = HermesTheme.statusColors.needsYou
    Row(
        modifier = Modifier
            .background(status.fill, MaterialTheme.shapes.small)
            .padding(horizontal = HermesTheme.spacing.sm, vertical = HermesTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HermesTheme.spacing.xs),
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = status.text, modifier = Modifier.size(16.dp))
        Text("Needs you", style = MaterialTheme.typography.labelMedium, color = status.text)
    }
}

private data class Swatch(val source: ColorSource, val label: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSwatches(
    selected: ColorSource,
    dynamicColorAvailable: Boolean,
    pureBlack: Boolean,
    onSelect: (ColorSource) -> Unit,
) {
    val context = LocalContext.current
    val dark = LocalHermesDarkTheme.current
    val swatches = buildList {
        add(Swatch(ColorSource.Preset(AccentPreset.HERMES), AccentPreset.HERMES.label))
        if (dynamicColorAvailable) add(Swatch(ColorSource.Dynamic, "Wallpaper"))
        AccentPreset.entries.filter { it != AccentPreset.HERMES }.forEach { add(Swatch(ColorSource.Preset(it), it.label)) }
    }
    val swatchColors = remember(context, dark, pureBlack, dynamicColorAvailable) {
        swatches.associate { swatch ->
            swatch.source to resolveColorScheme(context, AppearanceSettings(colors = swatch.source, pureBlack = pureBlack), dark).primary
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(HermesTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(HermesTheme.spacing.sm),
    ) {
        swatches.forEach { swatch ->
            val isSelected = swatch.source == selected
            SwatchItem(
                label = swatch.label,
                color = swatchColors.getValue(swatch.source),
                selected = isSelected,
                isDynamic = swatch.source == ColorSource.Dynamic,
                onClick = { onSelect(swatch.source) },
            )
        }
    }
}

@Composable
private fun SwatchItem(label: String, color: Color, selected: Boolean, isDynamic: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .widthIn(min = 64.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = HermesTheme.spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(HermesTheme.spacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(HermesTheme.spacing.touchTarget)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) scheme.onSurface else scheme.outline,
                    shape = CircleShape,
                )
                .padding(if (selected) 5.dp else 3.dp)
                .background(color, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val contentColor = scheme.surface
            when {
                selected -> Icon(Icons.Filled.Check, contentDescription = null, tint = contentColor, modifier = Modifier.size(20.dp))
                isDynamic -> Icon(Icons.Filled.Wallpaper, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
            }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
        )
    }
}

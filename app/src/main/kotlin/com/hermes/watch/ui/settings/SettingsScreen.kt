package com.hermes.watch.ui.settings

import com.hermes.watch.ui.common.widened
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.SwitchButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.data.SpeechRate
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.roundSafeItem

object SettingsTags {
    const val HEADER = "settings_header"
    const val URL = "settings_url"
    const val TOKEN = "settings_token"
    const val TICKET = "settings_ticket"
    const val MODEL = "settings_model"
    const val VOICE = "settings_voice"
    const val SPEED = "settings_speed"
    const val AUTO_LISTEN = "settings_auto_listen"
    const val HEALTH = "settings_health"
}

data class SettingsActions(
    val onEditUrl: () -> Unit = {},
    val onEditToken: () -> Unit = {},
    val onEditTicket: () -> Unit = {},
    val onPickModel: () -> Unit = {},
    val onPickVoice: () -> Unit = {},
    val onSpeedDown: () -> Unit = {},
    val onSpeedUp: () -> Unit = {},
    val onAutoListen: (Boolean) -> Unit = {},
    val onDemoMode: (Boolean) -> Unit = {},
    val onHealthCheck: () -> Unit = {},
)

@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions) {
    val s = state.settings
    ScreenList { spec ->
        item {
            ListHeader(modifier = Modifier.testTag(SettingsTags.HEADER), transformation = SurfaceTransformation(spec)) {
                Text("Settings")
            }
        }
        state.message?.let { message ->
            item {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        item {
            SettingButton(spec, "Gateway URL", s.gatewayUrl.ifBlank { "Not set" }, SettingsTags.URL, actions.onEditUrl)
        }
        item {
            FilledTonalButton(
                onClick = actions.onEditToken,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.TOKEN),
                transformation = SurfaceTransformation(spec),
                contentPadding = ButtonDefaults.ContentPadding.widened(4.dp),
                icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                secondaryLabel = { Text(if (state.hasToken) "Saved (encrypted)" else "Not set", maxLines = 1) },
                label = { Text("Auth token", maxLines = 1) },
            )
        }
        item {
            SettingButton(spec, "Ticket endpoint", s.ticketEndpoint ?: "Off (header auth)", SettingsTags.TICKET, actions.onEditTicket)
        }
        item {
            SettingButton(spec, "Model", s.modelOverride ?: "Server default", SettingsTags.MODEL, actions.onPickModel)
        }
        item {
            SettingButton(spec, "Voice", s.ttsVoice ?: "System default", SettingsTags.VOICE, actions.onPickVoice)
        }
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.roundSafeItem(this, spec).testTag(SettingsTags.SPEED),
            ) {
                FilledTonalIconButton(onClick = actions.onSpeedDown, enabled = s.ttsSpeed > SpeechRate.STEPS.first()) {
                    Text("−")
                }
                Text("Speed ${SpeechRate.label(s.ttsSpeed)}", style = MaterialTheme.typography.labelMedium)
                FilledTonalIconButton(onClick = actions.onSpeedUp, enabled = s.ttsSpeed < SpeechRate.STEPS.last()) {
                    Text("+")
                }
            }
        }
        item {
            SwitchButton(
                checked = s.autoListen,
                onCheckedChange = actions.onAutoListen,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.AUTO_LISTEN),
                transformation = SurfaceTransformation(spec),
                contentPadding = SwitchButtonDefaults.ContentPadding.widened(4.dp),
                secondaryLabel = { Text("After replies", maxLines = 1) },
                label = { Text("Auto-listen", maxLines = 1) },
            )
        }
        item {
            SwitchButton(
                checked = s.demoMode,
                onCheckedChange = actions.onDemoMode,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                contentPadding = SwitchButtonDefaults.ContentPadding.widened(4.dp),
                secondaryLabel = { Text("Scripted gateway", maxLines = 1) },
                label = { Text("Demo mode", maxLines = 1) },
            )
        }
        item {
            Button(
                onClick = actions.onHealthCheck,
                enabled = !state.testing,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.HEALTH),
                transformation = SurfaceTransformation(spec),
                contentPadding = ButtonDefaults.ContentPadding.widened(4.dp),
                label = { Text(if (state.testing) "Testing…" else "Test connection", maxLines = 1) },
            )
        }
        state.health?.let { health ->
            item {
                Card(
                    onClick = actions.onHealthCheck,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) {
                    Text(
                        if (health.ok) "Healthy" else "Failed",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (health.ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                    )
                    health.mode?.let { Text("Mode: ${it.name.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall) }
                    health.latencyMs?.let { Text("Latency: $it ms", style = MaterialTheme.typography.bodySmall) }
                    health.serverVersion?.let { Text("Version: $it", style = MaterialTheme.typography.bodySmall) }
                    Text(health.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope.SettingButton(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    label: String,
    value: String,
    tag: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(tag),
        transformation = SurfaceTransformation(spec),
        contentPadding = ButtonDefaults.ContentPadding.widened(4.dp),
        secondaryLabel = { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        label = { Text(label, maxLines = 1) },
    )
}

/** Single-choice list used for the model and voice pickers. The first entry means "use the default". */
@Composable
fun ChoiceScreen(
    title: String,
    defaultLabel: String,
    options: List<Pair<String, String>>,
    selected: String?,
    loading: Boolean,
    onSelect: (String?) -> Unit,
) {
    ScreenList { spec ->
        item { ListHeader(transformation = SurfaceTransformation(spec)) { Text(title) } }
        item { ChoiceButton(spec, defaultLabel, selected == null) { onSelect(null) } }
        if (loading && options.isEmpty()) {
            item { Text("Loading…", textAlign = TextAlign.Center, modifier = Modifier.roundSafeItem(this, spec)) }
        }
        items(options, key = { it.first }) { (value, label) ->
            ChoiceButton(spec, label, selected == value) { onSelect(value) }
        }
    }
}

@Composable
private fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope.ChoiceButton(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
        transformation = SurfaceTransformation(spec),
        contentPadding = ButtonDefaults.ContentPadding.widened(4.dp),
        icon = if (isSelected) {
            { Icon(Icons.Filled.Check, contentDescription = "Selected") }
        } else {
            null
        },
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}

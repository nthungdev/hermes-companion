package com.hermes.watch.ui.settings

import com.hermes.watch.ui.common.widened
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.SwitchButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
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
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.data.SpeechRate
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeHorizontalPadding
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.theme.HermesTheme
import com.hermes.watch.ui.theme.hermesSelectedFill

object SettingsTags {
    const val HEADER = "settings_header"
    const val LINK_PHONE = "settings_link_phone"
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
    val onLinkPhone: () -> Unit = {},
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
    val buttonPadding = ButtonDefaults.ContentPadding.widened(4.dp)
    val switchPadding = SwitchButtonDefaults.ContentPadding.widened(4.dp)
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(
                modifier = Modifier.testTag(SettingsTags.HEADER),
                transformation = rememberSurfaceTransformation(spec),
            ) {
                Text("Settings")
            }
        }
        state.message?.let { message ->
            item(key = "message", contentType = "message") {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        item(key = "link_phone", contentType = "action_button") {
            Button(
                onClick = actions.onLinkPhone,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.LINK_PHONE),
                transformation = rememberSurfaceTransformation(spec),
                contentPadding = buttonPadding,
                icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                secondaryLabel = { Text("Sync from companion app", maxLines = 1) },
                label = { Text("Link from phone", maxLines = 1) },
            )
        }
        item(key = "url", contentType = "setting_button") {
            SettingButton(spec, "Gateway URL", s.gatewayUrl.ifBlank { "Not set" }, SettingsTags.URL, buttonPadding, actions.onEditUrl)
        }
        item(key = "token", contentType = "setting_button") {
            FilledTonalButton(
                onClick = actions.onEditToken,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.TOKEN),
                transformation = rememberSurfaceTransformation(spec),
                contentPadding = buttonPadding,
                icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                secondaryLabel = { Text(if (state.hasToken) "Saved (encrypted)" else "Not set", maxLines = 1) },
                label = { Text("Auth token", maxLines = 1) },
            )
        }
        item(key = "ticket", contentType = "setting_button") {
            SettingButton(spec, "Ticket endpoint", s.ticketEndpoint ?: "Off (header auth)", SettingsTags.TICKET, buttonPadding, actions.onEditTicket)
        }
        item(key = "model", contentType = "setting_button") {
            SettingButton(spec, "Model", s.modelOverride ?: "Server default", SettingsTags.MODEL, buttonPadding, actions.onPickModel)
        }
        item(key = "voice", contentType = "setting_button") {
            SettingButton(spec, "Voice", s.ttsVoice ?: "System default", SettingsTags.VOICE, buttonPadding, actions.onPickVoice)
        }
        item(key = "speed", contentType = "speed_row") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.roundSafeItem(this, spec).testTag(SettingsTags.SPEED),
            ) {
                FilledTonalIconButton(
                    onClick = actions.onSpeedDown,
                    enabled = s.ttsSpeed > SpeechRate.STEPS.first(),
                    modifier = Modifier.sizeIn(minWidth = HermesTheme.roles.controls.target, minHeight = HermesTheme.roles.controls.target),
                ) {
                    Text("−")
                }
                Text("Speed ${SpeechRate.label(s.ttsSpeed)}", style = MaterialTheme.typography.labelMedium)
                FilledTonalIconButton(
                    onClick = actions.onSpeedUp,
                    enabled = s.ttsSpeed < SpeechRate.STEPS.last(),
                    modifier = Modifier.sizeIn(minWidth = HermesTheme.roles.controls.target, minHeight = HermesTheme.roles.controls.target),
                ) {
                    Text("+")
                }
            }
        }
        item(key = "auto_listen", contentType = "switch_button") {
            SwitchButton(
                checked = s.autoListen,
                onCheckedChange = actions.onAutoListen,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.AUTO_LISTEN),
                transformation = rememberSurfaceTransformation(spec),
                contentPadding = switchPadding,
                secondaryLabel = { Text("After replies", maxLines = 1) },
                label = { Text("Auto-listen", maxLines = 1) },
            )
        }
        item(key = "demo_mode", contentType = "switch_button") {
            SwitchButton(
                checked = s.demoMode,
                onCheckedChange = actions.onDemoMode,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                contentPadding = switchPadding,
                secondaryLabel = { Text("Scripted gateway", maxLines = 1) },
                label = { Text("Demo mode", maxLines = 1) },
            )
        }
        item(key = "health_button", contentType = "action_button") {
            Button(
                onClick = actions.onHealthCheck,
                enabled = !state.testing,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(SettingsTags.HEALTH),
                transformation = rememberSurfaceTransformation(spec),
                contentPadding = buttonPadding,
                label = { Text(if (state.testing) "Testing…" else "Test connection", maxLines = 1) },
            )
        }
        state.health?.let { health ->
            item(key = "health_card", contentType = "health_card") {
                Card(
                    onClick = actions.onHealthCheck,
                    // Inset like the other text items: its lines reach the edge near the bottom of the circle.
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).roundSafeHorizontalPadding(),
                    transformation = rememberSurfaceTransformation(spec),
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
                    health.warning?.let {
                        // Centered so its long lines stay inside the round screen near the bottom edge.
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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
    contentPadding: PaddingValues,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(tag),
        transformation = rememberSurfaceTransformation(spec),
        contentPadding = contentPadding,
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
    val buttonPadding = ButtonDefaults.ContentPadding.widened(4.dp)
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) { Text(title) }
        }
        item(key = "default_choice", contentType = "choice") {
            ChoiceButton(spec, defaultLabel, selected == null, buttonPadding) { onSelect(null) }
        }
        if (loading && options.isEmpty()) {
            item(key = "loading", contentType = "message") {
                Text("Loading…", textAlign = TextAlign.Center, modifier = Modifier.roundSafeItem(this, spec))
            }
        }
        items(options, key = { it.first }, contentType = { "choice" }) { (value, label) ->
            ChoiceButton(spec, label, selected == value, buttonPadding) { onSelect(value) }
        }
    }
}

@Composable
private fun androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope.ChoiceButton(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    label: String,
    isSelected: Boolean,
    contentPadding: PaddingValues,
    onClick: () -> Unit,
) {
    val roles = HermesTheme.roles
    FilledTonalButton(
        onClick = onClick,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (isSelected) roles.selectedFill else roles.panel.copy(alpha = 0.72f),
            contentColor = if (isSelected) roles.onSelectedFill else roles.text,
            iconColor = roles.action,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = roles.controls.primary)
            .transformedHeight(this, spec)
            .hermesSelectedFill(isSelected, roles.selectedFill, RoundedCornerShape(roles.radii.row)),
        transformation = rememberSurfaceTransformation(spec),
        contentPadding = contentPadding,
        icon = if (isSelected) {
            { Icon(Icons.Filled.Check, contentDescription = "Selected") }
        } else {
            null
        },
        label = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    )
}

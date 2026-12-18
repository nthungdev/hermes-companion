package com.hermes.mobile.ui.settings

import androidx.compose.foundation.clickable
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import com.hermes.mobile.BuildConfig
import com.hermes.mobile.ui.CompanionUiState
import com.hermes.mobile.ui.adaptive.ReadableWidth
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.outlinedButtonColorsOn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hermes.mobile.auth.NativeSignInStatus

/** Two columns of settings from this width: Profiles on the left, the other sections on the right. */
private val TwoColumnMinWidth: Dp = 1040.dp

/** Two readable columns, the gap between them and the side padding, centered on very wide windows. */
private val TwoColumnMaxWidth: Dp = ReadableWidth.Form * 2 + 24.dp + 32.dp

/**
 * Settings: Profiles, Watch, Appearance, Notifications and About. Every control from the former Watch & Setup
 * tab lives here. The content keeps a readable width: one centered column on phones and unfolded foldables,
 * and two columns on wide tablets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: CompanionUiState,
    onProfileNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onTicketEndpointChange: (String) -> Unit,
    onSelectProfile: (String) -> Unit,
    onNewProfile: () -> Unit,
    onSaveProfile: () -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDemoModeChange: (Boolean) -> Unit,
    onAutoReadRepliesChange: (Boolean) -> Unit = {},
    onLoadModels: () -> Unit,
    onNewQuickPromptChange: (String) -> Unit,
    onAddQuickPrompt: () -> Unit,
    onRemoveQuickPrompt: (String) -> Unit,
    onResetQuickPrompts: () -> Unit,
    onSyncQuickPrompts: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onTestConnection: () -> Unit,
    onRefreshWatches: () -> Unit,
    onSyncToWatch: () -> Unit,
    onSignInWithHermes: () -> Unit = {},
    onSignOutOfHermes: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenNotificationSettings: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val openNotificationSettings: () -> Unit = onOpenNotificationSettings ?: {
        runCatching {
            context.startActivity(
                Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        Unit
    }
    val spacing = HermesTheme.spacing

    val profiles: @Composable () -> Unit = {
        ProfilesSection(
            state = state,
            onProfileNameChange = onProfileNameChange,
            onUrlChange = onUrlChange,
            onTokenChange = onTokenChange,
            onModelChange = onModelChange,
            onTicketEndpointChange = onTicketEndpointChange,
            onSelectProfile = onSelectProfile,
            onNewProfile = onNewProfile,
            onSaveProfile = onSaveProfile,
            onDeleteProfile = onDeleteProfile,
            onDemoModeChange = onDemoModeChange,
            onLoadModels = onLoadModels,
            onOpenQrScanner = onOpenQrScanner,
            onTestConnection = onTestConnection,
            onSignInWithHermes = onSignInWithHermes,
            onSignOutOfHermes = onSignOutOfHermes,
        )
    }
    val others: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xl)) {
            WatchSection(
                state = state,
                onNewQuickPromptChange = onNewQuickPromptChange,
                onAddQuickPrompt = onAddQuickPrompt,
                onRemoveQuickPrompt = onRemoveQuickPrompt,
                onResetQuickPrompts = onResetQuickPrompts,
                onSyncQuickPrompts = onSyncQuickPrompts,
                onRefreshWatches = onRefreshWatches,
                onSyncToWatch = onSyncToWatch,
            )
            Section(title = "Appearance") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    NavigationRow(
                        icon = Icons.Filled.Palette,
                        title = "Appearance",
                        detail = "Light or dark, colors, chat text size.",
                        onClick = onOpenAppearance,
                        modifier = Modifier.testTag("open-appearance"),
                    )
                }
            }
            Section(title = "Notifications") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    NavigationRow(
                        icon = Icons.Filled.Notifications,
                        title = "Notification settings",
                        detail = "Reply and approval alerts, in Android settings.",
                        onClick = openNotificationSettings,
                    )
                    HorizontalDivider()
                    SwitchRow(
                        title = "Auto-read replies",
                        detail = "Read completed Hermes replies aloud in Chat using text-to-speech.",
                        checked = state.autoReadReplies,
                        onCheckedChange = onAutoReadRepliesChange,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            Section(title = "About") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hermes for Android", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().testTag("settings-screen")) {
        val twoColumns = maxWidth >= TwoColumnMinWidth
        val columnWidth = if (twoColumns) TwoColumnMaxWidth else ReadableWidth.Form
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                // The title lines up with the section column under it.
                modifier = Modifier.readableWidth(columnWidth).testTag("settings-title-bar"),
                title = { Text("Settings") },
                actions = {
                    TextButton(onClick = onOpenQrScanner) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Scan QR")
                    }
                },
            )

            Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .readableWidth(columnWidth)
                        .padding(horizontal = spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(spacing.xl),
                ) {
                    state.qrPrefilledBanner?.let { banner ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                            modifier = Modifier.readableWidth(ReadableWidth.Form),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(banner, style = MaterialTheme.typography.bodyMedium)
                                Button(
                                    onClick = onSyncToWatch,
                                    enabled = !state.syncing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                                    Spacer(Modifier.size(6.dp))
                                    Text(if (state.syncing) "Sending..." else "Sync to Watch")
                                }
                            }
                        }
                    }
                    if (twoColumns) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.xl)) {
                            Box(modifier = Modifier.weight(1f).widthIn(max = ReadableWidth.Form)) { profiles() }
                            Box(modifier = Modifier.weight(1f).widthIn(max = ReadableWidth.Form)) { others() }
                        }
                    } else {
                        profiles()
                        others()
                    }
                    Spacer(Modifier.height(spacing.lg))
                }
            }
        }
    }
}

@Composable
private fun NavigationRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .then(modifier),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfilesSection(
    state: CompanionUiState,
    onProfileNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onTicketEndpointChange: (String) -> Unit,
    onSelectProfile: (String) -> Unit,
    onNewProfile: () -> Unit,
    onSaveProfile: () -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDemoModeChange: (Boolean) -> Unit,
    onLoadModels: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onTestConnection: () -> Unit,
    onSignInWithHermes: () -> Unit,
    onSignOutOfHermes: () -> Unit,
) {
    // Saved, so a fold, rotation or resize keeps the token visibility and the advanced fields open.
    var showToken by rememberSaveable { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    Section(title = "Profiles") {
        Card(modifier = Modifier.fillMaxWidth()) {
            SwitchRow(
                title = "Demo mode",
                detail = "Use an in-app scripted gateway for offline testing and demos.",
                checked = state.demoMode,
                onCheckedChange = onDemoModeChange,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Gateway profiles", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onNewProfile) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("New")
                    }
                }

                if (state.profiles.isEmpty()) {
                    Text(
                        "No saved profiles yet. Scan a QR code or enter your gateway URL below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        state.profiles.forEach { profile ->
                            val selected = profile.id == state.editingProfileId
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectProfile(profile.id) },
                                label = { Text(profile.name) },
                                trailingIcon = if (state.profiles.size > 1) {
                                    {
                                        IconButton(
                                            onClick = { onDeleteProfile(profile.id) },
                                            modifier = Modifier.size(18.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                contentDescription = "Delete ${profile.name}",
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = state.profileName,
                    onValueChange = onProfileNameChange,
                    label = { Text("Profile name") },
                    placeholder = { Text("Homelab") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = state.url,
                    onValueChange = onUrlChange,
                    label = { Text("Gateway URL") },
                    placeholder = { Text("https://hermes-api.example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (state.showNativeSignIn) {
                    NativeSignInSection(
                        status = state.nativeSignIn,
                        message = state.nativeSignInMessage,
                        onSignIn = onSignInWithHermes,
                        onSignOut = onSignOutOfHermes,
                    )
                }

                OutlinedTextField(
                    value = state.token,
                    onValueChange = onTokenChange,
                    label = { Text(if (state.showNativeSignIn) "API key (optional)" else "API Token") },
                    placeholder = {
                        Text(if (state.hasSavedToken) "Saved (leave blank to keep)" else "Paste Hermes API token")
                    },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(if (showToken) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (showAdvanced) "Hide model & ticket settings" else "Model & ticket settings",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(vertical = 4.dp),
                    )
                    TextButton(onClick = onOpenQrScanner) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("QR / Link")
                    }
                }

                if (showAdvanced) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Runtime models", style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = onLoadModels, enabled = !state.loadingModels) {
                            Text(if (state.loadingModels) "Fetching..." else "Fetch models")
                        }
                    }
                    if (state.availableModels.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = state.model.isBlank(),
                                onClick = { onModelChange("") },
                                label = { Text("Server default") },
                            )
                            state.availableModels.forEach { modelId ->
                                FilterChip(
                                    selected = state.model == modelId,
                                    onClick = { onModelChange(modelId) },
                                    label = { Text(modelId) },
                                )
                            }
                        }
                    }
                    state.modelError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = state.model,
                        onValueChange = onModelChange,
                        label = { Text("Model override") },
                        placeholder = { Text("Server default") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.ticketEndpoint,
                        onValueChange = onTicketEndpointChange,
                        label = { Text("Ticket endpoint") },
                        placeholder = { Text("/api/auth/ws-ticket") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                state.validationError?.let { error ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onSaveProfile,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Save")
                    }
                    OutlinedButton(
                        onClick = onTestConnection,
                        enabled = !state.testing,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(if (state.testing) "Testing..." else "Test")
                    }
                }

                state.health?.let { health ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (health.ok) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (health.ok) "Connected" else "Connection failed",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            health.mode?.let { Text("Mode: ${it.name.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall) }
                            health.latencyMs?.let { Text("Latency: $it ms", style = MaterialTheme.typography.bodySmall) }
                            health.serverVersion?.let { Text("Version: $it", style = MaterialTheme.typography.bodySmall) }
                            Text(health.message, style = MaterialTheme.typography.bodySmall)
                            health.warning?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchSection(
    state: CompanionUiState,
    onNewQuickPromptChange: (String) -> Unit,
    onAddQuickPrompt: () -> Unit,
    onRemoveQuickPrompt: (String) -> Unit,
    onResetQuickPrompts: () -> Unit,
    onSyncQuickPrompts: () -> Unit,
    onRefreshWatches: () -> Unit,
    onSyncToWatch: () -> Unit,
) {
    Section(title = "Watch") {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Watch sync", style = MaterialTheme.typography.titleMedium)
                        val watchSummary = when {
                            state.loadingWatches -> "Checking connected watches..."
                            state.watches.isEmpty() -> "No watch connected"
                            else -> state.watches.joinToString { w ->
                                if (w.isNearby) "${w.displayName} (nearby)" else w.displayName
                            }
                        }
                        Text(
                            watchSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onRefreshWatches, enabled = !state.loadingWatches) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh watches")
                    }
                }

                Button(
                    onClick = onSyncToWatch,
                    enabled = !state.syncing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(if (state.syncing) "Sending..." else "Sync to Watch")
                }

                state.syncStatus?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Watch quick prompts", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = onResetQuickPrompts) {
                        Text("Reset")
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.quickPrompts.forEach { prompt ->
                        InputChip(
                            selected = false,
                            onClick = {},
                            label = { Text(prompt) },
                            trailingIcon = {
                                IconButton(
                                    onClick = { onRemoveQuickPrompt(prompt) },
                                    modifier = Modifier.size(18.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = "Remove $prompt",
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.newQuickPrompt,
                        onValueChange = onNewQuickPromptChange,
                        label = { Text("Add quick prompt") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = onAddQuickPrompt,
                        enabled = state.newQuickPrompt.isNotBlank(),
                    ) {
                        Text("Add")
                    }
                }

                OutlinedButton(
                    onClick = onSyncQuickPrompts,
                    enabled = !state.syncingPrompts,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (state.syncingPrompts) "Syncing prompts..." else "Sync prompts to Watch")
                }

                state.promptsSyncStatus?.let { status ->
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun NativeSignInSection(
    status: NativeSignInStatus,
    message: String?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    val container = when (status) {
        NativeSignInStatus.SignInRequired -> MaterialTheme.colorScheme.errorContainer
        NativeSignInStatus.SignedIn -> MaterialTheme.colorScheme.secondaryContainer
        NativeSignInStatus.SignedOut -> MaterialTheme.colorScheme.surfaceVariant
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("native-sign-in"),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val (title, detail) = when (status) {
                NativeSignInStatus.SignedOut ->
                    "Hermes sign-in" to "Sign in with your gateway account in the browser. No token to paste."
                NativeSignInStatus.SignedIn ->
                    "Signed in with Hermes" to "Chat connects with this sign-in on this phone."
                NativeSignInStatus.SignInRequired ->
                    "Session ended" to "The gateway ended this session, for example after a restart. Sign in again to reconnect."
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall)
            when (status) {
                NativeSignInStatus.SignedIn -> OutlinedButton(
                    onClick = onSignOut,
                    colors = outlinedButtonColorsOn(container),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Sign out")
                }
                else -> Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (status == NativeSignInStatus.SignInRequired) "Sign in again" else "Sign in with Hermes")
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

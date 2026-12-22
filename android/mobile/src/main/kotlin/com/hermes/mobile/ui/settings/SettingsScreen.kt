package com.hermes.mobile.ui.settings

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hermes.mobile.BuildConfig
import com.hermes.mobile.auth.NativeSignInStatus
import com.hermes.mobile.data.DevicePreferences
import com.hermes.mobile.sync.WatchSyncOutcome
import com.hermes.mobile.ui.CompanionUiState
import com.hermes.mobile.ui.adaptive.ReadableWidth
import com.hermes.mobile.ui.adaptive.readableWidth
import com.hermes.mobile.ui.chat.BriefArtwork
import com.hermes.mobile.ui.theme.HermesStatusKind
import com.hermes.mobile.ui.theme.HermesStatusLabel
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.hermesSelectedFill
import com.hermes.mobile.ui.theme.outlinedButtonColorsOn

/** Two columns of settings from this width: Profiles on the left, the other sections on the right. */
private val TwoColumnMinWidth: Dp = 1040.dp

/** Two readable columns, the gap between them and the side padding, centered on very wide windows. */
private val TwoColumnMaxWidth: Dp = ReadableWidth.Form * 2 + 24.dp + 32.dp

/**
 * Settings separates three concerns clearly:
 * 1. Gateway credentials and connection check (Profiles)
 * 2. Supported agent options supplied by the gateway (runtime model override, ticket endpoint)
 * 3. Local device preferences (Appearance, optional Brief artwork / In-app alerts / Reduce motion, Notifications)
 *
 * Plus Wear OS pairing with explicit destination watch selection and honest sync outcomes.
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
    onSelectWatch: (String) -> Unit = {},
    devicePreferences: DevicePreferences = state.devicePreferences,
    onBriefArtworkChange: ((BriefArtwork) -> Unit)? = null,
    onReduceMotionChange: ((Boolean) -> Unit)? = null,
    onInAppAlertsEnabledChange: ((Boolean) -> Unit)? = null,
    reduceMotion: Boolean = devicePreferences.reduceMotion,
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
    val hasLocalPreferenceCallbacks = onBriefArtworkChange != null ||
        onReduceMotionChange != null ||
        onInAppAlertsEnabledChange != null

    val profiles: @Composable () -> Unit = {
        ProfilesSection(
            state = state,
            reduceMotion = reduceMotion,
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
                reduceMotion = reduceMotion,
                onSelectWatch = onSelectWatch,
                onNewQuickPromptChange = onNewQuickPromptChange,
                onAddQuickPrompt = onAddQuickPrompt,
                onRemoveQuickPrompt = onRemoveQuickPrompt,
                onResetQuickPrompts = onResetQuickPrompts,
                onSyncQuickPrompts = onSyncQuickPrompts,
                onRefreshWatches = onRefreshWatches,
                onSyncToWatch = onSyncToWatch,
            )
            Section(
                title = "Appearance",
                subtitle = "Stored on this phone only. Never sent to your gateway.",
            ) {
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
            if (hasLocalPreferenceCallbacks) {
                DevicePreferencesSection(
                    preferences = devicePreferences,
                    onBriefArtworkChange = onBriefArtworkChange,
                    onInAppAlertsEnabledChange = onInAppAlertsEnabledChange,
                    onReduceMotionChange = onReduceMotionChange,
                )
            }
            Section(
                title = "Notifications",
                subtitle = "Local alerts and voice readout on this phone.",
            ) {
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
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize().testTag("settings-screen"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val twoColumns = maxWidth >= TwoColumnMinWidth
            val columnWidth = if (twoColumns) TwoColumnMaxWidth else ReadableWidth.Form
            Column(modifier = Modifier.fillMaxSize()) {
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    // The title lines up with the section column under it.
                    modifier = Modifier.readableWidth(columnWidth).testTag("settings-title-bar"),
                    title = { Text("Settings") },
                    actions = {
                        TextButton(
                            onClick = onOpenQrScanner,
                            modifier = Modifier.heightIn(min = spacing.touchTarget),
                        ) {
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
                            QrImportedBanner(
                                banner = banner,
                                host = state.editedHost,
                                watchSyncBlocked = state.isWatchSyncBlockedByNativeGrant,
                                syncing = state.syncing,
                                onSyncToWatch = onSyncToWatch,
                            )
                        }
                        if (twoColumns) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.xl),
                            ) {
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
}

@Composable
private fun QrImportedBanner(
    banner: String,
    host: String?,
    watchSyncBlocked: Boolean,
    syncing: Boolean,
    onSyncToWatch: () -> Unit,
) {
    val roles = HermesTheme.roles
    val spacing = HermesTheme.spacing
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier
            .readableWidth(ReadableWidth.Form)
            .testTag("qr-imported-banner"),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            host?.let {
                Text(
                    "TARGET HOST: $it",
                    style = roles.typography.metadata,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Text(
                banner,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            if (watchSyncBlocked) {
                Text(
                    "Add a static API token before syncing to your watch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Button(
                onClick = onSyncToWatch,
                enabled = !syncing && !watchSyncBlocked,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = spacing.touchTarget),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                Spacer(Modifier.size(6.dp))
                Text(if (syncing) "Sending..." else "Sync to Watch")
            }
        }
    }
}

@Composable
private fun DevicePreferencesSection(
    preferences: DevicePreferences,
    onBriefArtworkChange: ((BriefArtwork) -> Unit)?,
    onInAppAlertsEnabledChange: ((Boolean) -> Unit)?,
    onReduceMotionChange: ((Boolean) -> Unit)?,
) {
    val spacing = HermesTheme.spacing
    Section(
        title = "Device preferences",
        subtitle = "Stored on this phone only. Separate from gateway credentials and server options.",
        modifier = Modifier.testTag("device-preferences-section"),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                onBriefArtworkChange?.let { onChange ->
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        Text("Brief artwork", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            BriefArtwork.entries.forEachIndexed { index, artwork ->
                                SegmentedButton(
                                    selected = preferences.briefArtwork == artwork,
                                    onClick = { onChange(artwork) },
                                    shape = SegmentedButtonDefaults.itemShape(index, BriefArtwork.entries.size),
                                    modifier = Modifier
                                        .heightIn(min = spacing.touchTarget)
                                        .testTag("settings-artwork-${artwork.name.lowercase()}"),
                                ) { Text(artwork.label) }
                            }
                        }
                        Hint("Applies locally to verified morning brief messages.")
                    }
                }
                if (onBriefArtworkChange != null && (onInAppAlertsEnabledChange != null || onReduceMotionChange != null)) {
                    HorizontalDivider()
                }
                onInAppAlertsEnabledChange?.let { onChange ->
                    SwitchRow(
                        title = "In-app alerts",
                        detail = "Show banners for actionable requests inside the app. Foreground service and system notifications stay active.",
                        checked = preferences.inAppAlertsEnabled,
                        onCheckedChange = onChange,
                        modifier = Modifier.testTag("settings-in-app-alerts"),
                    )
                }
                if (onInAppAlertsEnabledChange != null && onReduceMotionChange != null) {
                    HorizontalDivider()
                }
                onReduceMotionChange?.let { onChange ->
                    SwitchRow(
                        title = "Reduce motion",
                        detail = "Minimize animations and transitions across chats, tasks, and alerts.",
                        checked = preferences.reduceMotion,
                        onCheckedChange = onChange,
                        modifier = Modifier.testTag("settings-reduce-motion"),
                    )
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
    reduceMotion: Boolean,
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
    val roles = HermesTheme.roles
    val spacing = HermesTheme.spacing

    Section(
        title = "Profiles",
        subtitle = "Gateway credentials and connection settings.",
    ) {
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
                    TextButton(
                        onClick = onNewProfile,
                        modifier = Modifier.heightIn(min = spacing.touchTarget),
                    ) {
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
                            val active = profile.id == state.activeProfileId
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectProfile(profile.id) },
                                label = {
                                    Text(if (active && state.profiles.size > 1) "${profile.name} · Active" else profile.name)
                                },
                                modifier = Modifier.semantics {
                                    stateDescription = buildString {
                                        append(if (selected) "Editing" else "Not editing")
                                        if (active) append(", active gateway")
                                    }
                                },
                                trailingIcon = if (state.profiles.size > 1) {
                                    {
                                        IconButton(
                                            onClick = { onDeleteProfile(profile.id) },
                                            modifier = Modifier.size(24.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.DeleteOutline,
                                                contentDescription = "Delete ${profile.name}",
                                                modifier = Modifier.size(16.dp),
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

                // Clear credential summary separated from agent options and local preferences.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile-auth-summary"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "CREDENTIALS",
                        style = roles.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    when (state.nativeSignIn) {
                        NativeSignInStatus.SignInRequired ->
                            HermesStatusLabel(HermesStatusKind.Error, text = state.editingAuthSummary)
                        NativeSignInStatus.SignedIn ->
                            HermesStatusLabel(HermesStatusKind.ReadyForReview, text = state.editingAuthSummary)
                        NativeSignInStatus.SignedOut ->
                            Text(
                                state.editingAuthSummary,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
                            .clickable(role = Role.Button) { showAdvanced = !showAdvanced }
                            .heightIn(min = spacing.touchTarget)
                            .padding(vertical = 12.dp),
                    )
                    TextButton(
                        onClick = onOpenQrScanner,
                        modifier = Modifier.heightIn(min = spacing.touchTarget),
                    ) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("QR / Link")
                    }
                }

                if (showAdvanced) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent-options-panel"),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "SUPPORTED AGENT OPTIONS",
                                    style = roles.typography.metadata,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Hint("Supplied by this gateway. Separate from local device preferences.")
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Runtime models", style = MaterialTheme.typography.labelMedium)
                                TextButton(
                                    onClick = onLoadModels,
                                    enabled = !state.loadingModels,
                                    modifier = Modifier.heightIn(min = spacing.touchTarget),
                                ) {
                                    Text(if (state.loadingModels) "Fetching..." else "Fetch models")
                                }
                            }
                            if (state.loadingModels && !reduceMotion) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                    }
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
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = spacing.touchTarget),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Save")
                    }
                    OutlinedButton(
                        onClick = onTestConnection,
                        enabled = !state.testing,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = spacing.touchTarget),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(if (state.testing) "Testing..." else "Test")
                    }
                }

                if (state.testing && !reduceMotion) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile-health-card"),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HermesStatusLabel(
                                status = if (health.ok) HermesStatusKind.ReadyForReview else HermesStatusKind.Error,
                                text = if (health.ok) "Connected" else "Connection failed",
                            )
                            health.mode?.let {
                                Text("Mode: ${it.name.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall)
                            }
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
    reduceMotion: Boolean,
    onSelectWatch: (String) -> Unit,
    onNewQuickPromptChange: (String) -> Unit,
    onAddQuickPrompt: () -> Unit,
    onRemoveQuickPrompt: (String) -> Unit,
    onResetQuickPrompts: () -> Unit,
    onSyncQuickPrompts: () -> Unit,
    onRefreshWatches: () -> Unit,
    onSyncToWatch: () -> Unit,
) {
    val roles = HermesTheme.roles
    val spacing = HermesTheme.spacing
    val watchSyncBlocked = state.isWatchSyncBlockedByNativeGrant

    Section(
        title = "Watch",
        subtitle = "Wear OS pairing and token configuration sync.",
    ) {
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
                            state.watches.size == 1 -> {
                                val w = state.watches.single()
                                if (w.isNearby) "${w.displayName} (nearby)" else w.displayName
                            }
                            else -> state.selectedWatch?.let { w ->
                                val suffix = if (w.isNearby) " (nearby)" else ""
                                "Destination: ${w.displayName}$suffix"
                            } ?: "${state.watches.size} watches connected · Select one"
                        }
                        Text(
                            watchSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onRefreshWatches,
                        enabled = !state.loadingWatches,
                        modifier = Modifier.size(spacing.touchTarget),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh watches")
                    }
                }

                if (state.loadingWatches && !reduceMotion) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (!state.loadingWatches && state.watches.isEmpty()) {
                    SettingsStatusBanner(
                        status = HermesStatusKind.OnHold,
                        label = "No watch connected",
                        message = "Check that your watch is paired, nearby, and running Companion.",
                        modifier = Modifier.testTag("watch-empty-banner"),
                    )
                }

                if (state.watches.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .testTag("watch-picker"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (state.watches.size > 1) {
                            Text(
                                "DESTINATION WATCH",
                                style = roles.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.watches.forEach { watch ->
                            val isSelected = state.selectedWatch?.id == watch.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = spacing.touchTarget)
                                    .hermesSelectedFill(selected = isSelected, fill = roles.selectedFill)
                                    .selectable(
                                        selected = isSelected,
                                        onClick = { onSelectWatch(watch.id) },
                                        role = Role.RadioButton,
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("watch-node-${watch.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null,
                                )
                                Icon(
                                    Icons.Filled.Watch,
                                    contentDescription = null,
                                    tint = if (isSelected) roles.onSelectedFill else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        watch.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isSelected) roles.onSelectedFill else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        if (watch.isNearby) "Nearby · Paired" else "Paired",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSelected) roles.selectedSupporting else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                if (watchSyncBlocked) {
                    SettingsStatusBanner(
                        status = HermesStatusKind.NeedsInput,
                        label = "Token profile required",
                        message = "Watch sync requires a token profile. The watch cannot accept the phone's browser sign-in.",
                        modifier = Modifier.testTag("watch-native-grant-warning"),
                    )
                } else if (state.selectedWatch != null && state.editedHost != null) {
                    val target = state.selectedWatch!!
                    val tokenLabel = if (state.hasStaticTokenConfigured) "API token · Hidden" else "No token"
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                "SYNC SUMMARY",
                                style = roles.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "${target.displayName} receives ${state.editedHost}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                if (state.nativeSignIn == NativeSignInStatus.SignedIn) {
                                    "$tokenLabel (browser sign-in is not sent)"
                                } else {
                                    tokenLabel
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Button(
                    onClick = onSyncToWatch,
                    enabled = !state.syncing && !watchSyncBlocked,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.touchTarget)
                        .testTag("sync-to-watch-button"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(if (state.syncing) "Sending..." else "Sync to Watch")
                }

                state.syncStatus?.let { status ->
                    val (kind, label, isError) = outcomePresentation(state.syncOutcome)
                    SettingsStatusBanner(
                        status = kind,
                        label = label,
                        message = status,
                        isError = isError,
                        modifier = Modifier.testTag("watch-sync-status"),
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Watch quick prompts", style = MaterialTheme.typography.titleSmall)
                    TextButton(
                        onClick = onResetQuickPrompts,
                        modifier = Modifier.heightIn(min = spacing.touchTarget),
                    ) {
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
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.Close,
                                        contentDescription = "Remove $prompt",
                                        modifier = Modifier.size(16.dp),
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
                        modifier = Modifier.heightIn(min = spacing.touchTarget),
                    ) {
                        Text("Add")
                    }
                }

                OutlinedButton(
                    onClick = onSyncQuickPrompts,
                    enabled = !state.syncingPrompts,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.touchTarget),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (state.syncingPrompts) "Syncing prompts..." else "Sync prompts to Watch")
                }

                state.promptsSyncStatus?.let { status ->
                    val (kind, label, isError) = outcomePresentation(state.promptsSyncOutcome)
                    SettingsStatusBanner(
                        status = kind,
                        label = label,
                        message = status,
                        isError = isError,
                        modifier = Modifier.testTag("prompts-sync-status"),
                    )
                }
            }
        }
    }
}

private fun outcomePresentation(outcome: WatchSyncOutcome): Triple<HermesStatusKind, String, Boolean> =
    when (outcome) {
        WatchSyncOutcome.Idle -> Triple(HermesStatusKind.OnHold, "Status", false)
        is WatchSyncOutcome.Sending -> Triple(HermesStatusKind.Working, "Sending", false)
        is WatchSyncOutcome.SentAwaitingConfirmation ->
            Triple(HermesStatusKind.Working, "Waiting for watch", false)
        is WatchSyncOutcome.Accepted -> Triple(HermesStatusKind.ReadyForReview, "Confirmed", false)
        is WatchSyncOutcome.Disconnected -> Triple(HermesStatusKind.OnHold, "Disconnected", true)
        is WatchSyncOutcome.SelectionRequired -> Triple(HermesStatusKind.NeedsInput, "Select watch", true)
        is WatchSyncOutcome.Rejected -> Triple(HermesStatusKind.Error, "Rejected", true)
        is WatchSyncOutcome.Failed -> Triple(HermesStatusKind.Error, "Sync failed", true)
    }

@Composable
private fun NativeSignInSection(
    status: NativeSignInStatus,
    message: String?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    val spacing = HermesTheme.spacing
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
                    "Signed in with Hermes" to "Chat connects with this sign-in on this phone. Separate from any API key."
                NativeSignInStatus.SignInRequired ->
                    "Session ended" to "The gateway ended this session. Your chats stay on this device. Sign in again to reconnect. A saved API key is not used as a fallback."
            }
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall)
            when (status) {
                NativeSignInStatus.SignedIn -> OutlinedButton(
                    onClick = onSignOut,
                    colors = outlinedButtonColorsOn(container),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.touchTarget),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Sign out")
                }
                NativeSignInStatus.SignInRequired -> {
                    Button(
                        onClick = onSignIn,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = spacing.touchTarget),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Sign in again")
                    }
                    OutlinedButton(
                        onClick = onSignOut,
                        colors = outlinedButtonColorsOn(container),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = spacing.touchTarget),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Sign out")
                    }
                }
                NativeSignInStatus.SignedOut -> Button(
                    onClick = onSignIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.touchTarget),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Sign in with Hermes")
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

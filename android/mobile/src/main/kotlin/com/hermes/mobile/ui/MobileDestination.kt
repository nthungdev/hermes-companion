package com.hermes.mobile.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Primary workspace destinations, in navigation order. History lives in the drawer or sidebar,
 * and Settings/Setup is reached from the avatar control so primary navigation stays focused.
 */
enum class MobileDestination(
    val label: String,
    val selectedIcon: ImageVector,
    val icon: ImageVector,
) {
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat),
    TASKS("Tasks", Icons.Filled.Checklist, Icons.Outlined.Checklist),
}

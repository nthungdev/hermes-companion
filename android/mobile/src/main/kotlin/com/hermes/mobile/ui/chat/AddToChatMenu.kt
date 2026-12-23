package com.hermes.mobile.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesRoles

/**
 * Leading composer button and menu serving as the extension point for Assignment J's Add-to-chat tools.
 * Renders quick prompts plus only the caller-verified [options]; never fabricates unsupported tools.
 */
@Composable
internal fun AddToChatButton(
    enabled: Boolean,
    quickPrompts: List<String>,
    options: List<AddToChatOption>,
    roles: HermesRoles,
    onInsertPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val hasContent = quickPrompts.isNotEmpty() || options.isNotEmpty()
    Box(modifier = modifier) {
        IconButton(
            onClick = { expanded = true },
            enabled = enabled && hasContent,
            modifier = Modifier
                .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                .testTag("composer-add-button"),
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = "Add to chat",
                tint = if (enabled && hasContent) roles.secondary else roles.secondary.copy(alpha = 0.45f),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.testTag("add-to-chat-menu"),
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column(modifier = Modifier.padding(vertical = if (option.supportingText == null) 0.dp else roles.spacing.sm)) {
                            Text(text = option.label, style = roles.typography.label, color = roles.text)
                            option.supportingText?.takeIf { it.isNotBlank() }?.let { sub ->
                                Text(text = sub, style = roles.typography.metadata, color = roles.secondary)
                            }
                        }
                    },
                    leadingIcon = option.icon?.let { icon ->
                        { Icon(imageVector = icon, contentDescription = null, tint = roles.secondary) }
                    },
                    enabled = option.enabled,
                    modifier = Modifier.testTag("add-option-${option.id}"),
                    onClick = {
                        expanded = false
                        option.onSelect()
                    },
                )
            }
            if (options.isNotEmpty() && quickPrompts.isNotEmpty()) {
                HorizontalDivider(color = roles.separator)
            }
            quickPrompts.forEach { prompt ->
                DropdownMenuItem(
                    text = { Text(text = prompt, style = roles.typography.label, color = roles.text) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = roles.secondary,
                        )
                    },
                    onClick = {
                        expanded = false
                        onInsertPrompt(prompt)
                    },
                )
            }
        }
    }
}

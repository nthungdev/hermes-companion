package com.hermes.watch.ui.prompts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.itemsIndexed
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesTheme

/** Canned prompts plus free text entry (dictation, keyboard or handwriting through RemoteInput). */
@Composable
fun QuickPromptsScreen(
    prompts: List<String>,
    onSend: (String) -> Unit,
    onTypeOrDictate: () -> Unit,
    onEdit: () -> Unit,
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val promptKeys = remember(prompts) { promptItemKeys(prompts) }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) {
                Text("Quick prompts", style = roles.typography.label, color = roles.text)
            }
        }
        item(key = "type_or_dictate", contentType = "button") {
            Button(
                onClick = onTypeOrDictate,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Create, contentDescription = null) },
                label = { Text("Type or dictate", style = roles.typography.label) },
            )
        }
        itemsIndexed(
            items = prompts,
            key = { index, _ -> promptKeys[index] },
            contentType = { _, _ -> "prompt" },
        ) { _, prompt ->
            FilledTonalButton(
                onClick = { onSend(prompt) },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = roles.panel,
                    contentColor = roles.text,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                label = { Text(prompt, style = roles.typography.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item(key = "edit_prompts", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onEdit,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                label = { Text("Edit prompts", style = roles.typography.label) },
            )
        }
    }
}

/** Tap a prompt to rewrite it, long press to delete it. */
@Composable
fun EditPromptsScreen(
    prompts: List<String>,
    onEditPrompt: (Int) -> Unit,
    onDeletePrompt: (Int) -> Unit,
    onAdd: () -> Unit,
    onReset: () -> Unit,
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val promptKeys = remember(prompts) { promptItemKeys(prompts) }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) {
                Text("Edit prompts", style = roles.typography.label, color = roles.text)
            }
        }
        item(key = "hint", contentType = "hint") {
            Text(
                "Tap to edit, hold to delete",
                style = roles.typography.code,
                color = roles.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.roundSafeItem(this, spec),
            )
        }
        itemsIndexed(
            items = prompts,
            key = { index, _ -> promptKeys[index] },
            contentType = { _, _ -> "prompt" },
        ) { index, prompt ->
            FilledTonalButton(
                onClick = { onEditPrompt(index) },
                onLongClick = { onDeletePrompt(index) },
                onLongClickLabel = "Delete",
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = roles.panel,
                    contentColor = roles.text,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                label = { Text(prompt, style = roles.typography.label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item(key = "add_prompt", contentType = "button") {
            Button(
                onClick = onAdd,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                label = { Text("Add prompt", style = roles.typography.label) },
            )
        }
        item(key = "reset_defaults", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onReset,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                label = { Text("Reset defaults", style = roles.typography.label) },
            )
        }
    }
}

internal fun promptItemKeys(prompts: List<String>): List<String> {
    val seen = HashMap<String, Int>(prompts.size)
    return prompts.map { prompt ->
        val occurrence = seen.getOrDefault(prompt, 0)
        seen[prompt] = occurrence + 1
        "$prompt#$occurrence"
    }
}

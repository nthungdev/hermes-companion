package com.hermes.watch.ui.prompts

import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation

/** Canned prompts plus free text entry (dictation, keyboard or handwriting through RemoteInput). */
@Composable
fun QuickPromptsScreen(
    prompts: List<String>,
    onSend: (String) -> Unit,
    onTypeOrDictate: () -> Unit,
    onEdit: () -> Unit,
) {
    val promptKeys = remember(prompts) { promptItemKeys(prompts) }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) { Text("Quick prompts") }
        }
        item(key = "type_or_dictate", contentType = "button") {
            Button(
                onClick = onTypeOrDictate,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Create, contentDescription = null) },
                label = { Text("Type or dictate") },
            )
        }
        itemsIndexed(
            items = prompts,
            key = { index, _ -> promptKeys[index] },
            contentType = { _, _ -> "prompt" },
        ) { _, prompt ->
            FilledTonalButton(
                onClick = { onSend(prompt) },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                label = { Text(prompt, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item(key = "edit_prompts", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                label = { Text("Edit prompts") },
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
    val promptKeys = remember(prompts) { promptItemKeys(prompts) }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) { Text("Edit prompts") }
        }
        item(key = "hint", contentType = "hint") {
            Text(
                "Tap to edit, hold to delete",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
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
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                label = { Text(prompt, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item(key = "add_prompt", contentType = "button") {
            Button(
                onClick = onAdd,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                label = { Text("Add prompt") },
            )
        }
        item(key = "reset_defaults", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                label = { Text("Reset defaults") },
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

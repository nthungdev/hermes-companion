package com.hermes.watch.ui.prompts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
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
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList

/** Canned prompts plus free text entry (dictation, keyboard or handwriting through RemoteInput). */
@Composable
fun QuickPromptsScreen(
    prompts: List<String>,
    onSend: (String) -> Unit,
    onTypeOrDictate: () -> Unit,
    onEdit: () -> Unit,
) {
    ScreenList { spec ->
        item { ListHeader(transformation = SurfaceTransformation(spec)) { Text("Quick prompts") } }
        item {
            Button(
                onClick = onTypeOrDictate,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Create, contentDescription = null) },
                label = { Text("Type or dictate") },
            )
        }
        itemsIndexed(prompts) { _, prompt ->
            FilledTonalButton(
                onClick = { onSend(prompt) },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text(prompt, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item {
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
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
    ScreenList { spec ->
        item { ListHeader(transformation = SurfaceTransformation(spec)) { Text("Edit prompts") } }
        item {
            Text(
                "Tap to edit, hold to delete",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        itemsIndexed(prompts) { index, prompt ->
            FilledTonalButton(
                onClick = { onEditPrompt(index) },
                onLongClick = { onDeletePrompt(index) },
                onLongClickLabel = "Delete",
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text(prompt, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            )
        }
        item {
            Button(
                onClick = onAdd,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                label = { Text("Add prompt") },
            )
        }
        item {
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                label = { Text("Reset defaults") },
            )
        }
    }
}

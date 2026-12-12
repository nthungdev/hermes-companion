package com.hermes.watch.ui.configure

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList

/** Asks before an external link or app replaces the gateway. Shows the host, never the token. */
@Composable
fun ConfirmConfigScreen(host: String, hasToken: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit) {
    ScreenList { spec ->
        item { ListHeader(transformation = SurfaceTransformation(spec)) { Text("Use this gateway?") } }
        item {
            Text(
                host,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("configure_host"),
            )
        }
        item {
            Text(
                if (hasToken) "Includes a new token" else "Keeps the current token",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag("configure_save"),
                transformation = SurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Check, contentDescription = null) },
                label = { Text("Save") },
            )
        }
        item {
            FilledTonalButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                label = { Text("Cancel") },
            )
        }
    }
}

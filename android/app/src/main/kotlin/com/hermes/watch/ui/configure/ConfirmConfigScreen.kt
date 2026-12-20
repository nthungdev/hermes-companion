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
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation

/**
 * Asks before an external link or app changes the gateway. Shows the full origin (so an https to
 * http downgrade or a port change is visible) and where the token goes for WebSocket tickets.
 * Never shows the token itself.
 */
@Composable
fun ConfirmConfigScreen(
    origin: String,
    ticketEndpoint: String?,
    hasToken: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) { Text("Use this gateway?") }
        }
        item(key = "origin", contentType = "origin") {
            Text(
                origin,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("configure_origin"),
            )
        }
        if (origin.startsWith("http://")) {
            item(key = "http_warning", contentType = "warning") {
                Text(
                    "Unencrypted http",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item(key = "ticket", contentType = "body") {
            Text(
                "Ticket: " + (ticketEndpoint?.let { ticketLabel(origin, it) } ?: "none (header auth)"),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("configure_ticket"),
            )
        }
        item(key = "token_note", contentType = "body") {
            Text(
                if (hasToken) "Includes a new token" else "Keeps the current token",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item(key = "save", contentType = "button") {
            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag("configure_save"),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Check, contentDescription = null) },
                label = { Text("Save") },
            )
        }
        item(key = "cancel", contentType = "tonal_button") {
            FilledTonalButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                label = { Text("Cancel") },
            )
        }
    }
}

/** Shows a ticket endpoint as origin plus path so the user sees which server receives the token. */
internal fun ticketLabel(origin: String, ticketEndpoint: String): String =
    if (ticketEndpoint.startsWith("/")) origin + ticketEndpoint else ticketEndpoint

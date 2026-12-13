package com.hermes.watch.ui.sessions

import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList

@Composable
fun SessionsScreen(
    state: SessionsUiState,
    onOpen: (String) -> Unit,
    onRefresh: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    ScreenList { spec ->
        item {
            ListHeader(transformation = SurfaceTransformation(spec)) { Text("Recent sessions") }
        }
        if (state.loading && state.sessions.isEmpty()) {
            item { Text("Loading…", textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
        }
        state.message?.let { message ->
            item {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        items(state.sessions, key = { it.id }) { session ->
            FilledTonalButton(
                onClick = { onOpen(session.id) },
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                secondaryLabel = {
                    val time = session.updatedAtEpochMs?.let {
                        DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString()
                    }
                    Text(listOfNotNull(time, session.preview).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                label = { Text(session.title ?: "Untitled session", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
        item {
            CompactButton(
                onClick = onRefresh,
                colors = ButtonDefaults.filledTonalButtonColors(),
                transformation = SurfaceTransformation(spec),
            ) { Text("Refresh") }
        }
    }
}

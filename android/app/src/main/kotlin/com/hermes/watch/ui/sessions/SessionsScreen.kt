package com.hermes.watch.ui.sessions

import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesTheme

@Composable
fun SessionsScreen(
    state: SessionsUiState,
    onOpen: (String) -> Unit,
    onRefresh: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    ScreenList { spec ->
        item {
            ListHeader(transformation = SurfaceTransformation(spec)) {
                Text("Recent sessions", style = roles.typography.label, color = roles.text)
            }
        }
        if (state.loading && state.sessions.isEmpty()) {
            item {
                Text(
                    "Loading…",
                    style = roles.typography.body,
                    color = roles.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        state.message?.let { message ->
            item {
                Text(
                    message,
                    style = roles.typography.code,
                    color = roles.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        items(state.sessions, key = { it.id }) { session ->
            FilledTonalButton(
                onClick = { onOpen(session.id) },
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = roles.panel,
                    contentColor = roles.text,
                    secondaryContentColor = roles.secondary,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                secondaryLabel = {
                    val time = session.updatedAtEpochMs?.let {
                        DateUtils.getRelativeTimeSpanString(it, now, DateUtils.MINUTE_IN_MILLIS).toString()
                    }
                    Text(
                        listOfNotNull(time, session.preview).joinToString(" · "),
                        style = roles.typography.metadata,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                label = {
                    Text(
                        session.title ?: "Untitled session",
                        style = roles.typography.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
        item {
            OutlinedButton(
                onClick = onRefresh,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
                label = { Text("Refresh", style = roles.typography.label, maxLines = 1) },
            )
        }
    }
}

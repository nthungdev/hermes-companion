package com.hermes.watch.ui.sessions

import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesTheme

@Composable
fun SessionsScreen(
    state: SessionsUiState,
    onOpen: (String) -> Unit,
    onRefresh: () -> Unit,
    now: Long? = null,
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val effectiveNow = remember(now, state.sessions) { now ?: System.currentTimeMillis() }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(transformation = rememberSurfaceTransformation(spec)) {
                Text("Recent sessions", style = roles.typography.label, color = roles.text)
            }
        }
        if (state.loading && state.sessions.isEmpty()) {
            item(key = "loading", contentType = "status") {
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
            item(key = "message", contentType = "status") {
                Text(
                    message,
                    style = roles.typography.code,
                    color = roles.secondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.roundSafeItem(this, spec),
                )
            }
        }
        items(state.sessions, key = { it.id }, contentType = { "session" }) { session ->
            val subtitle = remember(session.updatedAtEpochMs, session.preview, effectiveNow) {
                val time = session.updatedAtEpochMs?.let {
                    DateUtils.getRelativeTimeSpanString(it, effectiveNow, DateUtils.MINUTE_IN_MILLIS).toString()
                }
                listOfNotNull(time, session.preview).joinToString(" · ")
            }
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
                transformation = rememberSurfaceTransformation(spec),
                secondaryLabel = {
                    Text(
                        subtitle,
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
        item(key = "refresh", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onRefresh,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec),
                transformation = rememberSurfaceTransformation(spec),
                label = { Text("Refresh", style = roles.typography.label, maxLines = 1) },
            )
        }
    }
}

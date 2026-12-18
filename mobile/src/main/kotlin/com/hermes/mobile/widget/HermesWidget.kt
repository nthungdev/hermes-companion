package com.hermes.mobile.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.hermes.mobile.HermesMobileApp
import com.hermes.mobile.R
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.launch.LaunchRoutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * Home-screen widget with the latest reply and quick-prompt chips. It is declared for the home screen
 * only, so it never appears on the lock screen.
 */
class HermesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(COMPACT, WIDE))

    /**
     * Reads the first state before composing, then keeps collecting inside the session. Glance calls
     * this once per session, and an update for a session that is still open only recomposes it, so a
     * state read once here would miss a reply that lands while the session is open.
     */
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as HermesMobileApp).container
        val states = WidgetStateMapper.states(container.configStore.settings, container.history, container.configStore::readToken)
        val initial = states.first()
        val colors = widgetColorProviders(container.appearance.settings.first())
        provideContent {
            if (colors == null) {
                GlanceTheme { LiveWidgetContent(states, initial) }
            } else {
                GlanceTheme(colors = colors) { LiveWidgetContent(states, initial) }
            }
        }
    }

    companion object {
        private val COMPACT = DpSize(180.dp, 110.dp)
        private val WIDE = DpSize(270.dp, 110.dp)
    }
}

private fun routeAction(context: Context, request: LaunchRequest): Action =
    actionStartActivity(LaunchRoutes.intent(context, request).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** Shows [initial] at once and each later state from [states]. */
@Composable
internal fun LiveWidgetContent(states: Flow<WidgetState>, initial: WidgetState) {
    WidgetContent(liveWidgetState(states, initial))
}

/**
 * The latest of [initial] and the states that follow it, collected for as long as the session lasts.
 * A failed read ends the collection and keeps the last state; the next widget update starts again.
 */
@Composable
internal fun liveWidgetState(states: Flow<WidgetState>, initial: WidgetState): WidgetState {
    val safe = remember(states) { states.catch { } }
    val state by safe.collectAsState(initial)
    return state
}

@Composable
private fun WidgetContent(state: WidgetState) {
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 270.dp
    val colors = GlanceTheme.colors
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(colors.widgetBackground)
            .cornerRadius(24.dp)
            .padding(12.dp),
    ) {
        when (state) {
            WidgetState.NoProfile -> Body(
                title = context.getString(R.string.widget_title),
                time = null,
                text = context.getString(R.string.widget_no_profile),
                action = routeAction(context, LaunchRequest.OpenApp),
                description = context.getString(R.string.widget_no_profile_description),
            )
            is WidgetState.Empty -> Body(
                title = context.getString(R.string.widget_title),
                time = null,
                text = context.getString(R.string.widget_empty),
                action = routeAction(context, LaunchRequest.NewChat(voice = false)),
                description = context.getString(R.string.widget_empty_description),
            )
            is WidgetState.Reply -> {
                val time = state.repliedAtEpochMs?.let { WidgetTime.format(context, it) }
                Body(
                    title = context.getString(R.string.widget_title),
                    time = time,
                    text = state.preview.ifBlank { context.getString(R.string.widget_open_chat) },
                    action = routeAction(context, LaunchRequest.OpenChat(state.profileId, state.sessionId)),
                    description = context.getString(
                        R.string.widget_reply_description,
                        time ?: context.getString(R.string.widget_time_unknown),
                    ),
                )
            }
        }
        val chips = state.prompts.take(if (wide) WidgetStateMapper.MAX_PROMPTS else 2)
        if (chips.isNotEmpty()) {
            Spacer(GlanceModifier.height(8.dp))
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                chips.forEachIndexed { index, prompt ->
                    if (index > 0) Spacer(GlanceModifier.width(6.dp))
                    val request = LaunchRequest.SendPrompt(state.profileId, prompt)
                    Chip(prompt, routeAction(context, request), GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

@Composable
private fun androidx.glance.layout.ColumnScope.Body(
    title: String,
    time: String?,
    text: String,
    action: Action,
    description: String,
) {
    val colors = GlanceTheme.colors
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .defaultWeight()
            .clickable(action)
            .semantics { contentDescription = description },
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = TextStyle(color = colors.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                modifier = GlanceModifier.defaultWeight(),
            )
            if (time != null) {
                Text(text = time, style = TextStyle(color = colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 1)
            }
        }
        Spacer(GlanceModifier.height(4.dp))
        Text(
            text = text,
            style = TextStyle(color = colors.onSurface, fontSize = 14.sp),
            maxLines = 4,
        )
    }
}

@Composable
private fun Chip(label: String, action: Action, modifier: GlanceModifier) {
    val colors = GlanceTheme.colors
    Box(
        modifier = modifier
            .height(48.dp)
            .background(colors.secondaryContainer)
            .cornerRadius(24.dp)
            .padding(horizontal = 12.dp)
            .clickable(action),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(color = colors.onSecondaryContainer, fontSize = 13.sp),
            maxLines = 1,
        )
    }
}

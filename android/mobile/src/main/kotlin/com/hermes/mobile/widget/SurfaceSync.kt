package com.hermes.mobile.widget

import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.history.ChatHistoryReader
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.shortcuts.ShortcutPlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the widget and the dynamic shortcuts current. The widget refreshes when the active profile,
 * its latest reply, or the quick prompts change, and keeps refreshing after a failed read. Shortcuts refresh when the quick prompts change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SurfaceSync(
    private val scope: CoroutineScope,
    private val settings: Flow<MobileSettingsState>,
    private val history: ChatHistoryReader,
    private val readToken: suspend (profileId: String) -> String?,
    private val dispatcher: CoroutineDispatcher,
    private val refreshWidget: suspend () -> Unit,
    private val publishShortcuts: (List<String>) -> Unit,
    private val widgetsPinned: Flow<Boolean> = flowOf(true),
) {
    fun start() {
        scope.launch(dispatcher) {
            // A failed read keeps the last widget content and subscribes again after a pause, so one
            // error does not stop every later update. A state that arrives resets the pause.
            var failures = 0L
            while (true) {
                try {
                    widgetsPinned
                        .distinctUntilChanged()
                        .flatMapLatest { pinned ->
                            if (pinned) WidgetStateMapper.states(settings, history, readToken) else emptyFlow()
                        }
                        .collect {
                            failures = 0
                            try {
                                refreshWidget()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // A failed refresh must not stop later updates. The widget shows its last content.
                            }
                        }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(retryDelayMs(failures++))
                }
            }
        }
        scope.launch(dispatcher) {
            settings.map { ShortcutPlanner.plan(normalizeQuickPrompts(it.quickPrompts)) }
                .distinctUntilChanged()
                .catch { /* Keep the last published shortcuts. */ }
                .collect { planned -> publishShortcuts(planned.map { it.prompt }) }
        }
    }

    companion object {
        private const val FIRST_RETRY_DELAY_MS = 1_000L
        private const val MAX_RETRY_DELAY_MS = 60_000L

        /** One second, doubling up to one minute. */
        internal fun retryDelayMs(attempt: Long): Long =
            (FIRST_RETRY_DELAY_MS shl attempt.coerceAtMost(6).toInt()).coerceAtMost(MAX_RETRY_DELAY_MS)
    }
}

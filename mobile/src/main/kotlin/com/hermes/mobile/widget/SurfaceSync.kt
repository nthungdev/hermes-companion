package com.hermes.mobile.widget

import com.hermes.mobile.data.MobileSettingsState
import com.hermes.mobile.data.history.ChatHistoryReader
import com.hermes.mobile.data.normalizeQuickPrompts
import com.hermes.mobile.shortcuts.ShortcutPlanner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the widget and the dynamic shortcuts current. The widget refreshes when the active profile,
 * its latest reply, or the quick prompts change. Shortcuts refresh when the quick prompts change.
 */
internal class SurfaceSync(
    private val scope: CoroutineScope,
    private val settings: Flow<MobileSettingsState>,
    private val history: ChatHistoryReader,
    private val readToken: suspend (profileId: String) -> String?,
    private val dispatcher: CoroutineDispatcher,
    private val refreshWidget: suspend () -> Unit,
    private val publishShortcuts: (List<String>) -> Unit,
) {
    fun start() {
        scope.launch {
            WidgetStateMapper.states(settings, history, readToken).catch { /* Keep the last widget content. */ }.collect {
                try {
                    withContext(dispatcher) { refreshWidget() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed refresh must not stop later updates. The widget shows its last content.
                }
            }
        }
        scope.launch {
            settings.map { ShortcutPlanner.plan(normalizeQuickPrompts(it.quickPrompts)) }
                .distinctUntilChanged()
                .catch { /* Keep the last published shortcuts. */ }
                .collect { planned -> withContext(dispatcher) { publishShortcuts(planned.map { it.prompt }) } }
        }
    }
}

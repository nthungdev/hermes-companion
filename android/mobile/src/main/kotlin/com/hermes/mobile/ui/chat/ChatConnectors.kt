package com.hermes.mobile.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cable
import com.hermes.mobile.data.ConnectorAccess
import com.hermes.mobile.data.MobileConnectors
import com.hermes.watch.protocol.GatewayConnector
import com.hermes.watch.protocol.GatewayOpResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ConnectorsPhase { LOADING, LOADED, ERROR, DENIED, UNAVAILABLE }

data class ChatConnectorsState(
    /** The chat has a session, and the live connection reports its connectors and has not refused to. */
    val available: Boolean = false,
    /** The list is on screen. The fields below mean nothing otherwise. */
    val open: Boolean = false,
    val phase: ConnectorsPhase = ConnectorsPhase.LOADING,
    /** The gateway said this chat has no connector tools. */
    val off: Boolean = false,
    val connectors: List<GatewayConnector> = emptyList(),
    /** Listed connectors whose names the app does not show. */
    val hidden: Int = 0,
)

/**
 * Read-only connector status for the open chat's session. A list belongs to one session on one
 * connection: another session, a changed connection or [reset] drops it and cancels its request. Each
 * opening reads again. Nothing is read until the list is opened, and no session is created for it.
 */
class ChatConnectors internal constructor(
    private val scope: CoroutineScope,
    private val gateway: MobileConnectors?,
    sessionIds: Flow<String?>,
) {
    private val _state = MutableStateFlow(ChatConnectorsState())
    val state: StateFlow<ChatConnectorsState> = _state.asStateFlow()

    private var access: ConnectorAccess? = null
    private var sessionId: String? = null
    /** The connection that refused. Its other sessions are not offered the control either. */
    private var refused: ConnectorAccess? = null
    private var load: Job? = null

    /** Counts dropped lists. An answer that arrives for an earlier count is ignored. */
    private var epoch = 0

    init {
        gateway?.let { source ->
            scope.launch {
                combine(source.connectorAccess, sessionIds.distinctUntilChanged(), ::Pair).collect { (next, session) ->
                    // A refusal ends with its connection, including when that client reconnects.
                    if (next != access) refused = null
                    access = next
                    sessionId = session
                    drop()
                    _state.value = ChatConnectorsState(available = offered())
                }
            }
        }
    }

    private fun offered() = access != null && access != refused && !sessionId.isNullOrBlank()

    fun open() {
        if (!_state.value.available || _state.value.open) return
        _state.update { it.copy(open = true) }
        read()
    }

    fun retry() {
        if (_state.value.open && _state.value.phase == ConnectorsPhase.ERROR) read()
    }

    fun close() {
        drop()
        _state.update { ChatConnectorsState(available = it.available) }
    }

    /** The chat changed, even to the same session again: its list and errors do not carry over. */
    fun reset() = close()

    private fun drop() {
        epoch++
        load?.cancel()
        load = null
    }

    private fun read() {
        val source = gateway ?: return
        val offered = access ?: return
        val session = sessionId ?: return
        drop()
        val started = epoch
        _state.update { it.copy(phase = ConnectorsPhase.LOADING, off = false, connectors = emptyList(), hidden = 0) }
        load = scope.launch {
            val result = try {
                withContext(offered.profile) { source.listConnectors(session) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                GatewayOpResult.Failed("Couldn't load connectors")
            }
            if (started != epoch) return@launch
            if (result == GatewayOpResult.Denied || result == GatewayOpResult.Unavailable) refused = offered
            _state.update {
                when (result) {
                    is GatewayOpResult.Ok -> it.copy(
                        phase = ConnectorsPhase.LOADED,
                        off = !result.value.available,
                        connectors = result.value.connectors.sortedBy(GatewayConnector::status),
                        hidden = result.value.hidden,
                    )
                    // A refusal hides the control until the next connection.
                    GatewayOpResult.Denied -> it.copy(phase = ConnectorsPhase.DENIED, available = false)
                    GatewayOpResult.Unavailable -> it.copy(phase = ConnectorsPhase.UNAVAILABLE, available = false)
                    else -> it.copy(phase = ConnectorsPhase.ERROR)
                }
            }
        }
    }
}

/** The Add-to-chat row. Empty while there is no session to report or the connection cannot. */
internal fun connectorOptions(state: ChatConnectorsState, open: () -> Unit): List<AddToChatOption> = listOfNotNull(
    AddToChatOption(
        id = "connector-status",
        label = "Connector status",
        supportingText = "Read only, for this chat",
        icon = Icons.Outlined.Cable,
        onSelect = open,
    ).takeIf { state.available },
)

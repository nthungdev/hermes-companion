package com.hermes.mobile.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hermes.mobile.data.MobileRoutines
import com.hermes.mobile.data.RoutineAccess
import com.hermes.mobile.data.runForProfile
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewayRoutine
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

enum class RoutinesPhase { LOADING, LOADED, ERROR, DENIED, UNAVAILABLE }

enum class RoutineAction { PAUSE, RESUME, REMOVE }

data class RoutinesUiState(
    /** Null when the live connection does not offer routines: show nothing. */
    val access: RoutineAccess? = null,
    val phase: RoutinesPhase = RoutinesPhase.LOADING,
    val routines: List<GatewayRoutine> = emptyList(),
    /** Changes waiting for the gateway's receipt, by job ID. */
    val pending: Map<String, RoutineAction> = emptyMap(),
    /** Actions this connection advertised and then refused. */
    val refused: Set<RoutineAction> = emptySet(),
    /** The last read failed, so the rows are from an earlier one. */
    val stale: Boolean = false,
    val notice: String? = null,
    /** The routine whose removal waits for confirmation. */
    val removal: GatewayRoutine? = null,
) {
    fun allows(action: RoutineAction): Boolean = action !in refused && when (action) {
        RoutineAction.PAUSE -> access?.canPause == true
        RoutineAction.RESUME -> access?.canResume == true
        RoutineAction.REMOVE -> access?.canRemove == true
    }
}

/**
 * Routines of the active profile. Everything belongs to one [RoutineAccess]: when it changes, the
 * list is cleared, its requests are cancelled and late results are dropped.
 */
class RoutinesViewModel(private val routines: MobileRoutines) : ViewModel() {
    private val _state = MutableStateFlow(RoutinesUiState())
    val state: StateFlow<RoutinesUiState> = _state.asStateFlow()

    /** Counts access changes. A reconnect can offer an access equal to an earlier one. */
    private var epoch = 0
    private var requests: Job = SupervisorJob(viewModelScope.coroutineContext.job)
    private var load: Job? = null

    init {
        viewModelScope.launch {
            routines.routineAccess.collect { access ->
                epoch++
                requests.cancel()
                requests = SupervisorJob(viewModelScope.coroutineContext.job)
                load = null
                _state.value = RoutinesUiState(access = access)
                if (access != null) refresh()
            }
        }
    }

    /** Reads the list again, keeping the rows on screen. Does nothing while a read is running. */
    fun refresh() {
        if (load?.isActive != true) reload()
    }

    /** Replaces a running read, whose answer may predate a change the gateway has since confirmed. */
    private fun reload() {
        load?.cancel()
        load = request { isCurrent ->
            if (_state.value.phase == RoutinesPhase.ERROR) _state.update { it.copy(phase = RoutinesPhase.LOADING) }
            val result = routines.listRoutines()
            if (!isCurrent()) return@request
            _state.update { current ->
                when (result) {
                    is GatewayOpResult.Ok -> current.copy(
                        phase = RoutinesPhase.LOADED,
                        routines = result.value,
                        stale = false,
                        removal = current.removal?.let { open -> result.value.firstOrNull { it.jobId == open.jobId } },
                    )
                    GatewayOpResult.Denied -> RoutinesUiState(current.access, RoutinesPhase.DENIED)
                    GatewayOpResult.Unavailable -> RoutinesUiState(current.access, RoutinesPhase.UNAVAILABLE)
                    else -> if (current.phase == RoutinesPhase.LOADED) {
                        current.copy(stale = true)
                    } else {
                        current.copy(phase = RoutinesPhase.ERROR)
                    }
                }
            }
        }
    }

    fun pause(jobId: String) = change(jobId, RoutineAction.PAUSE)

    fun resume(jobId: String) = change(jobId, RoutineAction.RESUME)

    /** Opens the confirmation. Nothing is sent until [confirmRemove]. */
    fun requestRemove(jobId: String) {
        _state.update { current ->
            if (!current.allows(RoutineAction.REMOVE) || jobId in current.pending) return@update current
            current.copy(removal = current.routines.firstOrNull { it.jobId == jobId }, notice = null)
        }
    }

    fun cancelRemove() {
        _state.update { it.copy(removal = null) }
    }

    fun confirmRemove() {
        val target = _state.value.removal ?: return
        _state.update { it.copy(removal = null) }
        change(target.jobId, RoutineAction.REMOVE)
    }

    private fun change(jobId: String, action: RoutineAction) {
        val before = _state.value
        if (!before.allows(action) || jobId in before.pending || before.routines.none { it.jobId == jobId }) return
        _state.update {
            // A confirmation opened before this change no longer describes the job.
            val removal = it.removal?.takeIf { open -> open.jobId != jobId }
            it.copy(pending = it.pending + (jobId to action), notice = null, removal = removal)
        }
        request { isCurrent ->
            val result = when (action) {
                RoutineAction.PAUSE -> routines.pauseRoutine(jobId).toRow { it }
                RoutineAction.RESUME -> routines.resumeRoutine(jobId).toRow { it }
                RoutineAction.REMOVE -> routines.removeRoutine(jobId).toRow { null }
            }
            if (!isCurrent()) return@request
            _state.update { current ->
                val settled = current.copy(pending = current.pending - jobId)
                when (result) {
                    is GatewayOpResult.Ok -> settled.copy(
                        routines = settled.routines.mapNotNull { row ->
                            if (row.jobId == jobId) result.value else row
                        },
                    )
                    GatewayOpResult.Denied -> settled.copy(
                        refused = settled.refused + action,
                        notice = "This sign-in isn't allowed to ${action.verb} routines.",
                    )
                    GatewayOpResult.Unavailable -> settled.copy(
                        refused = settled.refused + action,
                        notice = "This gateway can't ${action.verb} routines.",
                    )
                    is GatewayOpResult.Failed if result.rejected -> settled.copy(
                        notice = "The gateway couldn't ${action.verb} this routine.",
                    )
                    // The change may have reached the gateway. Read the list and never send it again.
                    else -> settled.copy(notice = "Couldn't confirm the change. Check the list before trying again.")
                }
            }
            if (result != GatewayOpResult.Denied && result != GatewayOpResult.Unavailable) reload()
        }
    }

    private fun request(block: suspend (isCurrent: () -> Boolean) -> Unit): Job? {
        val access = _state.value.access ?: return null
        val started = epoch
        return viewModelScope.launch(requests) {
            access.profile.runForProfile { block { started == epoch } }
        }
    }

    /** The row that replaces the changed one, or null for a removed job. */
    private fun <T> GatewayOpResult<T>.toRow(row: (T) -> GatewayRoutine?): GatewayOpResult<GatewayRoutine?> = when (this) {
        is GatewayOpResult.Ok -> GatewayOpResult.Ok(row(value))
        GatewayOpResult.Unavailable -> GatewayOpResult.Unavailable
        GatewayOpResult.Denied -> GatewayOpResult.Denied
        GatewayOpResult.Malformed -> GatewayOpResult.Malformed
        is GatewayOpResult.Conflict -> this
        is GatewayOpResult.Failed -> this
    }

    private val RoutineAction.verb: String get() = name.lowercase()
}

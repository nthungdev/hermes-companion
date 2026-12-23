package com.hermes.mobile.ui.chat

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.hermes.mobile.data.MobileSkills
import com.hermes.mobile.data.SkillAccess
import com.hermes.mobile.ui.appendDroppedText
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.GatewaySkill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SkillsPhase { LOADING, LOADED, ERROR, DENIED, UNAVAILABLE }

data class ComposerSkillsState(
    /** The live connection lists skills and has not refused to. */
    val available: Boolean = false,
    /** The list is on screen. [phase] and [skills] mean nothing otherwise. */
    val open: Boolean = false,
    val phase: SkillsPhase = SkillsPhase.LOADING,
    val skills: List<GatewaySkill> = emptyList(),
)

/**
 * Skill suggestions for the open chat's composer. A list belongs to one chat on one connection:
 * [reset] (another chat or profile) and a changed connection drop it and cancel its request. Each
 * opening reads the list again, so nothing is kept between them.
 */
class ComposerSkills internal constructor(
    private val scope: CoroutineScope,
    private val gateway: MobileSkills?,
) {
    private val _state = MutableStateFlow(ComposerSkillsState())
    val state: StateFlow<ComposerSkillsState> = _state.asStateFlow()

    private var access: SkillAccess? = null
    private var load: Job? = null

    /** Counts dropped lists. An answer that arrives for an earlier count is ignored. */
    private var epoch = 0

    init {
        gateway?.let { source ->
            scope.launch {
                source.skillAccess.collect { next ->
                    access = next
                    drop()
                    _state.value = ComposerSkillsState(available = next != null)
                }
            }
        }
    }

    fun open() {
        if (!_state.value.available || _state.value.open) return
        _state.update { it.copy(open = true) }
        read()
    }

    fun retry() {
        if (_state.value.open && _state.value.phase == SkillsPhase.ERROR) read()
    }

    fun close() {
        drop()
        _state.update { ComposerSkillsState(available = it.available) }
    }

    /** The chat changed: its list and errors do not carry over. */
    fun reset() = close()

    private fun drop() {
        epoch++
        load?.cancel()
        load = null
    }

    private fun read() {
        val source = gateway ?: return
        val offered = access ?: return
        drop()
        val started = epoch
        _state.update { it.copy(phase = SkillsPhase.LOADING, skills = emptyList()) }
        load = scope.launch {
            val result = try {
                withContext(offered.profile) { source.listSkills() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                GatewayOpResult.Failed("Couldn't load skills")
            }
            if (started != epoch) return@launch
            _state.update {
                when (result) {
                    is GatewayOpResult.Ok -> it.copy(phase = SkillsPhase.LOADED, skills = result.value)
                    // A refusal hides the control until the next connection.
                    GatewayOpResult.Denied -> it.copy(phase = SkillsPhase.DENIED, available = false)
                    GatewayOpResult.Unavailable -> it.copy(phase = SkillsPhase.UNAVAILABLE, available = false)
                    else -> it.copy(phase = SkillsPhase.ERROR)
                }
            }
        }
    }
}

/** The Add-to-chat row. Empty while the connection does not list skills. */
internal fun skillOptions(state: ComposerSkillsState, open: () -> Unit): List<AddToChatOption> = listOfNotNull(
    AddToChatOption(
        id = "suggest-skill",
        label = "Suggest a skill",
        supportingText = "Adds text to your message",
        icon = Icons.Outlined.Extension,
        onSelect = open,
    ).takeIf { state.available },
)

/** What picking a skill writes. It is a request in plain words and does not run the skill. */
internal fun skillSuggestion(skill: GatewaySkill): String = "Use the ${skill.name} skill."

/**
 * [draft] with [text] added at [cursor] and the cursor after it. Nothing is removed, and a cursor
 * inside a word moves to the word's end.
 */
internal fun insertSuggestion(draft: String, cursor: Int, text: String): TextFieldValue {
    var at = cursor.coerceIn(0, draft.length)
    while (at in 1 until draft.length && !draft[at - 1].isWhitespace() && !draft[at].isWhitespace()) at++
    val head = appendDroppedText(draft.substring(0, at), text)
    val tail = draft.substring(at)
    val gap = if (tail.isEmpty() || tail.first().isWhitespace()) "" else " "
    return TextFieldValue(head + gap + tail, TextRange(head.length))
}

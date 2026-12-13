package com.hermes.watch.testing

import com.hermes.watch.data.AppSettings
import com.hermes.watch.data.LinkStatus
import com.hermes.watch.data.QuickPromptsRepository
import com.hermes.watch.data.SessionCache
import com.hermes.watch.data.SettingsRepository
import com.hermes.watch.data.TokenStore
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.voice.Earcons
import com.hermes.watch.voice.Haptics
import com.hermes.watch.voice.MicPermission
import com.hermes.watch.voice.SpeechEvent
import com.hermes.watch.voice.SpeechInput
import com.hermes.watch.voice.SpeechOutput
import com.hermes.watch.voice.SpeechOutputState
import com.hermes.watch.voice.VoiceOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Scope for fakes whose delays must advance with `advanceUntilIdle`. Tasks in `TestScope.backgroundScope`
 * do not count as pending work there, so scripted delays would never run.
 */
fun kotlinx.coroutines.test.TestScope.foregroundScope(): kotlinx.coroutines.CoroutineScope =
    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.test.StandardTestDispatcher(testScheduler) + kotlinx.coroutines.SupervisorJob())

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = kotlinx.coroutines.Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = kotlinx.coroutines.Dispatchers.resetMain()
}

class InMemorySettingsRepository(initial: AppSettings = AppSettings(gatewayUrl = "https://hermes.example.ts.net")) :
    SettingsRepository {
    val state = MutableStateFlow(initial)
    private val link = MutableStateFlow(LinkStatus.OFFLINE)
    override val settings: Flow<AppSettings> = state
    override val linkStatus: Flow<LinkStatus> = link
    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    override suspend fun setLinkStatus(status: LinkStatus) {
        link.value = status
    }
}

class InMemoryTokenStore(initial: String? = "test-token") : TokenStore {
    private val token = MutableStateFlow(initial)
    override val hasToken: Flow<Boolean> = token.map { it != null }
    override suspend fun read(): String? = token.value
    override suspend fun write(token: String?) {
        this.token.value = token
    }
}

class InMemorySessionCache(initial: List<SessionSummary> = emptyList()) : SessionCache {
    var sessions = initial
    override suspend fun load(): List<SessionSummary> = sessions
    override suspend fun save(sessions: List<SessionSummary>) {
        this.sessions = sessions
    }

    override suspend fun upsert(session: SessionSummary) {
        val previous = sessions.firstOrNull { it.id == session.id }
        sessions = listOf(session.copy(title = session.title ?: previous?.title)) + sessions.filter { it.id != session.id }
    }
}

class InMemoryQuickPrompts : QuickPromptsRepository {
    private val state = MutableStateFlow(QuickPromptsRepository.DEFAULTS)
    override val prompts: Flow<List<String>> = state
    override suspend fun setPrompts(prompts: List<String>) {
        state.value = prompts
    }
}

/** Plays one scripted list of events per [listen] call. With no script left, it stays listening. */
class FakeSpeechInput(var available: Boolean = true) : SpeechInput {
    val scripts = ArrayDeque<List<SpeechEvent>>()
    var listenCount = 0
        private set
    var finishCount = 0
        private set

    /** With no script left, [listen] reads from [live] instead of hanging. */
    var liveWhenNoScript = false
    val live = kotlinx.coroutines.channels.Channel<SpeechEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)

    override fun isAvailable(): Boolean = available

    override fun listen(): Flow<SpeechEvent> = flow {
        listenCount++
        val script = scripts.removeFirstOrNull()
        if (script == null && liveWhenNoScript) {
            // Events arrive later through [live], like a recognizer still working.
            for (event in live) {
                emit(event)
                if (event is SpeechEvent.Final || event is SpeechEvent.Error) return@flow
            }
        }
        if (script == null) awaitCancellation()
        script.forEach { emit(it) }
        if (script.none { it is SpeechEvent.Final || it is SpeechEvent.Error }) awaitCancellation()
    }

    override fun finishNow() {
        finishCount++
    }
}

class FakeSpeechOutput : SpeechOutput {
    private val _state = MutableStateFlow(SpeechOutputState.IDLE)
    override val state: StateFlow<SpeechOutputState> = _state
    val spoken = mutableListOf<String>()
    val queue = mutableListOf<String>()
    var selectedSpeed: Float? = null
    var selectedVoice: String? = null
    var resumeCount = 0
        private set
    var stopCount = 0
        private set

    override fun speak(text: String) {
        spoken += text
        queue += text
        if (_state.value == SpeechOutputState.IDLE) _state.value = SpeechOutputState.SPEAKING
    }

    override fun stop() {
        stopCount++
        queue.clear()
        _state.value = SpeechOutputState.IDLE
    }

    override fun resume() {
        resumeCount++
        _state.value = if (queue.isEmpty()) SpeechOutputState.IDLE else SpeechOutputState.SPEAKING
    }

    /** Simulates a phone call taking audio focus mid-sentence. */
    fun interrupt() {
        _state.value = SpeechOutputState.INTERRUPTED
    }

    /** Simulates TTS reaching the end of the queue. */
    fun finishAll() {
        queue.clear()
        _state.value = SpeechOutputState.IDLE
    }

    override fun setSpeed(speed: Float) {
        selectedSpeed = speed
    }

    override fun setVoice(name: String?) {
        selectedVoice = name
    }

    override suspend fun voices(): List<VoiceOption> = listOf(VoiceOption("en-us-x-sfg", "English (on watch)"))
}

class RecordingEarcons : Earcons {
    val played = mutableListOf<String>()
    override fun listenStart() { played += "start" }
    override fun listenEnd() { played += "end" }
    override fun approval() { played += "approval" }
    override fun error() { played += "error" }
}

class RecordingHaptics : Haptics {
    var approvals = 0
    var ticks = 0
    override fun approvalArrived() { approvals++ }
    override fun tick() { ticks++ }
}

class FakeMicPermission(var granted: Boolean = true) : MicPermission {
    override fun isGranted(): Boolean = granted
}

package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.config.SharedDraft
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatAuthor
import com.hermes.mobile.ui.chat.ChatMessage
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.voice.MobileSpeechErrorKind
import com.hermes.mobile.voice.MobileSpeechEvent
import com.hermes.mobile.voice.MobileSpeechInput
import com.hermes.mobile.voice.MobileSpeechOutput
import com.hermes.mobile.voice.ReadAloudState
import com.hermes.watch.protocol.TurnEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeSpeechInput(
    var available: Boolean = true,
    var fallback: Boolean = false,
) : MobileSpeechInput {
    val events = MutableSharedFlow<MobileSpeechEvent>(extraBufferCapacity = 16)
    var listens = 0
    var stops = 0
    override fun isAvailable() = available
    override fun hasSystemFallback() = fallback
    override fun listen(): Flow<MobileSpeechEvent> {
        listens++
        return events
    }
    override fun stopListening() { stops++ }
}

private class FakeSpeechOutput : MobileSpeechOutput {
    private val _state = MutableStateFlow<ReadAloudState>(ReadAloudState.Idle)
    override val state: StateFlow<ReadAloudState> = _state.asStateFlow()
    val spoken = mutableListOf<Pair<String, String>>()
    var stops = 0
    override fun speak(messageId: String, markdownText: String) {
        spoken += messageId to markdownText
        _state.value = ReadAloudState.Speaking(messageId)
    }
    override fun stop() {
        stops++
        _state.value = ReadAloudState.Idle
    }
    override fun shutdown() = stop()
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelRichRepliesTest {
    private val dispatcher = StandardTestDispatcher()
    private val gateway = FakeMobileGateway()
    private val store = FakeMobileConfigStore()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = ChatViewModel(
        gateway = gateway, configStore = store, history = null, notifications = null,
        speechInput = input, speechOutput = output,
    )

    @Test
    fun sharedDraftPrefillsWithoutSending() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.applySharedDraft(SharedDraft("shared text", wasTruncated = true))
        advanceUntilIdle()
        assertEquals("shared text", vm.state.value.draftPrompt)
        assertNotNull(vm.state.value.sharedDraftNotice)
        assertTrue(gateway.submittedPrompts.isEmpty())
        vm.onDraftChange("edited")
        assertNull(vm.state.value.sharedDraftNotice)
        vm.viewModelScope.cancel()
    }

    @Test
    fun untruncatedSharedDraftHasNoNotice() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.applySharedDraft(SharedDraft("short", wasTruncated = false))
        assertNull(vm.state.value.sharedDraftNotice)
        vm.viewModelScope.cancel()
    }

    @Test
    fun voiceFinalResultAppendsToDraft() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.onDraftChange("hello")
        vm.startVoiceInput()
        advanceUntilIdle()
        assertTrue(vm.state.value.isListening)
        input.events.emit(MobileSpeechEvent.Partial("wor"))
        advanceUntilIdle()
        assertEquals("wor", vm.state.value.partialTranscript)
        input.events.emit(MobileSpeechEvent.Final("world"))
        advanceUntilIdle()
        assertEquals("hello world", vm.state.value.draftPrompt)
        assertFalse(vm.state.value.isListening)
        assertTrue(gateway.submittedPrompts.isEmpty())
        vm.viewModelScope.cancel()
    }

    @Test
    fun restartingVoiceInputKeepsListeningStateOfNewJob() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.startVoiceInput()
        advanceUntilIdle()
        vm.startVoiceInput()
        advanceUntilIdle()
        assertTrue(vm.state.value.isListening)
        input.events.emit(MobileSpeechEvent.Partial("again"))
        advanceUntilIdle()
        assertEquals("again", vm.state.value.partialTranscript)
        vm.viewModelScope.cancel()
    }

    @Test
    fun voiceUnavailableOffersSystemFallbackWhenPresent() = runTest {
        input.available = false
        input.fallback = true
        val vm = vm()
        advanceUntilIdle()
        vm.startVoiceInput()
        assertEquals(0, input.listens)
        assertTrue(vm.state.value.voiceFallbackAvailable)
        assertNotNull(vm.state.value.voiceError)

        input.fallback = false
        vm.startVoiceInput()
        assertFalse(vm.state.value.voiceFallbackAvailable)
        assertNotNull(vm.state.value.voiceError)
        vm.viewModelScope.cancel()
    }

    @Test
    fun permissionDeniedSurfacesMessageAndStopsListening() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.startVoiceInput()
        advanceUntilIdle()
        vm.onVoicePermissionDenied()
        assertFalse(vm.state.value.isListening)
        assertTrue(vm.state.value.voiceError!!.contains("permission", ignoreCase = true))
        vm.dismissVoiceError()
        assertNull(vm.state.value.voiceError)
        vm.viewModelScope.cancel()
    }

    @Test
    fun recognizerErrorIsShownAndClearsListening() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.startVoiceInput()
        advanceUntilIdle()
        input.events.emit(MobileSpeechEvent.Error(MobileSpeechErrorKind.NO_MATCH, "Didn't catch that"))
        advanceUntilIdle()
        assertEquals("Didn't catch that", vm.state.value.voiceError)
        assertFalse(vm.state.value.isListening)
        vm.viewModelScope.cancel()
    }

    @Test
    fun systemVoiceResultAppendsAndBlankIsIgnored() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.onSystemVoiceResult("  ")
        assertEquals("", vm.state.value.draftPrompt)
        vm.onSystemVoiceResult("spoken")
        assertEquals("spoken", vm.state.value.draftPrompt)
        vm.viewModelScope.cancel()
    }

    @Test
    fun leavingChatStopsSpeechAndListening() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.startVoiceInput()
        advanceUntilIdle()
        val before = output.stops
        vm.setChatActive(false)
        advanceUntilIdle()
        assertFalse(vm.state.value.isListening)
        assertTrue(output.stops > before)
        vm.viewModelScope.cancel()
    }

    @Test
    fun sendingPromptStopsReadAloud() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.toggleReadAloud(ChatMessage("m1", ChatAuthor.HERMES, "**hi**"))
        advanceUntilIdle()
        assertEquals("m1", vm.state.value.speakingMessageId)
        vm.onDraftChange("next")
        vm.sendPrompt()
        advanceUntilIdle()
        assertNull(vm.state.value.speakingMessageId)
        vm.viewModelScope.cancel()
    }

    @Test
    fun toggleReadAloudStopsWhenAlreadySpeaking() = runTest {
        val vm = vm()
        advanceUntilIdle()
        val msg = ChatMessage("m1", ChatAuthor.HERMES, "hi")
        vm.toggleReadAloud(msg)
        advanceUntilIdle()
        vm.toggleReadAloud(msg)
        advanceUntilIdle()
        assertNull(vm.state.value.speakingMessageId)
        vm.viewModelScope.cancel()
    }

    @Test
    fun autoReadSpeaksCompletedReplyOnlyWhenEnabledAndChatActive() = runTest {
        val vm = vm()
        advanceUntilIdle()
        vm.setChatActive(true)

        suspend fun runTurn(turn: String, text: String) {
            vm.onDraftChange("q")
            vm.sendPrompt()
            advanceUntilIdle()
            gateway._events.emit(TurnEvent.TurnStarted("session-1", turn))
            gateway._events.emit(TurnEvent.TurnCompleted("session-1", turn, text))
            advanceUntilIdle()
        }

        runTurn("turn-1", "first")
        assertTrue(output.spoken.isEmpty())

        vm.setAutoReadReplies(true)
        advanceUntilIdle()
        runTurn("turn-2", "second")
        assertEquals(1, output.spoken.size)
        assertEquals("second", output.spoken.single().second)

        vm.setChatActive(false)
        runTurn("turn-3", "third")
        assertEquals(1, output.spoken.size)
        vm.viewModelScope.cancel()
    }
}

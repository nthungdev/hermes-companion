package com.hermes.mobile.ui

import androidx.lifecycle.viewModelScope
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.sessions.SessionsViewModel
import com.hermes.mobile.ui.sessions.TranscriptViewerState
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsSessionsAndChronologicalTranscript() = runTest {
        val summary = SessionSummary("s1", "Homelab check", 1234L, "All green")
        val gateway = FakeMobileGateway(
            sessions = listOf(summary),
            transcripts = mutableMapOf(
                "s1" to SessionTranscript.Available(
                    messages = listOf(
                        TranscriptMessage(TranscriptMessage.Speaker.USER, "Status?"),
                        TranscriptMessage(TranscriptMessage.Speaker.HERMES, "All green."),
                    ),
                    hasOlderMessages = true,
                ),
            ),
        )
        val vm = SessionsViewModel(gateway)
        advanceUntilIdle()

        assertEquals(listOf(summary), vm.state.value.sessions)
        assertNull(vm.state.value.errorMessage)

        vm.openTranscript(summary)
        advanceUntilIdle()

        val viewer = vm.state.value.transcriptState
        assertTrue(viewer is TranscriptViewerState.Loaded)
        val loaded = viewer as TranscriptViewerState.Loaded
        assertEquals(2, loaded.messages.size)
        assertTrue(loaded.hasOlderMessages)

        vm.closeTranscript()
        assertNull(vm.state.value.selectedSession)
        assertNull(vm.state.value.transcriptState)
        vm.viewModelScope.cancel()
    }

    @Test
    fun surfacesUnavailableAndErrorStates() = runTest {
        val summary = SessionSummary("missing", "Old session", 100L, null)
        val gateway = FakeMobileGateway(
            sessions = listOf(summary),
            failListSessions = true,
        )
        val vm = SessionsViewModel(gateway)
        advanceUntilIdle()

        assertNotNull(vm.state.value.errorMessage)
        assertTrue(vm.state.value.sessions.isEmpty())

        gateway.failListSessions = false
        vm.refresh()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.sessions.size)

        vm.openTranscript(summary)
        advanceUntilIdle()
        assertEquals(TranscriptViewerState.Unavailable, vm.state.value.transcriptState)

        gateway.failTranscript = true
        vm.reloadSelectedTranscript()
        advanceUntilIdle()
        assertTrue(vm.state.value.transcriptState is TranscriptViewerState.Error)
        vm.viewModelScope.cancel()
    }
}

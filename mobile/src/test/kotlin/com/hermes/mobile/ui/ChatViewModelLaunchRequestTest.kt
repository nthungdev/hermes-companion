package com.hermes.mobile.ui

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.launch.LaunchRequest
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.mobile.ui.chat.LaunchOutcome
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.SessionTranscript
import com.hermes.watch.protocol.TranscriptMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatViewModelLaunchRequestTest {
    private val profile = GatewayProfile("first", "First", "https://first.example")
    private val config = FakeMobileConfigStore(
        initialProfiles = listOf(profile),
        initialPrompts = listOf("Status check", "Summarize inbox"),
    )
    private val saved = SessionSummary("saved-1", "Saved chat", 10L, null)
    private val gateway = FakeMobileGateway(
        transcripts = mutableMapOf(
            saved.id to SessionTranscript.Available(
                listOf(
                    TranscriptMessage(TranscriptMessage.Speaker.USER, "Check disk"),
                    TranscriptMessage(TranscriptMessage.Speaker.HERMES, "Disk is fine"),
                ),
            ),
        ),
    )
    private val context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        context.deleteDatabase("launch-request-test.db")
    }

    private suspend fun withViewModel(block: suspend (ChatViewModel, RoomChatHistoryRepository) -> Unit) {
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, "launch-request-test.db").build()
        val repository = RoomChatHistoryRepository(database, config)
        repository.saveChat(
            profile.id,
            saved,
            CachedHistory(listOf(CachedMessage(TranscriptMessage.Speaker.HERMES, "Disk is fine"))),
        )
        val vm = ChatViewModel(gateway, config, repository)
        try {
            block(vm, repository)
        } finally {
            vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            database.close()
        }
    }

    @Test
    fun waitsWhileTheSavedChatIsLoading() = runTest {
        withViewModel { vm, _ ->
            assertNull(vm.applyLaunchRequest(LaunchRequest.NewChat(voice = false)))
            vm.state.first { !it.loadingSession }
            assertNotNull(vm.applyLaunchRequest(LaunchRequest.NewChat(voice = false)))
        }
    }

    @Test
    fun newChatClearsTheSelectedChatAndAsksForFocusAndVoice() = runTest {
        withViewModel { vm, repository ->
            vm.state.first { !it.loadingSession }
            assertEquals(LaunchOutcome(), vm.applyLaunchRequest(LaunchRequest.OpenApp))

            val withVoice = vm.applyLaunchRequest(LaunchRequest.NewChat(voice = true))
            assertEquals(LaunchOutcome(focusComposer = true, startVoice = true), withVoice)
            assertNull(vm.state.value.sessionId)
            assertTrue(vm.state.value.messages.isEmpty())

            val focusOnly = vm.applyLaunchRequest(LaunchRequest.NewChat(voice = false))
            assertEquals(LaunchOutcome(focusComposer = true), focusOnly)
            vm.state.first { true }
            assertNull(repository.activeChat(profile.id))
        }
    }

    @Test
    fun sendPromptStartsANewChatAndSubmitsTheExactPrompt() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            val outcome = vm.applyLaunchRequest(LaunchRequest.SendPrompt(profile.id, "Status check"))
            assertEquals(LaunchOutcome(sentPrompt = true), outcome)
            vm.state.first { gateway.submittedPrompts.isNotEmpty() }
            assertEquals("Status check", gateway.submittedPrompts.single().second)
        }
    }

    @Test
    fun launchRequestsNeverReplaceAChatWithATurnInProgress() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            vm.applyLaunchRequest(LaunchRequest.SendPrompt(profile.id, "Status check"))
            vm.state.first { gateway.submittedPrompts.size == 1 && vm.state.value.isTurnActive }
            val sessionId = vm.state.value.sessionId

            assertEquals(LaunchOutcome(), vm.applyLaunchRequest(LaunchRequest.SendPrompt(profile.id, "Summarize inbox")))
            assertEquals(LaunchOutcome(), vm.applyLaunchRequest(LaunchRequest.NewChat(voice = true)))
            assertEquals(LaunchOutcome(), vm.applyLaunchRequest(LaunchRequest.DraftPrompt("Third")))

            assertEquals(listOf("Status check"), gateway.submittedPrompts.map { it.second })
            assertEquals(sessionId, vm.state.value.sessionId)
            // The busy tap is kept as a draft so it is not lost. Later requests do not overwrite it.
            assertEquals("Summarize inbox", vm.state.value.draftPrompt)
        }
    }

    @Test
    fun sendPromptFromAStaleProfileOnlyFillsTheComposer() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            val outcome = vm.applyLaunchRequest(LaunchRequest.SendPrompt("other-profile", "Status check"))
            assertEquals(LaunchOutcome(focusComposer = true), outcome)
            assertEquals("Status check", vm.state.value.draftPrompt)
            assertTrue(gateway.submittedPrompts.isEmpty())
        }
    }

    @Test
    fun sendPromptWithoutAProfileIdOnlyFillsTheComposerOutsideDemoMode() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            vm.applyLaunchRequest(LaunchRequest.SendPrompt(null, "Status check"))
            assertTrue(gateway.submittedPrompts.isEmpty())
            assertEquals("Status check", vm.state.value.draftPrompt)
        }
    }

    @Test
    fun sendPromptForAPromptThatWasDeletedOnlyFillsTheComposer() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            config.setQuickPrompts(listOf("Summarize inbox"))
            vm.applyLaunchRequest(LaunchRequest.SendPrompt(profile.id, "Status check"))
            assertTrue(gateway.submittedPrompts.isEmpty())
            assertEquals("Status check", vm.state.value.draftPrompt)
        }
    }

    @Test
    fun draftPromptFillsTheComposerWithoutSending() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            val outcome = vm.applyLaunchRequest(LaunchRequest.DraftPrompt("Summarize inbox"))
            assertEquals(LaunchOutcome(focusComposer = true), outcome)
            assertEquals("Summarize inbox", vm.state.value.draftPrompt)
            assertTrue(gateway.submittedPrompts.isEmpty())
        }
    }

    @Test
    fun openChatLoadsTheStoredChatForTheActiveProfile() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            vm.applyLaunchRequest(LaunchRequest.NewChat(voice = false))
            assertNull(vm.state.value.sessionId)

            vm.applyLaunchRequest(LaunchRequest.OpenChat(profile.id, saved.id))
            val opened = vm.state.first { it.sessionId == saved.id }
            assertEquals(saved.id, opened.sessionId)
        }
    }

    @Test
    fun openChatIgnoresAStaleProfileOrDemoMode() = runTest {
        withViewModel { vm, _ ->
            vm.state.first { !it.loadingSession }
            vm.applyLaunchRequest(LaunchRequest.NewChat(voice = false))

            vm.applyLaunchRequest(LaunchRequest.OpenChat("other-profile", saved.id))
            assertNull(vm.state.value.sessionId)
            assertTrue(gateway.submittedPrompts.isEmpty())
        }
    }
}

package com.hermes.mobile.ui.activity

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.history.CachedHistory
import com.hermes.mobile.data.history.CachedMessage
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.SessionSummary
import com.hermes.watch.protocol.TranscriptMessage
import com.hermes.watch.protocol.TurnEvent
import com.hermes.watch.protocol.TurnEventDelivery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatViewModelActivityProfileTest {
    private val first = GatewayProfile("first", "First", "https://first.example")
    private val second = GatewayProfile("second", "Second", "https://second.example")
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val request = ApprovalRequest("req-1", "session-1", "turn-1", "calendar.update", "Move standup", "{}", true)

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        context.deleteDatabase(DATABASE)
    }

    @Test
    fun switchingProfilesClearsActivityAndInvalidatesTheOldKey() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first, second))
        val delegate = FakeMobileGateway()
        val sent = mutableListOf<String>()
        val deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 32)
        val gateway = object : MobileGateway by delegate {
            override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = deliveries.asSharedFlow()
            override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
                sent += request.requestId
            }
        }
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, DATABASE).build()
        try {
            val vm = ChatViewModel(gateway, config, RoomChatHistoryRepository(database, config))
            try {
                vm.state.first { !it.loadingSession }
                vm.sendPrompt("Move my standup")
                vm.state.first { it.liveTurn?.turnId == "turn-1" }
                deliveries.emit(TurnEventDelivery(TurnEvent.ApprovalRequested("session-1", "turn-1", request)))
                vm.state.first { it.liveTurn?.pendingApproval != null }

                val key = RequestKey("first", "session-1", "req-1")
                assertEquals(listOf(key), vm.activity.state.value.pending.map { it.key })

                config.selectProfile("second")
                vm.state.first { it.sessionId == null && !it.loadingSession }

                assertEquals(ActivityState.EMPTY, vm.activity.state.value)
                assertEquals(DecisionResult.Stale, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
                assertEquals(emptyList<String>(), sent)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            database.close()
        }
    }

    private class Recording(private val delegate: FakeMobileGateway) : MobileGateway by delegate {
        val deliveries = MutableSharedFlow<TurnEventDelivery>(extraBufferCapacity = 32)
        val sent = mutableListOf<Pair<String, ApprovalDecision>>()
        override fun eventsFor(profile: GatewayProfileScope): Flow<TurnEventDelivery> = deliveries.asSharedFlow()
        override suspend fun respondToApproval(request: ApprovalRequest, decision: ApprovalDecision) {
            sent += request.requestId to decision
        }
    }

    private suspend fun withViewModel(
        config: FakeMobileConfigStore,
        seed: suspend (RoomChatHistoryRepository) -> Unit = {},
        block: suspend (ChatViewModel, Recording) -> Unit,
    ) {
        val gateway = Recording(FakeMobileGateway())
        val database = Room.databaseBuilder(context, ChatHistoryDatabase::class.java, DATABASE).build()
        try {
            val repository = RoomChatHistoryRepository(database, config)
            seed(repository)
            val vm = ChatViewModel(gateway, config, repository)
            try {
                block(vm, gateway)
            } finally {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            database.close()
        }
    }

    private suspend fun askApproval(vm: ChatViewModel, gateway: Recording) {
        vm.state.first { !it.loadingSession }
        vm.sendPrompt("Move my standup")
        vm.state.first { it.liveTurn?.turnId == "turn-1" }
        gateway.deliveries.emit(TurnEventDelivery(TurnEvent.ApprovalRequested("session-1", "turn-1", request)))
        vm.state.first { it.liveTurn?.pendingApproval != null }
    }

    @Test
    fun firstApprovalOnAPersistedProfileIsKeyedByItsCacheIdAndAnswerable() = runTest {
        withViewModel(FakeMobileConfigStore(initialProfiles = listOf(first))) { vm, gateway ->
            askApproval(vm, gateway)

            val key = RequestKey("first", "session-1", "req-1")
            assertEquals(listOf(key), vm.activity.state.value.pending.map { it.key })
            assertEquals(1, vm.activity.state.value.actionableCount)

            assertEquals(DecisionResult.Sent, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
            assertEquals(listOf("req-1" to ApprovalDecision.ALLOW_ONCE), gateway.sent)
        }
    }

    @Test
    fun keysFromAnotherProfileOrTheLocalPlaceholderAreRejectedWithoutSending() = runTest {
        withViewModel(FakeMobileConfigStore(initialProfiles = listOf(first))) { vm, gateway ->
            askApproval(vm, gateway)

            for (wrong in listOf(
                RequestKey(RequestKey.LOCAL_PROFILE, "session-1", "req-1"),
                RequestKey("second", "session-1", "req-1"),
                RequestKey("first", "other-session", "req-1"),
                RequestKey("first", "session-1", "other-request"),
            )) {
                assertEquals(DecisionResult.Stale, vm.activity.decide(wrong, ApprovalDecision.ALLOW_ONCE))
            }

            assertEquals(emptyList<Pair<String, ApprovalDecision>>(), gateway.sent)
            assertEquals(1, vm.activity.state.value.actionableCount)
        }
    }

    @Test
    fun theChatCardAnswersThroughTheSameKeyOnAPersistedProfile() = runTest {
        withViewModel(FakeMobileConfigStore(initialProfiles = listOf(first))) { vm, gateway ->
            askApproval(vm, gateway)

            vm.respondToApproval("req-1", ApprovalDecision.DECLINE)
            vm.state.first { it.liveTurn?.pendingApproval == null }

            assertEquals(listOf("req-1" to ApprovalDecision.DECLINE), gateway.sent)
            assertEquals(RequestStatus.DECIDED, vm.activity.state.value.items.single().approval?.status)
            assertEquals("first", vm.activity.state.value.items.single().profileId)
        }
    }

    @Test
    fun aRestoredChatOnAPersistedProfileUsesItsCacheIdForTheFirstApproval() = runTest {
        val saved = SessionSummary("session-1", "Saved chat", 1L, null)
        val config = FakeMobileConfigStore(initialProfiles = listOf(first))
        withViewModel(
            config,
            seed = { repository ->
                repository.saveChat("first", saved, CachedHistory(listOf(CachedMessage(TranscriptMessage.Speaker.USER, "Earlier"))))
                repository.openChat("first", saved)
            },
        ) { vm, gateway ->
            vm.state.first { it.sessionId == "session-1" && !it.loadingSession }
            vm.sendPrompt("Move my standup")
            vm.state.first { it.liveTurn?.turnId == "turn-1" }
            gateway.deliveries.emit(TurnEventDelivery(TurnEvent.ApprovalRequested("session-1", "turn-1", request)))
            vm.state.first { it.liveTurn?.pendingApproval != null }

            val key = RequestKey("first", "session-1", "req-1")
            assertEquals(listOf(key), vm.activity.state.value.pending.map { it.key })
            assertEquals(DecisionResult.Sent, vm.activity.decide(key, ApprovalDecision.ALLOW_ONCE))
        }
    }

    @Test
    fun demoModeUsesTheLocalPlaceholderAndRejectsARealProfileKey() = runTest {
        val config = FakeMobileConfigStore(initialProfiles = listOf(first), initialDemoMode = true)
        withViewModel(config) { vm, gateway ->
            askApproval(vm, gateway)

            val local = RequestKey(RequestKey.LOCAL_PROFILE, "session-1", "req-1")
            assertEquals(listOf(local), vm.activity.state.value.pending.map { it.key })
            assertEquals(
                DecisionResult.Stale,
                vm.activity.decide(RequestKey("first", "session-1", "req-1"), ApprovalDecision.ALLOW_ONCE),
            )
            assertEquals(DecisionResult.Sent, vm.activity.decide(local, ApprovalDecision.ALLOW_ONCE))
        }
    }

    private companion object {
        const val DATABASE = "activity-profile-test.db"
    }
}

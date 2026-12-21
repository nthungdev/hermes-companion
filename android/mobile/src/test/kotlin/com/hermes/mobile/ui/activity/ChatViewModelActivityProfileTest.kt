package com.hermes.mobile.ui.activity

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.data.GatewayProfile
import com.hermes.mobile.data.GatewayProfileScope
import com.hermes.mobile.data.MobileGateway
import com.hermes.mobile.data.history.ChatHistoryDatabase
import com.hermes.mobile.data.history.RoomChatHistoryRepository
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeMobileGateway
import com.hermes.mobile.ui.chat.ChatViewModel
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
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

    private companion object {
        const val DATABASE = "activity-profile-test.db"
    }
}

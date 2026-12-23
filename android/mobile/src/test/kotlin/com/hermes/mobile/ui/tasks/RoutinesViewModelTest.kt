package com.hermes.mobile.ui.tasks

import com.hermes.mobile.data.MobileGatewayManager
import com.hermes.mobile.data.gatewayScope
import com.hermes.mobile.data.runForProfile
import com.hermes.mobile.testing.FakeMobileConfigStore
import com.hermes.mobile.testing.FakeRoutineClient
import com.hermes.mobile.testing.inboxCheck
import com.hermes.mobile.testing.routineProfiles
import com.hermes.mobile.testing.weeklyRecap
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.GatewayOpResult
import com.hermes.watch.protocol.TransportMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The view model over the real [MobileGatewayManager], so profile binding is covered too. */
@OptIn(ExperimentalCoroutinesApi::class)
class RoutinesViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val client = FakeRoutineClient()
    private val store = FakeMobileConfigStore(initialProfiles = routineProfiles)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Subject(val gateway: MobileGatewayManager, val model: RoutinesViewModel) {
        val state get() = model.state.value
    }

    private fun routinesTest(connect: Boolean = true, block: suspend TestScope.(Subject) -> Unit) = runTest(dispatcher) {
        val gateway = MobileGatewayManager(store, client, { client }, client, backgroundScope)
        val model = RoutinesViewModel(gateway)
        if (connect) gateway.ensureConnected().getOrThrow()
        block(Subject(gateway, model))
    }

    private fun changes() = client.calls.filterNot { it == "list" }

    @Test
    fun nothingIsOfferedOrSentBeforeTheAppConnects() = routinesTest(connect = false) {
        assertNull(it.state.access)
        it.model.refresh()
        it.model.pause("job-1")
        assertTrue(client.calls.isEmpty())
        assertEquals(ConnectionState.Disconnected, it.gateway.connectionState.value)
    }

    @Test
    fun anUnadvertisedCapabilityOffersNothing() {
        client.capabilities = setOf("event-replay-v1", "cron.manage")
        routinesTest {
            assertNull(it.state.access)
            assertTrue(client.calls.isEmpty())
        }
    }

    @Test
    fun httpOnlyOffersNothingEvenWhenNamesAreAdvertised() {
        client.mode = TransportMode.HTTP_SSE
        routinesTest {
            assertNull(it.state.access)
            assertTrue(client.calls.isEmpty())
        }
    }

    @Test
    fun listsPausesResumesAndRemovesOnlyAfterConfirmation() = routinesTest {
        assertEquals(RoutinesPhase.LOADED, it.state.phase)
        assertEquals(listOf(weeklyRecap, inboxCheck), it.state.routines)

        it.model.pause("job-1")
        assertEquals(false, it.state.routines.first().enabled)
        it.model.resume("job-1")
        assertEquals(true, it.state.routines.first().enabled)

        it.model.requestRemove("job-2")
        assertEquals(inboxCheck, it.state.removal)
        it.model.cancelRemove()
        it.model.confirmRemove()
        assertEquals(listOf("pause job-1", "resume job-1"), changes())

        it.model.requestRemove("job-2")
        it.model.confirmRemove()
        assertEquals(listOf("pause job-1", "resume job-1", "remove job-2"), changes())
        assertEquals(listOf("job-1"), it.state.routines.map { row -> row.jobId })
        assertNull(it.state.removal)
    }

    @Test
    fun aJobThatIsNotListedIsNeverSent() = routinesTest {
        it.model.pause("other-profile-job")
        it.model.requestRemove("other-profile-job")
        it.model.confirmRemove()
        assertTrue(changes().isEmpty())
    }

    @Test
    fun aPendingChangeIsNotSentTwice() = routinesTest {
        val gate = CompletableDeferred<Unit>()
        client.hold = gate
        it.model.pause("job-1")
        it.model.pause("job-1")
        it.model.requestRemove("job-1")
        assertEquals(mapOf("job-1" to RoutineAction.PAUSE), it.state.pending)
        assertNull(it.state.removal)
        client.hold = null
        gate.complete(Unit)
        assertTrue(it.state.pending.isEmpty())
        assertEquals(listOf("pause job-1"), changes())
    }

    @Test
    fun changingTheJobAwaitingRemovalClosesItsConfirmation() = routinesTest {
        it.model.requestRemove("job-1")
        it.model.pause("job-2")
        assertEquals("A change to another job keeps the dialog", "job-1", it.state.removal?.jobId)

        val gate = CompletableDeferred<Unit>()
        client.hold = gate
        it.model.pause("job-1")
        assertNull(it.state.removal)
        it.model.confirmRemove()
        client.hold = null
        gate.complete(Unit)
        it.model.confirmRemove()
        assertEquals(listOf("pause job-2", "pause job-1"), changes())
    }

    @Test
    fun switchingProfilesClearsTheListAndDropsLateAnswers() = routinesTest {
        val gate = CompletableDeferred<Unit>()
        client.hold = gate
        it.model.pause("job-1")
        it.model.refresh()
        it.model.requestRemove("job-2")

        store.selectProfile("homelab")
        assertNull("Routines of the old profile stay on screen", it.state.access)
        assertTrue(it.state.routines.isEmpty())
        assertTrue(it.state.pending.isEmpty())
        assertNull(it.state.removal)
        it.model.confirmRemove()

        client.hold = null
        it.gateway.ensureConnected().getOrThrow()
        assertEquals("homelab", it.state.access?.profile?.profileId)
        gate.complete(Unit)
        assertTrue("A late answer reached the new profile", it.state.routines.isEmpty())
        assertNull(it.state.notice)
        assertEquals(listOf("pause job-1"), changes())
    }

    @Test
    fun aCallBoundToTheOldProfileIsRefusedNotRedirected() = routinesTest {
        val old = store.settings.first().gatewayScope()
        store.selectProfile("homelab")
        it.gateway.ensureConnected().getOrThrow()
        client.calls.clear()
        val result = old.runForProfile { it.gateway.removeRoutine("job-1") }
        assertTrue(result is GatewayOpResult.Failed)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun losingTheConnectionHidesAndReconnectingReadsAgain() = routinesTest {
        client.emit(ConnectionState.Reconnecting(1, null))
        assertNull(it.state.access)
        assertTrue(it.state.routines.isEmpty())
        client.emit(client.connected())
        assertEquals(RoutinesPhase.LOADED, it.state.phase)
        assertEquals(2, client.calls.count { call -> call == "list" })
    }

    @Test
    fun listFailuresHaveTheirOwnStates() = routinesTest {
        client.listAnswer = GatewayOpResult.Failed("boom")
        it.model.refresh()
        assertTrue("A failed refresh keeps the rows and says so", it.state.stale)
        assertEquals(2, it.state.routines.size)
        client.listAnswer = null
        it.model.refresh()
        assertEquals(false, it.state.stale)

        client.listAnswer = GatewayOpResult.Denied
        it.model.refresh()
        assertEquals(RoutinesPhase.DENIED, it.state.phase)
        assertTrue(it.state.routines.isEmpty())
        client.listAnswer = GatewayOpResult.Unavailable
        it.model.refresh()
        assertEquals(RoutinesPhase.UNAVAILABLE, it.state.phase)
    }

    @Test
    fun aMalformedFirstListIsAnErrorThatCanBeRetried() {
        client.listAnswer = GatewayOpResult.Malformed
        routinesTest {
            assertEquals(RoutinesPhase.ERROR, it.state.phase)
            client.listAnswer = null
            it.model.refresh()
            assertEquals(RoutinesPhase.LOADED, it.state.phase)
        }
    }

    @Test
    fun aDeniedChangeHidesThatControl() = routinesTest {
        client.changeFailure = GatewayOpResult.Denied
        it.model.pause("job-1")
        assertEquals(false, it.state.allows(RoutineAction.PAUSE))
        assertEquals(true, it.state.allows(RoutineAction.REMOVE))
        assertEquals("This sign-in isn't allowed to pause routines.", it.state.notice)
        assertEquals(true, it.state.routines.first().enabled)
    }

    @Test
    fun aChangeTheGatewayReportsAsFailedSaysSo() = routinesTest {
        client.changeFailure = GatewayOpResult.Failed("job not found", rejected = true)
        it.model.pause("job-1")
        assertEquals("The gateway couldn't pause this routine.", it.state.notice)
        assertEquals(true, it.state.allows(RoutineAction.PAUSE))
        assertEquals(listOf("list", "pause job-1", "list"), client.calls.toList())
    }

    @Test
    fun anUnconfirmedChangeIsReportedReadBackAndNotResent() = routinesTest {
        client.changeFailure = GatewayOpResult.Malformed
        it.model.pause("job-1")
        assertEquals("Couldn't confirm the change. Check the list before trying again.", it.state.notice)
        assertEquals(listOf("list", "pause job-1", "list"), client.calls.toList())
    }

    @Test
    fun nextRunReadsGatewayTimesAndOmitsWhatItCannotRead() {
        val utc = java.time.ZoneId.of("UTC")
        assertEquals(formatNextRun("2027-01-01T17:00:00+00:00", utc), formatNextRun("2027-01-01T12:00:00-05:00", utc))
        assertEquals(formatNextRun("2027-01-01T17:00:00+00:00", utc), formatNextRun("2027-01-01T17:00:00", utc))
        assertNull(formatNextRun("tomorrow", utc))
    }
}

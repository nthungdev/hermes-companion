package com.hermes.mobile.widget

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LiveWidgetContentTest {
    @Test
    fun aSecondLatestReplyReachesAnOpenWidgetSession() = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val recomposing = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val first = reply("First reply", 1L)
        val states = MutableStateFlow<WidgetState>(first)
        val shown = mutableListOf<String>()
        val composition = Composition(NoNodes, recomposer)
        composition.setContent {
            shown += (liveWidgetState(states, first) as WidgetState.Reply).preview
        }
        runCurrent()
        assertEquals("First reply", shown.last())

        // A reply stored while the widget session is open must reach it without a new session.
        states.value = reply("Second reply", 2L)
        runCurrent()
        clock.sendFrame(0L)
        runCurrent()

        assertEquals("Second reply", shown.last())
        composition.dispose()
        recomposer.cancel()
        recomposing.cancel()
    }

    @Test
    fun aFailingStateFlowKeepsTheLastStateInsteadOfFailingTheSession() = runTest {
        val clock = BroadcastFrameClock()
        val recomposer = Recomposer(coroutineContext + clock)
        val recomposing = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val first = reply("First reply", 1L)
        val states = kotlinx.coroutines.flow.flow<WidgetState> {
            emit(reply("Second reply", 2L))
            error("database unavailable")
        }
        val shown = mutableListOf<String>()
        val composition = Composition(NoNodes, recomposer)
        composition.setContent {
            shown += (liveWidgetState(states, first) as WidgetState.Reply).preview
        }
        runCurrent()
        clock.sendFrame(0L)
        runCurrent()

        assertEquals("Second reply", shown.last())
        // An exception from the flow would have stopped the recompose loop.
        assertTrue(recomposing.isActive)
        composition.dispose()
        recomposer.cancel()
        recomposing.cancel()
    }

    private fun reply(text: String, at: Long) = WidgetState.Reply(
        profileId = "p1",
        sessionId = "s1",
        preview = text,
        repliedAtEpochMs = at,
        prompts = emptyList(),
    )

    /** The composition here builds no nodes; it only runs the state reads. */
    private object NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}

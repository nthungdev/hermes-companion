package com.hermes.watch.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TurnAssemblerTest {
    private fun fold(vararg events: TurnEvent): TurnSnapshot? =
        events.fold(null as TurnSnapshot?) { s, e -> TurnAssembler.reduce(s, e) }

    private fun approval(id: String = "a1", actionable: Boolean = true) =
        ApprovalRequest(id, "s", "t", "terminal", "rm x", "{}", actionable)

    @Test
    fun phasesFollowTheTurn() {
        var s = TurnAssembler.reduce(null, TurnEvent.TurnStarted("s", "t"))!!
        assertEquals(TurnPhase.THINKING, s.phase)
        s = TurnAssembler.reduce(s, TurnEvent.ToolStarted("s", "t", "c1", "terminal", "ls"))!!
        assertEquals(TurnPhase.RUNNING_TOOL, s.phase)
        assertEquals("Running terminal", s.statusLine)
        s = TurnAssembler.reduce(s, TurnEvent.ApprovalRequested("s", "t", approval()))!!
        assertEquals(TurnPhase.AWAITING_APPROVAL, s.phase)
        assertEquals("a1", s.pendingApproval?.requestId)
        s = TurnAssembler.reduce(s, TurnEvent.ApprovalResolved("s", "t", "a1", ApprovalDecision.ALLOW_ONCE))!!
        assertNull(s.pendingApproval)
        assertEquals(TurnPhase.RUNNING_TOOL, s.phase)
        s = TurnAssembler.reduce(s, TurnEvent.ToolFinished("s", "t", "c1", "terminal", true, null))!!
        assertEquals(TurnPhase.THINKING, s.phase)
        assertEquals(ToolStatus("c1", "terminal", "ls", ToolStatus.State.SUCCEEDED), s.tools.single())
        s = TurnAssembler.reduce(s, TurnEvent.TextDelta("s", "t", "Hi"))!!
        assertEquals(TurnPhase.RESPONDING, s.phase)
        s = TurnAssembler.reduce(s, TurnEvent.TurnCompleted("s", "t", null))!!
        assertEquals(TurnPhase.COMPLETED, s.phase)
        assertEquals("Hi", s.text)
    }

    @Test
    fun textAccumulatesAndFinalTextWins() {
        val s = fold(
            TurnEvent.TextDelta("s", "t", "Hel"),
            TurnEvent.TextDelta("s", "t", "lo"),
        )!!
        assertEquals("Hello", s.text)
        assertEquals("Hello!", TurnAssembler.reduce(s, TurnEvent.TurnCompleted("s", "t", "Hello!"))!!.text)
        assertEquals("Hello", TurnAssembler.reduce(s, TurnEvent.TurnCompleted("s", "t", " "))!!.text)
    }

    @Test
    fun replayedSequenceNumbersAreDropped() {
        val s = fold(
            TurnEvent.TextDelta("s", "t", "a", seq = 1),
            TurnEvent.TextDelta("s", "t", "b", seq = 2),
            TurnEvent.TextDelta("s", "t", "b", seq = 2),
            TurnEvent.TextDelta("s", "t", "a", seq = 1),
            TurnEvent.TextDelta("s", "t", "c", seq = 3),
        )!!
        assertEquals("abc", s.text)
        assertEquals(3L, s.lastSeq)
    }

    @Test
    fun eventsWithoutSeqAreAlwaysApplied() {
        val s = fold(TurnEvent.TextDelta("s", "t", "a"), TurnEvent.TextDelta("s", "t", "a"))!!
        assertEquals("aa", s.text)
        assertNull(s.lastSeq)
    }

    @Test
    fun newTurnIdStartsFreshSnapshot() {
        val first = fold(TurnEvent.TextDelta("s", "t1", "old", seq = 9), TurnEvent.TurnCompleted("s", "t1", null))!!
        val second = TurnAssembler.reduce(first, TurnEvent.TurnStarted("s", "t2", seq = 10))!!
        assertEquals("t2", second.turnId)
        assertEquals("", second.text)
        assertEquals(TurnPhase.THINKING, second.phase)
    }

    @Test
    fun eventsAfterTerminalAreIgnored() {
        val done = fold(TurnEvent.TextDelta("s", "t", "x"), TurnEvent.TurnCompleted("s", "t", null))!!
        assertSame(done, TurnAssembler.reduce(done, TurnEvent.TextDelta("s", "t", "y")))
        assertSame(done, TurnAssembler.reduce(done, TurnEvent.TurnFailed("s", "t", "late")))
    }

    @Test
    fun failureAndCancellationSetPhaseAndClearApproval() {
        val waiting = fold(TurnEvent.ApprovalRequested("s", "t", approval()))!!
        val failed = TurnAssembler.reduce(waiting, TurnEvent.TurnFailed("s", "t", "boom"))!!
        assertEquals(TurnPhase.FAILED, failed.phase)
        assertEquals("boom", failed.error)
        assertNull(failed.pendingApproval)
        val cancelled = TurnAssembler.reduce(waiting, TurnEvent.TurnFailed("s", "t", "Cancelled", cancelled = true))!!
        assertEquals(TurnPhase.CANCELLED, cancelled.phase)
    }

    @Test
    fun toolFinishedMatchesByNameWhenCallIdUnknown() {
        val s = fold(
            TurnEvent.ToolStarted("s", "t", "terminal", "terminal", "ls"),
            TurnEvent.ToolFinished("s", "t", "other-id", "terminal", false, "exit 1"),
        )!!
        assertEquals(ToolStatus("terminal", "terminal", "exit 1", ToolStatus.State.FAILED), s.tools.single())
    }

    @Test
    fun resolvingUnknownApprovalKeepsPending() {
        val s = fold(TurnEvent.ApprovalRequested("s", "t", approval("a1")))!!
        assertSame(s, TurnAssembler.reduce(s, TurnEvent.ApprovalResolved("s", "t", "zzz", null)))
    }

    @Test
    fun informationalApprovalClearsOnNextProgress() {
        val s = fold(
            TurnEvent.ApprovalRequested("s", "t", approval(actionable = false)),
            TurnEvent.TextDelta("s", "t", "ok"),
        )!!
        assertNull(s.pendingApproval)
        assertEquals(TurnPhase.RESPONDING, s.phase)
    }

    @Test
    fun resolvedWithoutAnyTurnReturnsNull() {
        assertNull(TurnAssembler.reduce(null, TurnEvent.ApprovalResolved("s", "t", "a", null)))
    }
}

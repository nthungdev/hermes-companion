package com.hermes.mobile.ui.activity

import com.hermes.mobile.ui.activity.FakePhoneActivity.Companion.approval
import com.hermes.mobile.ui.activity.FakePhoneActivity.Companion.item
import com.hermes.watch.protocol.ApprovalDecision
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FakePhoneActivityTest {
    private val key = RequestKey("p1", "s1", "r1")

    @Test
    fun answersOnceAndCountsOnlyActionableRequests() = runTest {
        val fake = FakePhoneActivity()
        fake.emit(item(approval(key)))
        assertEquals(1, fake.state.value.actionableCount)

        assertEquals(DecisionResult.Sent, fake.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(DecisionResult.AlreadyResolved, fake.decide(key, ApprovalDecision.DECLINE))

        assertEquals(listOf(key to ApprovalDecision.ALLOW_ONCE), fake.sent)
        assertEquals(2, fake.calls.size)
        assertEquals(0, fake.state.value.actionableCount)
        assertEquals(emptyList<ObservedApproval>(), fake.state.value.pending)
    }

    @Test
    fun refusesBlockedAndUnknownRequestsWithoutSending() = runTest {
        val fake = FakePhoneActivity()
        fake.emit(item(approval(key, block = DecisionBlock.OFFLINE)))

        assertEquals(DecisionResult.Unavailable(UnavailableReason.OFFLINE), fake.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(DecisionResult.Stale, fake.decide(RequestKey("p2", "s1", "r1"), ApprovalDecision.ALLOW_ONCE))
        assertEquals(emptyList<Pair<RequestKey, ApprovalDecision>>(), fake.sent)
    }

    @Test
    fun forcedResultWinsOnce() = runTest {
        val fake = FakePhoneActivity()
        fake.emit(item(approval(key)))
        fake.nextResult = DecisionResult.Stale

        assertEquals(DecisionResult.Stale, fake.decide(key, ApprovalDecision.ALLOW_ONCE))
        assertEquals(DecisionResult.Sent, fake.decide(key, ApprovalDecision.ALLOW_ONCE))
    }
}

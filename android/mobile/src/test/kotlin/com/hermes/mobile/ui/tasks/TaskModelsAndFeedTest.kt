package com.hermes.mobile.ui.tasks

import com.hermes.mobile.ui.activity.ActivityCategory
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.ActivityTracker
import com.hermes.mobile.ui.activity.DecisionBlock
import com.hermes.mobile.ui.activity.DecisionResult
import com.hermes.mobile.ui.activity.FakePhoneActivity
import com.hermes.mobile.ui.activity.ObservedActivity
import com.hermes.mobile.ui.activity.ObservedApproval
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import com.hermes.watch.protocol.TurnEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskModelsAndFeedTest {

    @Test
    fun buildTaskGroupsOrdersCategoriesStrictlyAndOmitsEmptyGroups() {
        val state = ActivityState(
            items = listOf(
                activity("on-hold", "p1", "s1", ActivityCategory.ON_HOLD, order = 1),
                activity("review", "p1", "s2", ActivityCategory.READY_FOR_REVIEW, order = 2),
                activity("working", "p1", "s3", ActivityCategory.WORKING, order = 3),
                activity("input", "p1", "s4", ActivityCategory.NEEDS_INPUT, approval = approval("p1", "s4", "r1"), order = 4),
            ),
            actionableCount = 1,
            pending = listOf(approval("p1", "s4", "r1")),
        )

        val groups = buildTaskGroups(state, activeProfileId = "p1")
        assertEquals(
            listOf(
                ActivityCategory.NEEDS_INPUT,
                ActivityCategory.WORKING,
                ActivityCategory.READY_FOR_REVIEW,
                ActivityCategory.ON_HOLD,
            ),
            groups.map { it.category },
        )

        val subset = buildTaskGroups(
            state.copy(items = state.items.filter { it.category == ActivityCategory.ON_HOLD }),
            activeProfileId = "p1",
        )
        assertEquals(listOf(ActivityCategory.ON_HOLD), subset.map { it.category })
    }

    @Test
    fun buildTaskGroupsAndBadgeCountIsolateProfilesAndMatchActionableRequestsOnly() {
        val actionable = approval("p1", "s1", "r1")
        val sending = approval("p1", "s2", "r2", sending = true)
        val offline = approval("p1", "s3", "r3", block = DecisionBlock.OFFLINE)
        val httpOnly = approval("p1", "s4", "r4", block = DecisionBlock.HTTP_ONLY)
        val reconciling = approval("p1", "s5", "r5", block = DecisionBlock.RECONCILING)
        val withdrawn = approval("p1", "s6", "r6", status = RequestStatus.WITHDRAWN)
        val cancelled = approval("p1", "s7", "r7", status = RequestStatus.CANCELLED)
        val otherProfile = approval("p2", "s8", "r8")
        val mismatchedApprovalKey = approval("p2", "s9", "r9")

        val state = ActivityState(
            items = listOf(
                activity("a1", "p1", "s1", ActivityCategory.NEEDS_INPUT, actionable, order = 9),
                activity("a2", "p1", "s2", ActivityCategory.NEEDS_INPUT, sending, order = 8),
                activity("a3", "p1", "s3", ActivityCategory.ON_HOLD, offline, order = 7),
                activity("a4", "p1", "s4", ActivityCategory.WORKING, httpOnly, order = 6),
                activity("a5", "p1", "s5", ActivityCategory.ON_HOLD, reconciling, order = 5),
                activity("a6", "p1", "s6", ActivityCategory.READY_FOR_REVIEW, withdrawn, order = 4),
                activity("a7", "p1", "s7", ActivityCategory.ON_HOLD, cancelled, order = 3),
                activity("a8", "p2", "s8", ActivityCategory.NEEDS_INPUT, otherProfile, order = 2),
                activity("a9", "p1", "s9", ActivityCategory.NEEDS_INPUT, mismatchedApprovalKey, order = 1),
            ),
            actionableCount = 3,
            pending = listOf(actionable, sending, offline, httpOnly, reconciling, otherProfile),
        )

        assertEquals(1, actionableBadgeCount(state, activeProfileId = "p1"))
        val groups = buildTaskGroups(state, activeProfileId = "p1")
        assertTrue(groups.flatMap { it.items }.none { it.activity.id == "a8" || it.activity.id == "a9" })
    }

    @Test
    fun approvalAloneNeverClaimsToolSuccess() {
        val approvedNoResult = approval(
            "p1", "s1", "r1",
            status = RequestStatus.DECIDED,
            decision = ApprovalDecision.ALLOW_ONCE,
        )
        val approvedSucceeded = approval(
            "p1", "s2", "r2",
            status = RequestStatus.DECIDED,
            decision = ApprovalDecision.ALLOW_ONCE,
        )
        val approvedFailed = approval(
            "p1", "s3", "r3",
            status = RequestStatus.DECIDED,
            decision = ApprovalDecision.ALLOW_ONCE,
        )
        val approvedUnknown = approval(
            "p1", "s4", "r4",
            status = RequestStatus.DECIDED,
            decision = ApprovalDecision.ALLOW_ONCE,
        )

        val groups = buildTaskGroups(
            ActivityState(
                items = listOf(
                    activity("t1", "p1", "s1", ActivityCategory.WORKING, approvedNoResult, ToolOutcome.NONE, order = 4),
                    activity("t2", "p1", "s2", ActivityCategory.READY_FOR_REVIEW, approvedSucceeded, ToolOutcome.SUCCEEDED, order = 3),
                    activity("t3", "p1", "s3", ActivityCategory.READY_FOR_REVIEW, approvedFailed, ToolOutcome.FAILED, order = 2),
                    activity("t4", "p1", "s4", ActivityCategory.ON_HOLD, approvedUnknown, ToolOutcome.UNKNOWN, order = 1),
                ),
            ),
            activeProfileId = "p1",
        )
        val rowsById = groups.flatMap { it.items }.associateBy { it.activity.id }
        assertEquals("Waiting for result", rowsById["t1"]?.statusLabel)
        assertTrue(rowsById["t1"]?.subtitle?.contains("Waiting for tool result") == true)
        assertEquals("Completed", rowsById["t2"]?.statusLabel)
        assertEquals("Tool failed", rowsById["t3"]?.statusLabel)
        assertEquals("Result unknown", rowsById["t4"]?.statusLabel)
    }

    @Test
    fun mergingActivityFeedDeduplicatesIsolatesProfileAndRoutesDecideToOwningSource() = runTest {
        val key1 = RequestKey("p1", "s1", "req-1")
        val key2 = RequestKey("p1", "s2", "req-2")
        val otherKey = RequestKey("p2", "s3", "req-3")

        val sourceA = FakePhoneActivity(
            FakePhoneActivity.stateOf(
                activity("turn:p1/s1/1", "p1", "s1", ActivityCategory.NEEDS_INPUT, approval("p1", "s1", "req-1"), order = 2),
                activity("turn:p1/shared", "p1", "s9", ActivityCategory.WORKING, summary = "Older", order = 1),
            ),
        )
        val sourceB = FakePhoneActivity(
            FakePhoneActivity.stateOf(
                activity("turn:p1/s2/1", "p1", "s2", ActivityCategory.NEEDS_INPUT, approval("p1", "s2", "req-2"), order = 5),
                activity("turn:p1/shared", "p1", "s9", ActivityCategory.READY_FOR_REVIEW, summary = "Newer", order = 10),
                activity("turn:p2/s3/1", "p2", "s3", ActivityCategory.NEEDS_INPUT, approval("p2", "s3", "req-3"), order = 11),
            ),
        )
        val metadata = MutableStateFlow(
            mapOf(SessionMetadataKey("p1", "s2") to TaskSessionMetadata("p1", "s2", title = "Deploy check")),
        )

        var activeProfile = "p1"
        val feed = MergingActivityFeed(
            sources = listOf(sourceA, sourceB),
            activeProfileId = { activeProfile },
            sessionMetadata = metadata,
        )

        assertEquals(2, feed.state.value.actionableCount)
        assertEquals(3, feed.state.value.items.size)
        assertEquals("Newer", feed.state.value.items.first { it.id == "turn:p1/shared" }.summary)

        // Decision for key2 routes strictly to sourceB and clears only key2.
        assertEquals(DecisionResult.Sent, feed.decide(key2, ApprovalDecision.ALLOW_ONCE))
        assertEquals(0, sourceA.sent.size)
        assertEquals(listOf(key2 to ApprovalDecision.ALLOW_ONCE), sourceB.sent)
        assertEquals(1, feed.state.value.actionableCount)

        // Other-profile key is refused as stale.
        assertEquals(DecisionResult.Stale, feed.decide(otherKey, ApprovalDecision.ALLOW_ONCE))
        assertEquals(1, sourceB.sent.size)

        // Switching active profile drops old items and refuses old keys.
        activeProfile = "p2"
        feed.refresh()
        assertEquals(1, feed.state.value.actionableCount)
        assertEquals(listOf("turn:p2/s3/1"), feed.state.value.items.map { it.id })
        assertEquals(DecisionResult.Stale, feed.decide(key1, ApprovalDecision.ALLOW_ONCE))
    }

    @Test
    fun singleSourceAsActivityFeedDelegatesStateAndDecision() = runTest {
        val key = RequestKey("p1", "s1", "req-1")
        val fake = FakePhoneActivity(
            FakePhoneActivity.stateOf(FakePhoneActivity.item(FakePhoneActivity.approval(key))),
        )
        val feed = fake.asActivityFeed()
        assertEquals(1, feed.state.value.actionableCount)
        assertEquals(DecisionResult.Sent, feed.decide(key, ApprovalDecision.DECLINE))
        assertEquals(listOf(key to ApprovalDecision.DECLINE), fake.sent)
        assertEquals(0, feed.state.value.actionableCount)
    }

    @Test
    fun alertFreshnessRejectsStaleDisconnectedHttpResolvedCrossClientAndEpochMismatch() {
        val tracker = ActivityTracker(initialProfileId = "p1")
        tracker.onConnection(
            ConnectionState.Connected(
                mode = TransportMode.WEBSOCKET_RPC,
                runtime = RuntimeInfo(),
                approvalsSupported = true,
                replayEpoch = "epoch-1",
                replayGeneration = 1,
            ),
        )
        val req = ApprovalRequest("req-1", "s1", "t1", "shell", "Check status", "{}", actionable = true)
        tracker.onEvent(TurnEvent.ApprovalRequested("s1", "t1", req, seq = 1, replayEpoch = "epoch-1"))

        val connectedWs = ConnectionState.Connected(
            mode = TransportMode.WEBSOCKET_RPC,
            runtime = RuntimeInfo(),
            approvalsSupported = true,
            replayEpoch = "epoch-1",
            replayGeneration = 1,
        )
        val alert = deriveApprovalAlert(
            activityState = tracker.state.value,
            activeProfileId = "p1",
            connectionState = connectedWs,
            inAppAlertsEnabled = true,
            visibleChatSessionId = "other-session",
        )
        assertNotNull(alert)
        assertTrue(isAlertFresh(alert!!, tracker.state.value, "p1", connectedWs))

        // Disabled preference suppresses derived alert.
        assertNull(
            deriveApprovalAlert(
                activityState = tracker.state.value,
                activeProfileId = "p1",
                connectionState = connectedWs,
                inAppAlertsEnabled = false,
            ),
        )

        // Already viewing the source chat suppresses derived alert.
        assertNull(
            deriveApprovalAlert(
                activityState = tracker.state.value,
                activeProfileId = "p1",
                connectionState = connectedWs,
                inAppAlertsEnabled = true,
                visibleChatSessionId = "s1",
            ),
        )

        // Mismatched profile, session, or HTTP-only/disconnected state is rejected.
        assertFalse(isAlertFresh(alert, tracker.state.value, "p2", connectedWs))
        assertFalse(isAlertFresh(alert.copy(sessionId = "other"), tracker.state.value, "p1", connectedWs))
        assertFalse(isAlertFresh(alert, tracker.state.value, "p1", ConnectionState.Disconnected))
        assertFalse(
            isAlertFresh(
                alert,
                tracker.state.value,
                "p1",
                ConnectionState.Connected(TransportMode.HTTP_SSE, RuntimeInfo(), approvalsSupported = false),
            ),
        )

        // Epoch change marks request reconciling, making alert stale.
        tracker.onConnection(
            ConnectionState.Connected(
                mode = TransportMode.WEBSOCKET_RPC,
                runtime = RuntimeInfo(),
                approvalsSupported = true,
                replayEpoch = "epoch-2",
                replayGeneration = 2,
            ),
        )
        assertFalse(
            isAlertFresh(
                alert,
                tracker.state.value,
                "p1",
                ConnectionState.Connected(
                    mode = TransportMode.WEBSOCKET_RPC,
                    runtime = RuntimeInfo(),
                    approvalsSupported = true,
                    replayEpoch = "epoch-2",
                    replayGeneration = 2,
                ),
            ),
        )

        // Cross-client resolution clears alert and badge count.
        tracker.onEvent(TurnEvent.ApprovalResolved("s1", "t1", "req-1", ApprovalDecision.DECLINE))
        assertEquals(0, actionableBadgeCount(tracker.state.value, "p1"))
        assertFalse(isAlertFresh(alert, tracker.state.value, "p1", connectedWs))
    }

    private fun approval(
        profileId: String,
        sessionId: String,
        requestId: String,
        status: RequestStatus = RequestStatus.OPEN,
        decision: ApprovalDecision? = null,
        sending: Boolean = false,
        block: DecisionBlock? = null,
    ) = ObservedApproval(
        key = RequestKey(profileId, sessionId, requestId),
        turnId = "turn-$requestId",
        toolName = "calendar.update",
        summary = "Update item $requestId",
        argumentsJson = """{"id":"$requestId"}""",
        status = status,
        decision = decision,
        sending = sending,
        block = block,
    )

    private fun activity(
        id: String,
        profileId: String,
        sessionId: String,
        category: ActivityCategory,
        approval: ObservedApproval? = null,
        toolOutcome: ToolOutcome = ToolOutcome.NONE,
        summary: String? = approval?.summary ?: "Summary $id",
        order: Long,
    ) = ObservedActivity(
        id = id,
        profileId = profileId,
        sessionId = sessionId,
        turnId = approval?.turnId ?: "turn-$id",
        category = category,
        summary = summary,
        approval = approval,
        toolOutcome = toolOutcome,
        order = order,
    )
}

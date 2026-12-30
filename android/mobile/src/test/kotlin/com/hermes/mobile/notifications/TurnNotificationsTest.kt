package com.hermes.mobile.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.HermesMobileApp
import com.hermes.mobile.MainActivity
import com.hermes.mobile.R
import com.hermes.mobile.ui.activity.ActivityCategory
import com.hermes.mobile.ui.activity.ActivityState
import com.hermes.mobile.ui.activity.ObservedActivity
import com.hermes.mobile.ui.activity.ObservedApproval
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.activity.RequestStatus
import com.hermes.mobile.ui.activity.ToolOutcome
import com.hermes.mobile.ui.tasks.deriveApprovalAlert
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import com.hermes.watch.protocol.ConnectionState
import com.hermes.watch.protocol.RuntimeInfo
import com.hermes.watch.protocol.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TurnNotificationsTest {
    private lateinit var app: HermesMobileApp
    private lateinit var notificationManager: NotificationManager
    private lateinit var notifications: TurnNotifications

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        notificationManager = app.getSystemService(NotificationManager::class.java)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notificationManager).setNotificationsEnabled(true)
        notifications = TurnNotifications(app)
    }

    @Test
    fun channelsCreatedWithExactImportances() {
        notifications.ongoingNotification("turn-key")

        assertEquals(
            NotificationManager.IMPORTANCE_HIGH,
            notificationManager.getNotificationChannel("turn_approvals")?.importance,
        )
        assertEquals(
            NotificationManager.IMPORTANCE_DEFAULT,
            notificationManager.getNotificationChannel("turn_replies")?.importance,
        )
        assertEquals(
            NotificationManager.IMPORTANCE_LOW,
            notificationManager.getNotificationChannel("turn_work")?.importance,
        )
    }

    @Test
    fun ongoingNotificationHasOngoingFlagImmutableIntentsAndRedactedPublicVersion() {
        val notification = notifications.ongoingNotification("turn-key-123")

        assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertEquals("Hermes is working", notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals(Notification.VISIBILITY_PRIVATE, NotificationCompat.getVisibility(notification))

        val publicVersion = notification.publicVersion
        assertNotNull(publicVersion)
        assertEquals("Hermes is working", publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull(publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))

        val contentPi = notification.contentIntent
        assertNotNull(contentPi)
        assertTrue(contentPi.isImmutable)
        assertTrue((shadowOf(contentPi).flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertTrue(shadowOf(contentPi).isActivity)
        val contentIntent = shadowOf(contentPi).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), contentIntent.component)
        assertEquals(OPEN_CHAT, contentIntent.action)
        assertEquals("turn-key-123", contentIntent.data?.lastPathSegment)

        assertEquals(1, NotificationCompat.getActionCount(notification))
        val cancelAction = NotificationCompat.getAction(notification, 0)
        assertNotNull(cancelAction)
        assertEquals("Cancel", cancelAction!!.title?.toString())
        assertTrue(cancelAction.isAuthenticationRequired)
        val cancelPi = cancelAction.actionIntent
        assertNotNull(cancelPi)
        assertTrue(cancelPi!!.isImmutable)
        assertTrue((shadowOf(cancelPi).flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertTrue(shadowOf(cancelPi).isBroadcast)
        val cancelIntent = shadowOf(cancelPi).savedIntent
        assertEquals(ComponentName(app, TurnNotificationReceiver::class.java), cancelIntent.component)
        assertEquals(CANCEL_TURN, cancelIntent.action)
        assertEquals("turn-key-123", cancelIntent.data?.lastPathSegment)
    }

    @Test
    fun approvalIsSuppressedInForegroundAndPostedWhenBackgrounded() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(true)
        notifications.started()

        val request = ApprovalRequest(
            requestId = "req-bg",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "docker ps",
            argumentsJson = """{"command":"docker ps"}""",
            actionable = true,
        )
        notifications.approvalChanged(request, "docker ps")

        assertNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))

        notifications.setForeground(false)

        val posted = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)
        assertNotNull(posted)
        assertEquals("docker ps", posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    }

    @Test
    fun actionableApprovalHasAuthActionsTapTargetRedactedPublicVersionAndValidatesKey() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        val activeKey = notifications.activeKey.value!!

        val request = ApprovalRequest(
            requestId = "req-act",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "rm -rf /tmp/sensitive",
            argumentsJson = """{"path":"/tmp/sensitive"}""",
            actionable = true,
        )
        notifications.approvalChanged(request, "rm -rf /tmp/sensitive")

        val notif = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)
        assertNotNull(notif)
        assertEquals(Notification.VISIBILITY_PRIVATE, NotificationCompat.getVisibility(notif!!))
        assertEquals("Hermes tool approval", notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("rm -rf /tmp/sensitive", notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        val publicVersion = notif.publicVersion
        assertNotNull(publicVersion)
        assertEquals("Hermes tool approval", publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull(publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(publicVersion.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT))

        val tapPi = notif.contentIntent
        assertTrue(tapPi.isImmutable)
        val tapIntent = shadowOf(tapPi).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), tapIntent.component)
        assertEquals(OPEN_CHAT, tapIntent.action)
        assertEquals(activeKey, tapIntent.data?.lastPathSegment)

        assertEquals(2, NotificationCompat.getActionCount(notif))
        val approve = NotificationCompat.getAction(notif, 0)!!
        val deny = NotificationCompat.getAction(notif, 1)!!
        assertEquals("Approve", approve.title?.toString())
        assertEquals("Deny", deny.title?.toString())
        assertTrue(approve.isAuthenticationRequired)
        assertTrue(deny.isAuthenticationRequired)

        val approvePi = approve.actionIntent!!
        val denyPi = deny.actionIntent!!
        assertTrue(approvePi.isImmutable)
        assertTrue(denyPi.isImmutable)
        assertTrue(shadowOf(approvePi).isBroadcast)
        assertTrue(shadowOf(denyPi).isBroadcast)

        val approveIntent = shadowOf(approvePi).savedIntent
        val denyIntent = shadowOf(denyPi).savedIntent
        assertEquals(ComponentName(app, TurnNotificationReceiver::class.java), approveIntent.component)
        assertEquals(ComponentName(app, TurnNotificationReceiver::class.java), denyIntent.component)
        assertEquals(APPROVE, approveIntent.action)
        assertEquals(DENY, denyIntent.action)

        val approvalKey = approveIntent.data?.lastPathSegment
        assertNotNull(approvalKey)
        assertEquals(approvalKey, denyIntent.data?.lastPathSegment)
        assertEquals("req-act", notifications.approvalForAction(approvalKey))
        assertNull(notifications.approvalForAction("wrong-key"))
        assertNull(notifications.approvalForAction(activeKey))
        assertNull(notifications.approvalForAction(null))

        notifications.approvalChanged(null)
        assertNull(notifications.approvalForAction(approvalKey))
    }

    @Test
    fun nonActionableApprovalHasNoActionsAndOnlyTapTarget() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        val activeKey = notifications.activeKey.value!!

        val request = ApprovalRequest(
            requestId = "req-ro",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "ls -la",
            argumentsJson = "{}",
            actionable = false,
        )
        notifications.approvalChanged(request, "ls -la")

        val notif = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)
        assertNotNull(notif)
        assertEquals(0, NotificationCompat.getActionCount(notif!!))
        assertNotNull(notif.contentIntent)
        val tapIntent = shadowOf(notif.contentIntent).savedIntent
        assertEquals(ComponentName(app, MainActivity::class.java), tapIntent.component)
        assertEquals(OPEN_CHAT, tapIntent.action)
        assertEquals(activeKey, tapIntent.data?.lastPathSegment)
        assertNull(notifications.approvalForAction(activeKey))
    }

    /** Approve is there only when it is offered and the notification shows everything it would allow. */
    @Test
    fun approveActionNeedsAnOfferedAllowAndAWholePreview() {
        notifications.setForeground(false)
        notifications.started()
        fun actions(id: String, summary: String, decisions: Set<ApprovalDecision> = ApprovalDecision.entries.toSet()): List<String> {
            notifications.approvalChanged(
                ApprovalRequest(id, "s1", "t1", "terminal", summary, "{}", actionable = true, decisions = decisions), summary,
            )
            val notification = shadowOf(notificationManager).getNotification(APPROVAL_NOTIFICATION_ID)!!
            return (0 until NotificationCompat.getActionCount(notification))
                .map { NotificationCompat.getAction(notification, it)!!.title.toString() }
        }
        val both = listOf(app.getString(R.string.notification_approve), app.getString(R.string.notification_deny))
        val denyOnly = both.drop(1)
        assertEquals(both, actions("command", "rm -rf build/"))
        assertEquals(both, actions("one-job", "Schedule \"Check-in\" every 2h\nWhy: you asked"))
        assertEquals(denyOnly, actions("jobs", "Schedule these 2 jobs:\n1. Check-in\n2. Pack\nWhy: you asked"))
        val write = "patch (replace) /tmp/project/AGENTS.md\n@@ -1,2 +1,2 @@\n-- Use tabs.\n+- Use spaces."
        assertEquals("a file write is reviewed in the chat, where the whole change shows", denyOnly, actions("write", write))
        assertEquals(denyOnly, actions("unknown", "pay 5 USD", setOf(ApprovalDecision.DECLINE)))
    }

    @Test
    fun duplicateAndRepostedApprovalWithSameRequestIdSuppressesDuplicateAlert() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()

        val request = ApprovalRequest(
            requestId = "req-dup",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "uname -a",
            argumentsJson = "{}",
            actionable = true,
        )
        notifications.approvalChanged(request, "uname -a")
        val firstPosted = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)
        assertNotNull(firstPosted)
        assertEquals(Notification.GROUP_ALERT_ALL, firstPosted!!.groupAlertBehavior)

        // Same requestId and actionable value while still pending is ignored.
        notifications.approvalChanged(request.copy(summary = "replayed"), "replayed")
        assertSame(firstPosted, shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))

        // Re-posting same requestId after approvalChanged(null) marks the notification silent.
        notifications.approvalChanged(null)
        assertNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))

        notifications.approvalChanged(request, "uname -a")
        val reposted = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)
        assertNotNull(reposted)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, reposted!!.groupAlertBehavior)
    }

    @Test
    fun deniedPostNotificationsPermissionSkipsNotificationsWithoutCrashing() {
        val shadowNm = shadowOf(notificationManager)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.setForeground(false)
        notifications.started()

        val request = ApprovalRequest(
            requestId = "req-perm",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "echo ok",
            argumentsJson = "{}",
            actionable = true,
        )
        notifications.approvalChanged(request, "echo ok")
        assertNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))

        notifications.finished(TurnResult.Reply("Secret reply"))
        assertNull(shadowNm.getNotification(REPLY_NOTIFICATION_ID))

        // Granting permission later lets refreshPermission post a pending background approval.
        notifications.started()
        notifications.approvalChanged(request, "echo ok")
        assertNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notifications.refreshPermission()
        assertNotNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))
    }

    @Test
    fun finishedReplyInBackgroundPostsPreviewHidesPublicBodyAndPersistsRouteAcrossRestart() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        val key = notifications.activeKey.value!!
        val destination = ChatDestination(
            gateway = ChatGateway(profileId = "prof-1", gatewayUrl = "https://gw.example", demo = false),
            sessionId = "session-42",
        )
        notifications.sessionReady(destination)
        notifications.finished(TurnResult.Reply("Line 1 secret\nLine 2 secret\nLine 3 secret"))

        assertNull(notifications.activeKey.value)
        val notif = shadowNm.getNotification(REPLY_NOTIFICATION_ID)
        assertNotNull(notif)
        assertEquals("Hermes replied", notif!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("Line 1 secret\nLine 2 secret\n…", notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals(Notification.VISIBILITY_PRIVATE, NotificationCompat.getVisibility(notif))

        val publicVersion = notif.publicVersion
        assertNotNull(publicVersion)
        assertEquals("Hermes chat update", publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull(publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))

        val tapIntent = shadowOf(notif.contentIntent).savedIntent
        assertEquals(OPEN_CHAT, tapIntent.action)
        assertEquals(key, tapIntent.data?.lastPathSegment)

        // Simulate process restart with a fresh TurnNotifications reading persisted SharedPreferences.
        val restarted = TurnNotifications(app)
        assertEquals(NotificationChat(destination), restarted.chatForIntent(tapIntent))
        assertNull(restarted.chatForIntent(Intent(OPEN_CHAT).setData(Uri.parse("hermes-notification://chat/other"))))
        assertNull(restarted.chatForIntent(Intent("OTHER_ACTION").setData(tapIntent.data)))
    }

    @Test
    fun finishedFailureInBackgroundPostsGenericFailureWithoutRawErrorDetails() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        notifications.finished(TurnResult.Failed)

        val notif = shadowNm.getNotification(REPLY_NOTIFICATION_ID)
        assertNotNull(notif)
        assertEquals("Hermes could not finish", notif!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("Open Chat to see what happened.", notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertEquals(Notification.VISIBILITY_PRIVATE, NotificationCompat.getVisibility(notif))
        assertEquals("Hermes chat update", notif.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull(notif.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test
    fun finishedCancelledOrForegroundPostsNoReplyOrFailureNotification() {
        val shadowNm = shadowOf(notificationManager)

        notifications.setForeground(false)
        notifications.started()
        notifications.finished(TurnResult.Cancelled)
        assertNull(shadowNm.getNotification(REPLY_NOTIFICATION_ID))

        notifications.setForeground(true)
        notifications.started()
        notifications.finished(TurnResult.Reply("Foreground reply"))
        assertNull(shadowNm.getNotification(REPLY_NOTIFICATION_ID))

        notifications.started()
        notifications.finished(TurnResult.Failed)
        assertNull(shadowNm.getNotification(REPLY_NOTIFICATION_ID))
    }

    @Test
    fun approvalTargetRequiresExactProfileSessionAndRequestMatch() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        val activeKey = notifications.activeKey.value!!

        val request = ApprovalRequest(
            requestId = "req-exact",
            sessionId = "s1",
            turnId = "t1",
            toolName = "terminal",
            summary = "uptime",
            argumentsJson = "{}",
            actionable = true,
        )

        // Unbound (sessionReady not called yet) cannot yield a strict RequestKey action target.
        notifications.approvalChanged(request, "uptime")
        val notifUnbound = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)!!
        val unboundKey = shadowOf(NotificationCompat.getAction(notifUnbound, 0)!!.actionIntent).savedIntent.data?.lastPathSegment
        assertNull(notifications.approvalTargetForAction(unboundKey))

        // Binding matching destination produces exact (profileId, sessionId, requestId).
        val destination = ChatDestination(
            gateway = ChatGateway(profileId = "prof-a", gatewayUrl = "https://a.example", demo = false),
            sessionId = "s1",
        )
        notifications.sessionReady(destination)
        val expected = NotificationApprovalTarget(
            requestKey = RequestKey("prof-a", "s1", "req-exact"),
            destination = destination,
        )
        assertEquals(expected, notifications.approvalTargetForAction(unboundKey))
        val tapIntent = Intent(OPEN_CHAT).setData(Uri.parse("hermes-notification://chat/$activeKey"))
        assertEquals(expected, notifications.approvalTargetForIntent(tapIntent))

        // Switching destination clears the previous profile's pending approval even with identical requestId.
        val otherDestination = ChatDestination(
            gateway = ChatGateway(profileId = "prof-b", gatewayUrl = "https://b.example", demo = false),
            sessionId = "s1",
        )
        notifications.sessionReady(otherDestination)
        assertNull(notifications.approvalTargetForAction(unboundKey))
        assertNull(notifications.approvalTargetForIntent(tapIntent))
        assertNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))

        // Posting same requestId under prof-b produces a fresh notification and prof-b target.
        notifications.approvalChanged(request, "uptime")
        val notifB = shadowNm.getNotification(APPROVAL_NOTIFICATION_ID)!!
        assertEquals(Notification.GROUP_ALERT_ALL, notifB.groupAlertBehavior)
        val keyB = shadowOf(NotificationCompat.getAction(notifB, 0)!!.actionIntent).savedIntent.data?.lastPathSegment
        assertEquals(
            NotificationApprovalTarget(RequestKey("prof-b", "s1", "req-exact"), otherDestination),
            notifications.approvalTargetForAction(keyB),
        )
    }

    @Test
    fun disablingInAppAlertsLeavesAndroidNotificationsAndActiveTurnKeyIntact() {
        val shadowNm = shadowOf(notificationManager)
        notifications.setForeground(false)
        notifications.started()
        val activeKey = notifications.activeKey.value
        assertNotNull(activeKey)

        val destination = ChatDestination(
            gateway = ChatGateway(profileId = "prof-1", gatewayUrl = "https://gw.example", demo = false),
            sessionId = "s1",
        )
        notifications.sessionReady(destination)
        val request = ApprovalRequest("req-alert-off", "s1", "t1", "shell", "Check status", "{}", actionable = true)
        notifications.approvalChanged(request, "Check status")

        val activityState = ActivityState(
            items = listOf(
                ObservedActivity(
                    id = "turn:prof-1/s1/t1",
                    profileId = "prof-1",
                    sessionId = "s1",
                    turnId = "t1",
                    category = ActivityCategory.NEEDS_INPUT,
                    summary = "Check status",
                    approval = ObservedApproval(
                        key = RequestKey("prof-1", "s1", "req-alert-off"),
                        turnId = "t1",
                        toolName = "shell",
                        summary = "Check status",
                        argumentsJson = "{}",
                        status = RequestStatus.OPEN,
                        decision = null,
                        sending = false,
                        block = null,
                    ),
                    toolOutcome = ToolOutcome.NONE,
                    order = 1,
                ),
            ),
            actionableCount = 1,
        )
        val banner = deriveApprovalAlert(
            activityState = activityState,
            activeProfileId = "prof-1",
            connectionState = ConnectionState.Connected(TransportMode.WEBSOCKET_RPC, RuntimeInfo(), approvalsSupported = true),
            inAppAlertsEnabled = false,
        )
        assertNull(banner)
        // Android notification and foreground service key stay completely unaffected.
        assertEquals(activeKey, notifications.activeKey.value)
        assertNotNull(shadowNm.getNotification(APPROVAL_NOTIFICATION_ID))
    }

    private companion object {
        const val APPROVAL_NOTIFICATION_ID = 2
        const val REPLY_NOTIFICATION_ID = 3
    }
}

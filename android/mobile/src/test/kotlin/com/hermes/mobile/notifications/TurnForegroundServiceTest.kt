package com.hermes.mobile.notifications

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.hermes.mobile.HermesMobileApp
import com.hermes.mobile.R
import com.hermes.watch.protocol.TurnPhase
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TurnForegroundServiceTest {
    private lateinit var app: HermesMobileApp
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        notificationManager = app.getSystemService(NotificationManager::class.java)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notificationManager).setNotificationsEnabled(true)
    }

    @After
    fun tearDown() {
        app.container.appScope.cancel()
    }

    @Test
    fun startingServiceCallsStartForegroundAndStopsWhenActiveKeyClears() {
        app.container.turnNotifications.started()
        val key = app.container.turnNotifications.activeKey.value!!
        val intent = Intent(app, TurnForegroundService::class.java)
            .setData(Uri.parse("hermes-notification://chat/$key"))

        val controller = Robolectric.buildService(TurnForegroundService::class.java, intent)
            .create()
            .startCommand(0, 1)
        val service = controller.get()
        val shadowService = shadowOf(service)

        assertEquals(WORK_NOTIFICATION_ID, shadowService.lastForegroundNotificationId)
        assertTrue(shadowService.isLastForegroundNotificationAttached)
        assertTrue((shadowService.lastForegroundNotification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertFalse(shadowService.isStoppedBySelf)

        app.container.turnNotifications.finished(TurnResult.Cancelled)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, shadowService.stopSelfResultId)
        assertTrue(shadowService.isStoppedBySelf)
        assertTrue(shadowService.isForegroundStopped)
        assertTrue(shadowService.notificationShouldRemoved)
        assertFalse(shadowService.isLastForegroundNotificationAttached)
        controller.destroy()
    }

    @Test
    fun startCommandStopsServiceWithoutCrashingWhenNotificationBuildThrows() {
        app.container.turnNotifications.started()
        val key = app.container.turnNotifications.activeKey.value!!
        val intent = Intent(app, TurnForegroundService::class.java)
            .setData(Uri.parse("hermes-notification://chat/$key"))

        val controller = Robolectric.buildService(ThrowingNotificationService::class.java, intent)
            .create()
            .startCommand(0, 1)
        val shadowService = shadowOf(controller.get())

        assertTrue(shadowService.isStoppedBySelf)
        assertEquals(1, shadowService.stopSelfResultId)
        assertFalse(shadowService.isLastForegroundNotificationAttached)
        assertNotNull(app.container.turnNotifications.activeKey.value)
        controller.destroy()
    }

    @Test
    fun onTimeoutStopsForegroundStopsSelfAndFailsMatchingActiveTurn() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        app.container.chatViewModel.sendPrompt("Run diagnostics")
        shadowOf(Looper.getMainLooper()).idle()
        val key = app.container.turnNotifications.activeKey.value!!
        assertNotNull(app.container.chatViewModel.state.value.liveTurn)

        val intent = Intent(app, TurnForegroundService::class.java)
            .setData(Uri.parse("hermes-notification://chat/$key"))
        val controller = Robolectric.buildService(TurnForegroundService::class.java, intent)
            .create()
            .startCommand(0, 1)
        val service = controller.get()

        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        shadowOf(Looper.getMainLooper()).idle()

        val shadowService = shadowOf(service)
        assertTrue(shadowService.isForegroundStopped)
        assertTrue(shadowService.notificationShouldRemoved)
        assertFalse(shadowService.isLastForegroundNotificationAttached)
        assertTrue(shadowService.isStoppedBySelf)
        assertNull(app.container.turnNotifications.activeKey.value)
        assertNull(app.container.chatViewModel.state.value.liveTurn)
        assertEquals(
            app.getString(R.string.notification_turn_timeout),
            app.container.chatViewModel.state.value.errorMessage,
        )
        controller.destroy()
    }

    @Test
    fun onTimeoutWithMismatchedTurnKeyStopsServiceWithoutFailingCurrentTurn() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        val staleIntent = Intent(app, TurnForegroundService::class.java)
            .setData(Uri.parse("hermes-notification://chat/stale-key"))
        val controller = Robolectric.buildService(TurnForegroundService::class.java, staleIntent)
            .create()
            .startCommand(0, 1)
        val service = controller.get()

        app.container.chatViewModel.sendPrompt("Current turn")
        shadowOf(Looper.getMainLooper()).idle()
        val activeTurn = app.container.chatViewModel.state.value.liveTurn
        assertNotNull(activeTurn)
        assertNotNull(app.container.turnNotifications.activeKey.value)

        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        shadowOf(Looper.getMainLooper()).idle()

        val shadowService = shadowOf(service)
        assertTrue(shadowService.isForegroundStopped)
        assertTrue(shadowService.notificationShouldRemoved)
        assertFalse(shadowService.isLastForegroundNotificationAttached)
        assertTrue(shadowService.isStoppedBySelf)
        assertNotNull(app.container.turnNotifications.activeKey.value)
        assertNotNull(app.container.chatViewModel.state.value.liveTurn)
        controller.destroy()
    }

    @Test
    fun turnNotificationReceiverIsNotExportedInManifest() {
        val info = app.packageManager.getReceiverInfo(
            ComponentName(app, TurnNotificationReceiver::class.java),
            0,
        )
        assertFalse(info.exported)
    }

    @Test
    fun receiverIgnoresLockedDeviceAndMismatchedKeysForApproveAndDeny() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        app.container.turnNotifications.setForeground(false)
        app.container.chatViewModel.sendPrompt("Check containers")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))

        val pending = app.container.chatViewModel.state.value.liveTurn?.pendingApproval
        assertNotNull(pending)
        assertTrue(pending!!.actionable)

        val approvalNotification = shadowOf(notificationManager).getNotification(2)
        assertNotNull(approvalNotification)
        val approveIntent = shadowOf(NotificationCompat.getAction(approvalNotification!!, 0)!!.actionIntent).savedIntent
        val denyIntent = shadowOf(NotificationCompat.getAction(approvalNotification, 1)!!.actionIntent).savedIntent

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceLocked(true)
        dispatchToReceiver(approveIntent)
        dispatchToReceiver(denyIntent)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            TurnPhase.AWAITING_APPROVAL,
            app.container.chatViewModel.state.value.liveTurn?.phase,
        )
        assertNotNull(app.container.chatViewModel.state.value.liveTurn?.pendingApproval)

        shadowOf(keyguard).setIsDeviceLocked(false)
        val mismatchedApprove = Intent(approveIntent).setData(Uri.parse("hermes-notification://chat/wrong-key"))
        dispatchToReceiver(mismatchedApprove)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(app.container.chatViewModel.state.value.liveTurn?.pendingApproval)

        dispatchToReceiver(approveIntent)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(app.container.chatViewModel.state.value.liveTurn?.pendingApproval)
        assertEquals(0, app.container.chatViewModel.activity.state.value.actionableCount)
    }

    @Test
    fun receiverIgnoresApprovalActionWhenRequestBecomesStaleOrMismatched() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        app.container.turnNotifications.setForeground(false)
        app.container.chatViewModel.sendPrompt("Check containers")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceLocked(false)
        val approvalNotification = shadowOf(notificationManager).getNotification(2)
        assertNotNull(approvalNotification)
        val approveIntent = shadowOf(NotificationCompat.getAction(approvalNotification!!, 0)!!.actionIntent).savedIntent

        // Cancelling the turn clears the notification action target so the stale broadcast is a no-op.
        app.container.chatViewModel.cancelTurn()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, app.container.chatViewModel.activity.state.value.actionableCount)

        dispatchToReceiver(approveIntent)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(app.container.chatViewModel.state.value.liveTurn)
        assertEquals(0, app.container.chatViewModel.activity.state.value.actionableCount)
    }

    @Test
    fun receiverIgnoresMismatchedKeyForCancelAndCancelsMatchingTurn() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        app.container.chatViewModel.sendPrompt("Long task")
        shadowOf(Looper.getMainLooper()).idle()
        val key = app.container.turnNotifications.activeKey.value!!

        val wrongCancel = Intent(app, TurnNotificationReceiver::class.java)
            .setAction(CANCEL_TURN)
            .setData(Uri.parse("hermes-notification://chat/wrong-key"))
        dispatchToReceiver(wrongCancel)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(app.container.chatViewModel.state.value.liveTurn)

        val validCancel = Intent(app, TurnNotificationReceiver::class.java)
            .setAction(CANCEL_TURN)
            .setData(Uri.parse("hermes-notification://chat/$key"))
        dispatchToReceiver(validCancel)
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(app.container.chatViewModel.state.value.liveTurn)
        assertEquals("Turn cancelled", app.container.chatViewModel.state.value.errorMessage)
    }

    @Test
    @Config(sdk = [30])
    fun preApi31ReceiverIgnoresActionsWhenKeyguardIsLockedEvenIfDeviceNotLocked() {
        runBlocking { app.container.configStore.setDemoMode(true) }
        shadowOf(Looper.getMainLooper()).idle()

        app.container.turnNotifications.setForeground(false)
        app.container.chatViewModel.sendPrompt("Check containers")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_000))

        val key = app.container.turnNotifications.activeKey.value!!
        val approvalNotification = shadowOf(notificationManager).getNotification(2)!!
        val approveIntent = shadowOf(NotificationCompat.getAction(approvalNotification, 0)!!.actionIntent).savedIntent
        val cancelIntent = Intent(app, TurnNotificationReceiver::class.java)
            .setAction(CANCEL_TURN)
            .setData(Uri.parse("hermes-notification://chat/$key"))

        val keyguard = app.getSystemService(KeyguardManager::class.java)
        shadowOf(keyguard).setIsDeviceLocked(false)
        shadowOf(keyguard).setKeyguardLocked(true)

        dispatchToReceiver(approveIntent)
        dispatchToReceiver(cancelIntent)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(app.container.chatViewModel.state.value.liveTurn?.pendingApproval)
        assertEquals(TurnPhase.AWAITING_APPROVAL, app.container.chatViewModel.state.value.liveTurn?.phase)
    }

    private fun dispatchToReceiver(intent: Intent) {
        app.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }
}

class ThrowingNotificationService : TurnForegroundService() {
    override fun foregroundNotification(notifications: TurnNotifications, key: String): Notification =
        throw IllegalArgumentException("notification build failed")
}

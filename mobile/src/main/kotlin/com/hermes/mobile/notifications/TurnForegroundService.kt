package com.hermes.mobile.notifications

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.hermes.mobile.HermesMobileApp
import com.hermes.mobile.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

open class TurnForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as HermesMobileApp).container
    private var turnKey: String? = null
    private var watcher: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notifications: TurnNotifications
        val key: String
        try {
            notifications = container.turnNotifications
            // Every startForegroundService call needs promotion, even if the turn ended before delivery.
            key = notifications.activeKey.value ?: intent?.data?.lastPathSegment.orEmpty()
            turnKey = key
            ServiceCompat.startForeground(
                this,
                WORK_NOTIFICATION_ID,
                foregroundNotification(notifications, key),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: RuntimeException) {
            // Covers container access, notification building, and system rejections such as
            // IllegalStateException, SecurityException, and ForegroundServiceTypeException.
            // Stopping promptly avoids a crash and a missed foreground deadline.
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        watcher?.cancel()
        watcher = scope.launch {
            notifications.activeKey.first { it != key }
            if (stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
        }
        return START_NOT_STICKY
    }

    internal open fun foregroundNotification(notifications: TurnNotifications, key: String): Notification =
        notifications.ongoingNotification(key)

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (turnKey == container.turnNotifications.activeKey.value) {
            container.chatViewModel.failActiveTurn(getString(R.string.notification_turn_timeout))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

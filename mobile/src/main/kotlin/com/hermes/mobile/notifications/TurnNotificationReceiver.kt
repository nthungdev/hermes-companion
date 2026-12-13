package com.hermes.mobile.notifications

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hermes.mobile.HermesMobileApp
import com.hermes.watch.protocol.ApprovalDecision
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class TurnNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.data?.lastPathSegment ?: return
        val container = (context.applicationContext as HermesMobileApp).container
        val notifications = container.turnNotifications
        when (intent.action) {
            CANCEL_TURN -> {
                if (key != notifications.activeKey.value) return
                val job = container.chatViewModel.cancelFromNotification() ?: return
                val result = goAsync()
                container.appScope.launch {
                    try {
                        withTimeoutOrNull(8_000) { job.join() }
                    } finally {
                        result.finish()
                    }
                }
            }
            APPROVE, DENY -> {
                // Android versions before API 31 do not enforce an action's authentication flag.
                if (context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
                val requestId = notifications.approvalForAction(key) ?: return
                val decision = if (intent.action == APPROVE) ApprovalDecision.ALLOW_ONCE else ApprovalDecision.DECLINE
                container.chatViewModel.respondToApproval(requestId, decision)
            }
        }
    }
}

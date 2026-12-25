package com.hermes.mobile.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hermes.mobile.MainActivity
import com.hermes.mobile.R
import com.hermes.mobile.ui.activity.RequestKey
import com.hermes.mobile.ui.markdown.MarkdownPlainText
import com.hermes.watch.protocol.ApprovalDecision
import com.hermes.watch.protocol.ApprovalRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal const val WORK_NOTIFICATION_ID = 1
private const val APPROVAL_NOTIFICATION_ID = 2
private const val REPLY_NOTIFICATION_ID = 3
private const val WORK_CHANNEL = "turn_work"
private const val APPROVAL_CHANNEL = "turn_approvals"
private const val REPLY_CHANNEL = "turn_replies"

internal const val OPEN_CHAT = "com.hermes.mobile.notification.OPEN_CHAT"
internal const val CANCEL_TURN = "com.hermes.mobile.notification.CANCEL_TURN"
internal const val APPROVE = "com.hermes.mobile.notification.APPROVE"
internal const val DENY = "com.hermes.mobile.notification.DENY"

internal data class NotificationChat(val destination: ChatDestination?)

/** Exact approval identity targeted by a notification action or tap intent. */
internal data class NotificationApprovalTarget(
    val requestKey: RequestKey,
    val destination: ChatDestination,
)

internal class TurnNotifications(private val context: Context) : ChatTurnNotifications {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val routes = context.getSharedPreferences("notification_chat", Context.MODE_PRIVATE)
    private val _activeKey = MutableStateFlow<String?>(null)
    val activeKey = _activeKey.asStateFlow()

    private var foreground = false
    private var destination: ChatDestination? = null
    private var pendingApproval: PendingApproval? = null
    private val notifiedApprovalKeys = mutableSetOf<String>()

    private data class PendingApproval(
        val key: String,
        val sessionId: String?,
        val requestId: String,
        val requestKey: RequestKey?,
        val destination: ChatDestination?,
        val summary: String,
        val actionable: Boolean,
        val approvable: Boolean,
        var posted: Boolean = false,
    ) {
        val alertDedupKey: String
            get() = requestKey?.let { "${it.profileId}/${it.sessionId}/${it.requestId}" }
                ?: "unbound/${sessionId.orEmpty()}/$requestId"
    }

    init {
        manager.cancel(APPROVAL_NOTIFICATION_ID)
    }

    fun setForeground(visible: Boolean) {
        foreground = visible
        maybePostApproval()
    }

    fun refreshPermission() = maybePostApproval()

    override fun started() {
        val key = UUID.randomUUID().toString()
        destination = null
        pendingApproval = null
        notifiedApprovalKeys.clear()
        _activeKey.value = key
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, TurnForegroundService::class.java).setData(notificationUri(key)),
            )
        } catch (_: IllegalStateException) {
            // Android can reject a start if the activity lost visibility before delivery.
        } catch (_: SecurityException) {
            // Keep the turn available in chat if the system rejects foreground work.
        }
    }

    override fun sessionReady(destination: ChatDestination) {
        val previous = this.destination
        this.destination = destination
        val pending = pendingApproval ?: return
        if (previous != null && previous != destination) {
            pendingApproval = null
            manager.cancel(APPROVAL_NOTIFICATION_ID)
            return
        }
        if (pending.requestKey == null && pending.sessionId != null && pending.sessionId == destination.sessionId) {
            pendingApproval = pending.copy(
                requestKey = RequestKey(
                    profileId = destination.gateway.resolvedProfileId(),
                    sessionId = destination.sessionId,
                    requestId = pending.requestId,
                ),
                destination = destination,
            )
        } else if (pending.sessionId != destination.sessionId) {
            pendingApproval = null
            manager.cancel(APPROVAL_NOTIFICATION_ID)
        }
    }

    override fun approvalChanged(approval: ApprovalRequest?, safeSummary: String) {
        val previous = pendingApproval
        val resolvedDestination = approval?.let { req ->
            val reqSessionId = req.sessionId?.takeIf { it.isNotBlank() } ?: return@let null
            destination?.takeIf { it.sessionId == reqSessionId }
        }
        val resolvedKey = if (approval != null && resolvedDestination != null) {
            RequestKey(
                profileId = resolvedDestination.gateway.resolvedProfileId(),
                sessionId = resolvedDestination.sessionId,
                requestId = approval.requestId,
            )
        } else {
            null
        }
        val sameRequest = approval != null &&
            previous != null &&
            previous.requestId == approval.requestId &&
            previous.sessionId == approval.sessionId &&
            previous.requestKey == resolvedKey
        if (sameRequest) {
            if (previous.actionable == approval.actionable) return
        } else {
            manager.cancel(APPROVAL_NOTIFICATION_ID)
        }
        pendingApproval = approval?.let {
            PendingApproval(
                key = UUID.randomUUID().toString(),
                sessionId = it.sessionId,
                requestId = it.requestId,
                requestKey = resolvedKey,
                destination = resolvedDestination,
                summary = notificationPreview(safeSummary),
                actionable = it.actionable,
                approvable = ApprovalDecision.ALLOW_ONCE in it.decisions && showsWholeRequest(safeSummary),
            )
        }
        maybePostApproval()
    }

    override fun finished(result: TurnResult) {
        val key = _activeKey.value ?: return
        _activeKey.value = null
        approvalChanged(null)
        notifiedApprovalKeys.clear()
        if (!foreground && result != TurnResult.Cancelled) postResult(key, result)
        destination = null
    }

    fun approvalForAction(key: String?): String? =
        pendingApproval?.takeIf { it.key == key && it.actionable && it.posted }?.requestId

    /**
     * Returns the exact `(profileId, sessionId, requestId)` target for an approval notification action,
     * or null when the action key is stale, non-actionable, unbound to a session destination, or
     * mismatched against the active turn destination.
     */
    fun approvalTargetForAction(key: String?): NotificationApprovalTarget? {
        if (key == null || _activeKey.value == null) return null
        val pending = pendingApproval ?: return null
        if (pending.key != key || !pending.actionable || !pending.posted) return null
        val requestKey = pending.requestKey ?: return null
        val pendingDestination = pending.destination ?: return null
        if (pendingDestination != destination) return null
        return NotificationApprovalTarget(requestKey = requestKey, destination = pendingDestination)
    }

    /**
     * Returns the exact `(profileId, sessionId, requestId)` target when an `OPEN_CHAT` intent refers
     * to the active turn and a matching open approval is still bound to that destination.
     */
    fun approvalTargetForIntent(intent: Intent?): NotificationApprovalTarget? {
        if (intent?.action != OPEN_CHAT) return null
        val key = intent.data?.lastPathSegment ?: return null
        if (key != _activeKey.value) return null
        val pending = pendingApproval ?: return null
        val requestKey = pending.requestKey ?: return null
        val pendingDestination = pending.destination ?: return null
        if (pendingDestination != destination) return null
        return NotificationApprovalTarget(requestKey = requestKey, destination = pendingDestination)
    }

    fun chatForIntent(intent: Intent?): NotificationChat? {
        if (intent?.action != OPEN_CHAT) return null
        val key = intent.data?.lastPathSegment ?: return null
        if (key == _activeKey.value) return NotificationChat(destination)
        if (key != routes.getString("key", null)) return null
        val sessionId = routes.getString("session", null) ?: return NotificationChat(null)
        val gateway = ChatGateway(
            routes.getString("profile", null),
            routes.getString("gatewayUrl", null),
            routes.getBoolean("demo", false),
        )
        return NotificationChat(ChatDestination(gateway, sessionId))
    }

    fun ongoingNotification(key: String): Notification {
        createChannels()
        val title = context.getString(R.string.notification_working)
        return builder(WORK_CHANNEL, title, publicTitle = title)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(chatIntent(key))
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    context.getString(R.string.notification_cancel),
                    actionIntent(CANCEL_TURN, key),
                ).setAuthenticationRequired(true).build(),
            )
            .build()
    }

    @SuppressLint("MissingPermission") // canNotify checks the runtime permission and app setting.
    private fun maybePostApproval() {
        val pending = pendingApproval ?: return
        val key = _activeKey.value ?: return
        if (pending.posted || foreground || !canNotify()) return
        createChannels()
        val title = context.getString(R.string.notification_approval_title)
        val text = pending.summary.ifBlank { context.getString(R.string.notification_approval_body) }
        val notification = builder(APPROVAL_CHANNEL, title, text, title)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(!notifiedApprovalKeys.add(pending.alertDedupKey))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(chatIntent(key))
        if (pending.actionable) {
            if (pending.approvable) {
                notification.addAction(approvalAction(R.string.notification_approve, APPROVE, pending.key))
            }
            notification.addAction(approvalAction(R.string.notification_deny, DENY, pending.key))
        }
        pending.posted = true
        manager.notify(APPROVAL_NOTIFICATION_ID, notification.build())
    }

    @SuppressLint("MissingPermission") // canNotify checks the runtime permission and app setting.
    private fun postResult(key: String, result: TurnResult) {
        if (!canNotify()) return
        createChannels()
        val title: String
        val body: String
        when (result) {
            is TurnResult.Reply -> {
                title = context.getString(R.string.notification_reply_title)
                body = notificationPreview(result.safeText).ifBlank { context.getString(R.string.notification_open_chat) }
            }
            TurnResult.Failed -> {
                title = context.getString(R.string.notification_failure_title)
                body = context.getString(R.string.notification_failure_body)
            }
            TurnResult.Cancelled -> return
        }
        routes.edit()
            .putString("key", key)
            .putString("session", destination?.sessionId)
            .putString("profile", destination?.gateway?.profileId)
            .putString("gatewayUrl", destination?.gateway?.gatewayUrl)
            .putBoolean("demo", destination?.gateway?.demo == true)
            .apply()
        manager.notify(
            REPLY_NOTIFICATION_ID,
            builder(REPLY_CHANNEL, title, body, context.getString(R.string.notification_update_title))
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setContentIntent(chatIntent(key))
                .build(),
        )
    }

    private fun builder(
        channel: String,
        title: String,
        text: String? = null,
        publicTitle: String,
    ): NotificationCompat.Builder {
        val icon = R.drawable.hermes_launcher_monochrome
        val accent = ContextCompat.getColor(context, R.color.hermes_notification_accent)
        val public = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setColor(accent)
            .setContentTitle(publicTitle)
            .build()
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon)
            .setColor(accent)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(text?.let { NotificationCompat.BigTextStyle().bigText(it) })
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
    }

    private fun approvalAction(label: Int, action: String, key: String): NotificationCompat.Action =
        NotificationCompat.Action.Builder(0, context.getString(label), actionIntent(action, key))
            .setAuthenticationRequired(true)
            .build()

    private fun chatIntent(key: String): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .setAction(OPEN_CHAT)
            .setData(notificationUri(key))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun actionIntent(action: String, key: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, TurnNotificationReceiver::class.java).setAction(action).setData(notificationUri(key)),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun canNotify(): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(APPROVAL_CHANNEL, context.getString(R.string.notification_channel_approvals), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(REPLY_CHANNEL, context.getString(R.string.notification_channel_replies), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(WORK_CHANNEL, context.getString(R.string.notification_channel_work), NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    private fun notificationUri(key: String): Uri =
        Uri.Builder().scheme("hermes-notification").authority("chat").appendPath(key).build()
}

/**
 * A request of several lines, such as a list of scheduled jobs, can be approved from the notification only when
 * the preview shows all of it. Otherwise the user opens the chat.
 */
private fun showsWholeRequest(summary: String): Boolean =
    '\n' !in summary.trim() || !notificationPreview(summary).endsWith("…")

internal fun notificationPreview(text: String): String {
    val plain = MarkdownPlainText.strip(text)
    val preview = plain.lineSequence().take(3).joinToString("\n", limit = 2, truncated = "…")
    if (preview.length <= 240) return preview
    val end = if (preview[239].isHighSurrogate()) 239 else 240
    return preview.take(end).trimEnd() + "…"
}

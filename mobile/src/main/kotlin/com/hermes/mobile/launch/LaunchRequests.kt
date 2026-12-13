package com.hermes.mobile.launch

import android.os.SystemClock

/**
 * In-process hand-off from [RouteActivity] to the main activity. The request never travels in an
 * intent that another app could send to the exported main activity.
 */
internal class LaunchRequests(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var pending: LaunchRequest? = null
    private var postedAt = 0L

    @Synchronized
    fun post(request: LaunchRequest) {
        pending = request
        postedAt = now()
    }

    @Synchronized
    fun clear() {
        pending = null
    }

    /** Returns the pending request once. A request older than [TTL_MS] is dropped. */
    @Synchronized
    fun take(): LaunchRequest? {
        val request = pending ?: return null
        pending = null
        return request.takeIf { now() - postedAt in 0..TTL_MS }
    }

    companion object {
        /** How long a request may wait for the main activity to start. */
        const val TTL_MS = 5_000L

        /** How long the main activity keeps a request while the saved chat loads. */
        const val READY_TIMEOUT_MS = 10_000L
    }
}

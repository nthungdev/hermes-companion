package com.hermes.mobile.launch

import android.os.SystemClock
import java.util.UUID

/** A request together with the id that [RouteActivity] put on the intent that starts the main activity. */
internal data class PendingLaunch(val id: String, val request: LaunchRequest)

/**
 * In-process hand-off from [RouteActivity] to the main activity. The request never travels in an
 * intent that another app could send to the exported main activity. Only the random id does, so the
 * main activity takes the request that its own start intent names and ignores any other launch.
 */
internal class LaunchRequests(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private var pending: PendingLaunch? = null
    private var postedAt = 0L

    /** Stores [request], replacing any older one, and returns the id the start intent must carry. */
    @Synchronized
    fun post(request: LaunchRequest): String {
        val id = newId()
        pending = PendingLaunch(id, request)
        postedAt = now()
        return id
    }

    @Synchronized
    fun clear() {
        pending = null
    }

    /**
     * Returns the pending request once, only when [id] names it. A request older than [TTL_MS] is
     * dropped. A wrong or missing id leaves the pending request in place for its own start intent.
     */
    @Synchronized
    fun take(id: String?): PendingLaunch? {
        val launch = pending ?: return null
        if (id == null || id != launch.id) return null
        pending = null
        return launch.takeIf { now() - postedAt in 0..TTL_MS }
    }

    companion object {
        /**
         * How long a request may wait for the main activity to start. The id match decides which
         * launch may take it, so this only bounds a start that is held back, such as behind the keyguard.
         */
        const val TTL_MS = 60_000L

        /** How long the main activity keeps a request while the saved chat loads. */
        const val READY_TIMEOUT_MS = 10_000L
    }
}

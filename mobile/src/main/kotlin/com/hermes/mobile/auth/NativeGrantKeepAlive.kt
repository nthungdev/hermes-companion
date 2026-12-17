package com.hermes.mobile.auth

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Starts and stops the periodic keep-alive job. */
interface KeepAliveScheduler {
    fun schedule()
    fun cancel()
}

/** What one keep-alive run asks WorkManager to do. */
enum class KeepAliveOutcome {
    /** Done until the next period. */
    Success,

    /** A gateway could not be reached: run again with backoff. */
    Retry,
}

/**
 * Keeps native grants from lapsing while the app is not used. The refresh token lasts 30 days and
 * each refresh restarts that window, so a job that refreshes about once a day keeps a grant alive for
 * as long as the phone sometimes has a network.
 *
 * [watch] schedules the job while any profile holds a grant and cancels it when none does: after
 * sign-out, and after the gateway ends the last session (`session_expired`, for example once a gateway
 * without a fixed basic-auth secret restarts). [runOnce] is the job's body.
 */
class NativeGrantKeepAlive(
    private val store: NativeGrantRepository,
    private val credentials: NativeCredentials,
    private val scheduler: KeepAliveScheduler,
) {
    /**
     * Follows the grant store for the life of [scope]. With no grant at start it leaves WorkManager
     * alone: a job left from an earlier process finds no grant and cancels itself in [runOnce].
     */
    fun watch(scope: CoroutineScope): Job = scope.launch {
        var scheduled = false
        store.statuses
            .map { statuses -> statuses.values.any { it == NativeSignInStatus.SignedIn } }
            .distinctUntilChanged()
            .collect { anyGrant ->
                if (anyGrant) {
                    scheduler.schedule()
                    scheduled = true
                } else if (scheduled) {
                    scheduler.cancel()
                    scheduled = false
                }
            }
    }

    /**
     * Refreshes every profile's grant that needs it, and cancels the job when no profile has one. A profile whose session ended is marked
     * SignInRequired by [NativeCredentials.keepAlive] and is skipped from then on. Asks for a retry
     * only when a gateway could not be reached, and never after [attempt] reaches [MAX_ATTEMPTS], so a
     * gateway that stays down waits for the next period. Logs outcome names only, never a token.
     */
    suspend fun runOnce(attempt: Int = 0): KeepAliveOutcome {
        val profiles = store.statuses.first().filterValues { it == NativeSignInStatus.SignedIn }.keys
        if (profiles.isEmpty()) {
            scheduler.cancel()
            return KeepAliveOutcome.Success
        }
        val results = profiles.map { credentials.keepAlive(it) }
        log("keep-alive run: " + results.groupingBy { it }.eachCount())
        val retry = KeepAliveResult.Retry in results && attempt + 1 < MAX_ATTEMPTS
        return if (retry) KeepAliveOutcome.Retry else KeepAliveOutcome.Success
    }

    private fun log(message: String) {
        runCatching { Log.i(TAG, message) }
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        private const val TAG = "HermesKeepAlive"
    }
}

/** The application provides the keep-alive to its worker. */
interface NativeGrantKeepAliveHost {
    val nativeGrantKeepAlive: NativeGrantKeepAlive
}

/**
 * The periodic WorkManager job. WorkManager builds it with the two-argument constructor and it finds
 * [NativeGrantKeepAlive] on the application; tests pass one in.
 */
class NativeGrantRefreshWorker(
    context: Context,
    params: WorkerParameters,
    private val keepAlive: NativeGrantKeepAlive?,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) :
        this(context, params, (context.applicationContext as? NativeGrantKeepAliveHost)?.nativeGrantKeepAlive)

    override suspend fun doWork(): Result {
        val target = keepAlive ?: return Result.success()
        return when (target.runOnce(runAttemptCount)) {
            KeepAliveOutcome.Success -> Result.success()
            KeepAliveOutcome.Retry -> Result.retry()
        }
    }
}

/** Runs [NativeGrantRefreshWorker] about once a day, only on a network, as one unique periodic job. */
class WorkManagerKeepAliveScheduler(private val context: Context) : KeepAliveScheduler {
    override fun schedule() {
        // UPDATE keeps the job's schedule, so a new sign-in or an app restart does not push the next
        // run out by another full period, and still applies a changed spec from a newer app version.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request())
    }

    internal fun request(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<NativeGrantRefreshWorker>(
            REPEAT_INTERVAL_HOURS, TimeUnit.HOURS,
            FLEX_INTERVAL_HOURS, TimeUnit.HOURS,
        )
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "hermes-native-grant-keep-alive"
        const val REPEAT_INTERVAL_HOURS = 24L
        const val FLEX_INTERVAL_HOURS = 6L
        const val BACKOFF_MINUTES = 30L
    }
}

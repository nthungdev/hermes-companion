package com.hermes.watch.protocol

/**
 * A scheduled job from `cron.manage`. [schedule] and [nextRunAt] are the gateway's own strings and are
 * null when it supplies none. [name] is display text only: it never identifies the job or its output.
 */
data class GatewayRoutine(
    val jobId: String,
    val name: String,
    val schedule: String?,
    val nextRunAt: String?,
    val enabled: Boolean,
    val status: RoutineStatus,
)

enum class RoutineStatus { SCHEDULED, PAUSED, COMPLETED, ERROR }

/**
 * Optional scheduled-job operations over `cron.manage`. Implementations check the matching
 * [GatewayFeature] for each one. Jobs are addressed by job ID inside the profile the connection is
 * signed in to. Neither Hermes 1.0.3 nor 1.0.8 can edit a schedule in place, so there is no edit.
 */
interface RoutineOperations {
    /** Includes paused jobs, which the gateway leaves out unless asked. */
    suspend fun listRoutines(): GatewayOpResult<List<GatewayRoutine>> = GatewayOpResult.Unavailable
    suspend fun pauseRoutine(jobId: String): GatewayOpResult<GatewayRoutine> = GatewayOpResult.Unavailable
    suspend fun resumeRoutine(jobId: String): GatewayOpResult<GatewayRoutine> = GatewayOpResult.Unavailable
    suspend fun removeRoutine(jobId: String): GatewayOpResult<Unit> = GatewayOpResult.Unavailable
}

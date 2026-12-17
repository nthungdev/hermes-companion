package com.hermes.mobile.auth

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
// A plain Application: HermesMobileApp would start the app's real container.
@Config(sdk = [35], application = Application::class)
class WorkManagerKeepAliveSchedulerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var scheduler: WorkManagerKeepAliveScheduler

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        scheduler = WorkManagerKeepAliveScheduler(context)
    }

    private fun infos(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(WorkManagerKeepAliveScheduler.WORK_NAME).get()

    @Test
    fun schedulesOneJob() {
        scheduler.schedule()
        scheduler.schedule()

        assertEquals(WorkInfo.State.ENQUEUED, infos().single().state)
    }

    @Test
    fun jobRunsDailyOnlyOnANetworkWithBackoff() {
        val spec = scheduler.request().workSpec

        assertTrue(spec.isPeriodic)
        assertEquals(TimeUnit.HOURS.toMillis(24), spec.intervalDuration)
        assertEquals(TimeUnit.HOURS.toMillis(6), spec.flexDuration)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.MINUTES.toMillis(30), spec.backoffDelayDuration)
    }

    @Test
    fun cancelStopsTheJob() {
        scheduler.schedule()

        scheduler.cancel()

        assertTrue(infos().all { it.state == WorkInfo.State.CANCELLED })
    }
}

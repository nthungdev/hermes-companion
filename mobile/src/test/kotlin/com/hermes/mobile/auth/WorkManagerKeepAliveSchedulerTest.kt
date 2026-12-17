package com.hermes.mobile.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
@Config(sdk = [35])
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
    fun schedulesOneDailyJobThatNeedsANetwork() {
        scheduler.schedule()
        scheduler.schedule()

        val work = infos().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
        val periodic = work.periodicityInfo!!
        assertEquals(TimeUnit.HOURS.toMillis(24), periodic.repeatIntervalMillis)
        assertEquals(TimeUnit.HOURS.toMillis(6), periodic.flexIntervalMillis)
    }

    @Test
    fun cancelStopsTheJob() {
        scheduler.schedule()

        scheduler.cancel()

        assertTrue(infos().all { it.state == WorkInfo.State.CANCELLED })
    }
}

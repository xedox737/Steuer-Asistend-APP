package com.example.data

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineBackupWorkerTest {
    private lateinit var context: Context

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    @Test fun drivePlanHasIndependentCalendarAndDisablesWithoutLocalFolder() = runBlocking<Unit> {
        val key = CloudArchivePlan.account("synthetic@example.invalid")
        val local = OfflineBackupScheduleStore(context)
        val before = local.load()
        val rule = OfflineBackupSchedule.Rule(OfflineBackupSchedule.Cadence.WEEKLY,
            java.time.LocalTime.of(8, 30), java.time.DayOfWeek.MONDAY, java.time.ZoneId.systemDefault())
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CloudArchivePlan.configure(context, key, rule)
            val state = CloudArchivePlan.load(context, key)
            assertEquals(rule, state.rule)
            val next = java.time.Instant.ofEpochMilli(state.due).atZone(rule.zone)
            assertEquals(rule.day, next.dayOfWeek)
            assertEquals(rule.time, next.toLocalTime())
            assertEquals(ListenableWorker.Result.success(), CloudArchivePlan.runDue(context, key) {
                error("Not due, must not open Room or contact Drive")
            })
            CloudArchivePlan.configure(context, key, null)
            assertEquals(null, CloudArchivePlan.load(context, key).rule)
            assertEquals(before, local.load())
        }
    }

    @Test fun deniedForegroundPromotionDoesNotAbortScheduledWork() = runBlocking<Unit> {
        promoteLocalBackup { throw android.app.ForegroundServiceStartNotAllowedException("background") }
        val errors = listOf(IllegalStateException("other"), SecurityException("permission"),
            kotlinx.coroutines.CancellationException("stop"))
        for (error in errors) {
            assertEquals(error, runCatching { promoteLocalBackup { throw error } }.exceptionOrNull())
        }
    }

    @Test fun missingOccurrenceIsRejected() = runBlocking {
        val worker = TestListenableWorkerBuilder<OfflineBackupWorker>(context).build()
        assertEquals(ListenableWorker.Result.failure(), worker.doWork())
    }

    @Test fun foregroundNotificationUsesDataSyncType() = runBlocking {
        val worker = TestListenableWorkerBuilder<OfflineBackupWorker>(context).build()
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, worker.getForegroundInfo().foregroundServiceType)
    }
}

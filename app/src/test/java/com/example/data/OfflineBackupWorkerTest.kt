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
        promoteScheduledBackup { throw android.app.ForegroundServiceStartNotAllowedException("background") }
        val errors = listOf(IllegalStateException("other"), SecurityException("permission"),
            kotlinx.coroutines.CancellationException("stop"))
        for (error in errors) {
            assertEquals(error, runCatching { promoteScheduledBackup { throw error } }.exceptionOrNull())
        }
    }

    @Test fun cloudFailureRetainsLastSuccessAndOnlyAdvancesAfterBoundedRetries() = runBlocking<Unit> {
        val email = "scheduled@example.invalid"
        val key = CloudArchivePlan.account(email)
        val due = System.currentTimeMillis() - 60_000
        val file = java.io.File(context.noBackupFilesDir, "cloud-$key.json")
        val prefs = PersistentPreferenceInventory.open(context, "google_drive_prefs")
        prefs.edit().putString("connected_email", email).putBoolean("user_disconnected", false).commit()
        try {
            // Previous app version, before the diagnostic fields existed.
            file.writeText("""{"cadence":"DAILY","zone":"UTC","time":"15:25","due":$due,"success":123,"bytes":587000,"failed":false}""")
            val network = com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.NETWORK)
            var firstStart = 0L
            repeat(2) { attempt ->
                assertEquals(ListenableWorker.Result.retry(), CloudArchivePlan.runDue(context, key, attempt) { throw network })
                val pending = CloudArchivePlan.load(context, key)
                assertEquals(due, pending.due)
                assertEquals(due, pending.lastDue)
                assertEquals(true, pending.lastStart >= due)
                if (attempt == 0) firstStart = pending.lastStart else assertEquals(firstStart, pending.lastStart)
                assertEquals(true, pending.retrying)
                assertEquals(123L, pending.success)
            }
            assertEquals(ListenableWorker.Result.failure(), CloudArchivePlan.runDue(context, key, 2) { throw network })
            val failed = CloudArchivePlan.load(context, key)
            assertEquals(CloudArchivePlan.Phase.PREPARATION, failed.failurePhase)
            assertEquals(false, failed.retrying)
            assertEquals(true, failed.due > due)
            assertEquals(587000L, failed.bytes)
            CloudArchivePlan.result(context, key, null, due, CloudArchivePlan.Phase.FOLDER, true)
            assertEquals(failed, CloudArchivePlan.load(context, key))
        } finally {
            file.delete()
            prefs.edit().remove("connected_email").remove("user_disconnected").commit()
        }
    }

    @Test fun onlyTransientFailuresBeforeUploadCanRetry() {
        val timeout = java.net.SocketTimeoutException()
        assertEquals(true, CloudArchivePlan.mayRetry(CloudArchivePlan.Phase.FOLDER, timeout, 0))
        assertEquals(false, CloudArchivePlan.mayRetry(CloudArchivePlan.Phase.UPLOAD, timeout, 0))
        assertEquals(false, CloudArchivePlan.mayRetry(CloudArchivePlan.Phase.SNAPSHOT, OfflineBackupValidationException("invalid"), 0))
        assertEquals(false, CloudArchivePlan.mayRetry(CloudArchivePlan.Phase.FOLDER,
            com.example.api.DriveAccessFailure(com.example.api.DriveAccessFailure.Reason.HTTP, 403), 0))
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

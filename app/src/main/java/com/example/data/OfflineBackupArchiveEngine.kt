package com.example.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Only retry before creating a destination file. Each attempt captures a fresh,
// fully checked snapshot and cancellation during the backoff remains effective.
internal suspend fun <T> captureScheduledSnapshot(capture: suspend () -> T): T {
    for (waitMillis in listOf(1000L, 3000L)) {
        try { return capture() }
        catch (_: BackupCaptureBusy) { kotlinx.coroutines.delay(waitMillis) }
    }
    return capture()
}

/** One verified pipeline for manual/scheduled archives; holds its generation through publication. */
internal class OfflineBackupArchiveEngine(private val context: Context, private val database: AppDatabase) {
    enum class Stage { WRITING, VERIFYING, FINALIZING }

    data class Published(
        val uri: Uri,
        val backupId: String,
        val bytes: Long,
        val sha256: String,
        val archiveInfo: OfflineBackupArchiveInfo,
        val summary: OfflineBackupSnapshot.Summary
    )

    interface Target {
        /** Checks access and available space without creating or changing destination data. */
        fun preflight(expectedCipherBytes: Long = 0)

        /**
         * Publishes a new archive and verifies the stored bytes before reporting success.
         * The caller owns [source] and holds [generation] for the duration of this call.
         * A failure or cancellation may clean up only data created by this call.
         */
        suspend fun publish(
            source: Prepared,
            generation: OfflineBackupKeyEnvelope.Generation,
            progress: (Stage) -> Unit = {}
        ): Published
    }

    class Prepared internal constructor(val file: File, val summary: OfflineBackupSnapshot.Summary,
        internal val resources: OfflineBackupResourceBudget.Estimate, val archiveInfo: OfflineBackupArchiveInfo) : AutoCloseable {
        override fun close() {
            if (file.exists() && !file.delete()) throw OfflineBackupValidationException("Das private verschlüsselte Arbeitsarchiv konnte nicht entfernt werden.")
        }
    }

    suspend fun prepare(consent: OfflineBackupCredentialSection.Consent = OfflineBackupCredentialSection.Consent(),
        trigger: OfflineBackupCredentialSection.Trigger = OfflineBackupCredentialSection.Trigger.MANUAL,
        progress: (OfflineBackupSnapshot.Progress) -> Unit = {}): Prepared {
        var pending: Prepared? = null
        var delivered = false
        try {
            val prepared = withContext(Dispatchers.IO) {
                OfflineBackupKeyManager(context).withCurrentGeneration { generation ->
                    prepareHeld(generation, consent, trigger, progress).also { pending = it }
                }
            }
            delivered = true
            return prepared
        } finally {
            // Also owns cleanup when prompt cancellation discards the IO dispatcher's return value.
            if (!delivered) pending?.close()
        }
    }
    /** A remote-only publication must never advance local history or retention. */
    suspend fun publishCloud(target: Target, scheduled: Boolean,
        progress: (Stage) -> Unit = {}): Published = withContext(Dispatchers.IO) {
        target.preflight()
        OfflineBackupKeyManager(context).withCurrentGeneration { generation ->
            val trigger = if (scheduled) OfflineBackupCredentialSection.Trigger.SCHEDULED
                else OfflineBackupCredentialSection.Trigger.MANUAL
            prepareHeld(generation, OfflineBackupCredentialSection.Consent(), trigger, {}, target).use {
                target.publish(it, generation, progress)
            }
        }
    }

    suspend fun publish(destination: Target,
        trigger: OfflineBackupCredentialSection.Trigger = OfflineBackupCredentialSection.Trigger.MANUAL,
        snapshotProgress: (OfflineBackupSnapshot.Progress) -> Unit = {},
        destinationProgress: (OfflineBackupArchiveEngine.Stage) -> Unit = {},
        onLocalPublished: (Published) -> Unit = {},
        driveTargetProvider: (suspend () -> Target?)? = null,
        driveProgress: (OfflineBackupArchiveEngine.Stage) -> Unit = {},
        onDriveResult: ((kotlin.Result<OfflineBackupArchiveEngine.Published>) -> Unit)? = null,
        rescue: Boolean = false, operationId: String = UUID.randomUUID().toString(),
        cancellationOutcome: () -> OfflineBackupHistory.Outcome = { OfflineBackupHistory.Outcome.CANCELLED }): OfflineBackupArchiveEngine.Published =
        withContext(Dispatchers.IO) {
            val history = OfflineBackupHistory(context)
            val origin = if (trigger == OfflineBackupCredentialSection.Trigger.MANUAL) OfflineBackupHistory.Origin.MANUAL
                else OfflineBackupHistory.Origin.AUTOMATIC
            fun event(outcome: OfflineBackupHistory.Outcome, published: OfflineBackupArchiveEngine.Published? = null,
                failure: OfflineBackupHistory.Failure? = null): OfflineBackupHistory.Event = OfflineBackupHistory.Event(
                operationId, if (rescue) OfflineBackupHistory.Kind.PARTIAL else OfflineBackupHistory.Kind.FULL, outcome, System.currentTimeMillis(), published?.bytes, failure, origin,
                published?.backupId, published?.uri?.toString(), published?.summary?.files?.toLong(),
                published?.summary?.rowCounts?.values?.fold(0L) { total, count -> Math.addExact(total, count) })
            require(!rescue || origin == OfflineBackupHistory.Origin.MANUAL && driveTargetProvider == null)
            if (rescue) history.record(event(OfflineBackupHistory.Outcome.STARTED))
            else history.beginFullBackup(operationId, origin, System.currentTimeMillis())
            var published: OfflineBackupArchiveEngine.Published? = null
            try {
                destination.preflight()
                OfflineBackupKeyManager(context).withCurrentGeneration { generation ->
                    prepareHeld(generation, OfflineBackupCredentialSection.Consent(), trigger, snapshotProgress, destination, rescue).use { source ->
                        val localPublished = destination.publish(source, generation, destinationProgress).also { published = it }
                        history.record(event(OfflineBackupHistory.Outcome.VERIFIED, localPublished))
                        onLocalPublished(localPublished)
                        if (driveTargetProvider != null) {
                            val driveResult = try {
                                val target = checkNotNull(driveTargetProvider()) { "Drive nicht verfügbar." }
                                target.preflight(source.file.length())
                                Result.success(target.publish(source, generation, driveProgress))
                            } catch (error: CancellationException) {
                                onDriveResult?.invoke(Result.failure(error))
                                throw error
                            } catch (error: Exception) {
                                Result.failure(error)
                            }
                            onDriveResult?.invoke(driveResult)
                        }
                        localPublished
                    }
                }
            } catch (error: Throwable) {
                val confirmed = published
                try { withContext(NonCancellable) {
                    history.record(if (confirmed != null) event(OfflineBackupHistory.Outcome.VERIFIED, confirmed)
                    else if (error is CancellationException) {
                        val outcome = try { cancellationOutcome().takeIf {
                            it == OfflineBackupHistory.Outcome.CANCELLED || it == OfflineBackupHistory.Outcome.INTERRUPTED
                        } ?: OfflineBackupHistory.Outcome.INTERRUPTED } catch (_: Exception) { OfflineBackupHistory.Outcome.INTERRUPTED }
                        event(outcome)
                    }
                    else event(OfflineBackupHistory.Outcome.FAILED, failure = when (error) {
                        is OfflineBackupTargetUnavailable, is SecurityException -> OfflineBackupHistory.Failure.UNAVAILABLE
                        is BackupCapacityFailure -> OfflineBackupHistory.Failure.CAPACITY
                        is BackupCaptureBusy -> OfflineBackupHistory.Failure.BUSY
                        is java.io.IOException -> OfflineBackupHistory.Failure.STORAGE
                        is OfflineBackupValidationException -> OfflineBackupHistory.Failure.VALIDATION
                        else -> OfflineBackupHistory.Failure.UNKNOWN
                    }))
                } } catch (historyError: Exception) { error.addSuppressed(historyError) }
                if (confirmed != null && error !is CancellationException)
                    throw OfflineBackupValidationException("Die Sicherung wurde geprüft gespeichert; private Arbeitsdaten konnten nicht vollständig entfernt werden.")
                throw error
            }
            requireNotNull(published)
        }

    private suspend fun prepareHeld(generation: OfflineBackupKeyEnvelope.Generation,
        consent: OfflineBackupCredentialSection.Consent, trigger: OfflineBackupCredentialSection.Trigger,
        progress: (OfflineBackupSnapshot.Progress) -> Unit, destination: Target? = null, rescue: Boolean = false): Prepared {
        var pending: Prepared? = null; var handedOver = false
        try {
            suspend fun capture() = OfflineBackupSnapshot.capture(context, database, rescue = rescue,
                credentials = if (rescue) null else OfflineBackupSnapshot.CredentialCapture(generation, consent, trigger),
                progress = progress)
            val fixed = if (trigger == OfflineBackupCredentialSection.Trigger.SCHEDULED && destination is OfflineBackupDestination)
                captureScheduledSnapshot { capture() } else capture()
            val result = fixed.use { snapshot ->
                val parent = File(context.filesDir, "offline-backup-staging")
                val resources = OfflineBackupResourceBudget.checkPrepared(parent, snapshot)
                destination?.preflight(resources.targetArchiveBytes)
                val file = File(parent, "encrypted-${UUID.randomUUID()}.immopilot")
                check(file.createNewFile()) { "Ein eindeutiger verschlüsselter Arbeitsplatz konnte nicht angelegt werden." }
                val prepared = Prepared(file, snapshot.summary, resources, snapshot.archiveInfo)
                pending = prepared
                FileOutputStream(file).use { output ->
                    val unclosed = object : FilterOutputStream(output) {
                        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
                        override fun close() = flush()
                    }
                    OfflineBackupArchiveCrypto.encrypt(generation, unclosed) { snapshot.writeArchive(it) }
                    currentCoroutineContext().ensureActive(); output.fd.sync()
                }
                OfflineBackupArchiveValidator.verifyPrepared(context, file, generation, snapshot.summary)
                prepared
            }
            handedOver = true
            return result
        } finally { if (!handedOver) pending?.close() }
    }

}

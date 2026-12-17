package com.example.data

import android.content.Context
import android.util.AtomicFile
import androidx.work.*
import com.example.api.DriveBackupArchiveTransport
import com.example.api.DriveAccessFailure
import com.example.api.GoogleDriveClient
import com.google.android.gms.auth.GoogleAuthUtil
import java.io.File
import java.time.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** Device-only consent and result. WorkManager owns reboot recovery, the shared calendar owns due dates. */
internal object CloudArchivePlan {
    const val WORK = "immopilot-cloud-archive"
    val revision = MutableStateFlow(0L)
    enum class Phase { PREPARATION, SIGN_IN, FOLDER, SNAPSHOT, UPLOAD }
    data class State(val rule: OfflineBackupSchedule.Rule? = null, val due: Long = 0,
        val success: Long = 0, val bytes: Long = 0, val failed: Boolean = false,
        val failurePhase: Phase? = null, val retrying: Boolean = false, val failedAt: Long = 0,
        val lastDue: Long = 0, val lastStart: Long = 0)

    fun account(email: String) = StableDocumentIdentity.sha256(email.trim().lowercase().toByteArray())
    private fun file(context: Context, key: String): AtomicFile {
        require(key.matches(Regex("[a-f0-9]{64}")))
        return AtomicFile(File(context.noBackupFilesDir, "cloud-$key.json"))
    }

    @Synchronized fun load(context: Context, key: String): State {
        val raw = try { file(context, key).readFully() } catch (_: java.io.FileNotFoundException) { return State() }
        val json = JSONObject(String(raw, Charsets.UTF_8))
        val rule = if (!json.has("cadence")) null else OfflineBackupSchedule.Rule(
            OfflineBackupSchedule.Cadence.valueOf(json.getString("cadence")), LocalTime.parse(json.getString("time")),
            json.optString("day").takeIf { it.isNotBlank() }?.let(DayOfWeek::valueOf), ZoneId.of(json.getString("zone")))
        return State(rule, json.getLong("due"), json.getLong("success"), json.getLong("bytes"), json.getBoolean("failed"),
            Phase.entries.firstOrNull { it.name == json.optString("failurePhase") },
            json.optBoolean("retrying"), json.optLong("failedAt"),
            json.optLong("lastDue"), json.optLong("lastStart"))
    }

    private fun write(context: Context, key: String, state: State) {
        val bytes = JSONObject().apply {
            put("due", state.due); put("success", state.success); put("bytes", state.bytes); put("failed", state.failed)
            put("failurePhase", state.failurePhase?.name)
            put("retrying", state.retrying)
            put("failedAt", state.failedAt)
            put("lastDue", state.lastDue); put("lastStart", state.lastStart)
            state.rule?.let {
                put("cadence", it.cadence.name); put("time", it.time.toString())
                put("day", it.day?.name); put("zone", it.zone.id)
            }
        }.toString().toByteArray()
        val target = file(context, key)
        val out = target.startWrite()
        try { out.write(bytes); target.finishWrite(out) }
        catch (error: Exception) { target.failWrite(out); throw error }
        revision.value++
    }

    @Synchronized fun configure(context: Context, key: String, rule: OfflineBackupSchedule.Rule?) {
        val previous = load(context, key)
        val next = rule?.let { OfflineBackupSchedule.next(it, Instant.now()).toEpochMilli() } ?: 0L
        val work = WorkManager.getInstance(context)
        val name = "$WORK-$key"
        if (rule == null) {
            write(context, key, previous.copy(rule = null, due = 0, retrying = false))
            work.cancelUniqueWork(name).result.get()
        } else {
            val request = PeriodicWorkRequestBuilder<OfflineBackupWorker>(15, TimeUnit.MINUTES)
                .setInputData(workDataOf(WORK to true, "account" to key))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay((next - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS).build()
            work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request).result.get()
            write(context, key, previous.copy(rule = rule, due = next, retrying = false))
        }
    }

    @Synchronized fun result(context: Context, key: String, published: OfflineBackupArchiveEngine.Published?, due: Long? = null,
        phase: Phase? = null, retrying: Boolean = false) {
        val old = load(context, key)
        if (due != null && (old.rule == null || old.due != due)) return
        val now = Instant.now()
        val next = if (!retrying && due != null && old.rule != null)
            OfflineBackupSchedule.next(old.rule, now).toEpochMilli() else old.due
        write(context, key, old.copy(due = next, failed = published == null,
            failurePhase = phase, retrying = retrying, failedAt = if (published == null) now.toEpochMilli() else 0,
            success = if (published != null) now.toEpochMilli() else old.success, bytes = published?.bytes ?: old.bytes))
    }

    // After publication starts the server may already have the archive, even on timeout.
    internal fun mayRetry(phase: Phase, error: Exception, attempt: Int): Boolean {
        if (phase == Phase.UPLOAD || attempt >= 2) return false
        return when (error) {
            is BackupCaptureBusy -> true
            is DriveAccessFailure -> error.reason == DriveAccessFailure.Reason.NETWORK ||
                error.reason == DriveAccessFailure.Reason.TIMEOUT || error.httpStatus in listOf(408, 429, 500, 502, 503, 504)
            is java.io.IOException -> phase == Phase.SIGN_IN || phase == Phase.FOLDER
            else -> false
        }
    }

    // Keep the first start when WorkManager retries the same occurrence.
    @Synchronized private fun recordStart(context: Context, key: String, due: Long, started: Long): Boolean {
        val current = load(context, key)
        if (current.rule == null || current.due != due) return false
        if (current.lastDue != due) write(context, key, current.copy(lastDue = due, lastStart = started))
        return true
    }

    suspend fun runDue(context: Context, key: String, attempt: Int = 0, prepare: suspend () -> AppDatabase): ListenableWorker.Result {
        val state = load(context, key)
        val started = System.currentTimeMillis()
        if (state.rule == null || state.due > started) return ListenableWorker.Result.success()
        val prefs = PersistentPreferenceInventory.open(context, "google_drive_prefs")
        fun connected() = !prefs.getBoolean("user_disconnected", false) &&
            prefs.getString("connected_email", null)?.let(::account) == key &&
            !prefs.getBoolean("drive_reauthorization_required", false)
        if (!connected() || !recordStart(context, key, state.due, started)) return ListenableWorker.Result.success()
        var phase = Phase.PREPARATION
        try {
            val database = prepare()
            database.openHelper.writableDatabase
            OfflineBackupCoordinator.shared.awaitInitialization()
            if (OfflineBackupCoordinator.shared.observeRestoreJournal(context)) return ListenableWorker.Result.retry()
            phase = Phase.SIGN_IN
            val email = requireNotNull(prefs.getString("connected_email", null))
            check(account(email) == key)
            val token = prefs.getString("access_token", null)?.takeIf(String::isNotBlank)?.also {
                check(System.currentTimeMillis() < prefs.getLong("access_token_expires_at", 0))
            } ?: GoogleAuthUtil.getToken(context, email, "oauth2:https://www.googleapis.com/auth/drive.file")
            check(connected())
            phase = Phase.FOLDER
            val folder = requireNotNull(GoogleDriveClient.findAppDataFolder(token))
            val transport = DriveBackupArchiveTransport(context, token, folder.id)
            val guarded = object : OfflineBackupArchiveEngine.Target by transport {
                override suspend fun publish(source: OfflineBackupArchiveEngine.Prepared,
                    generation: OfflineBackupKeyEnvelope.Generation, progress: (OfflineBackupArchiveEngine.Stage) -> Unit):
                    OfflineBackupArchiveEngine.Published {
                    currentCoroutineContext().ensureActive()
                    check(connected() && load(context, key).due == state.due)
                    phase = Phase.UPLOAD
                    return transport.publish(source, generation, progress)
                }
            }
            phase = Phase.SNAPSHOT
            result(context, key, OfflineBackupArchiveEngine(context, database).publishCloud(guarded, true), state.due)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (!connected() || load(context, key).due != state.due) return ListenableWorker.Result.success()
            val retry = mayRetry(phase, error, attempt)
            val failedPhase = if (error is DriveAccessFailure && error.httpStatus == 401) Phase.SIGN_IN else phase
            result(context, key, null, state.due, failedPhase, retry)
            return if (retry) ListenableWorker.Result.retry() else ListenableWorker.Result.failure()
        }
        return ListenableWorker.Result.success()
    }
}

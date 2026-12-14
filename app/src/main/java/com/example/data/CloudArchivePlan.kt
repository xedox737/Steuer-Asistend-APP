package com.example.data

import android.content.Context
import android.util.AtomicFile
import androidx.work.*
import com.example.api.DriveBackupArchiveTransport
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
    data class State(val rule: OfflineBackupSchedule.Rule? = null, val due: Long = 0,
        val success: Long = 0, val bytes: Long = 0, val failed: Boolean = false)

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
        return State(rule, json.getLong("due"), json.getLong("success"), json.getLong("bytes"), json.getBoolean("failed"))
    }

    private fun write(context: Context, key: String, state: State) {
        val bytes = JSONObject().apply {
            put("due", state.due); put("success", state.success); put("bytes", state.bytes); put("failed", state.failed)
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
            write(context, key, previous.copy(rule = null, due = 0))
            work.cancelUniqueWork(name).result.get()
        } else {
            val request = PeriodicWorkRequestBuilder<OfflineBackupWorker>(15, TimeUnit.MINUTES)
                .setInputData(workDataOf(WORK to true, "account" to key))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay((next - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS).build()
            work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request).result.get()
            write(context, key, previous.copy(rule = rule, due = next))
        }
    }

    @Synchronized fun result(context: Context, key: String, published: OfflineBackupArchiveEngine.Published?, due: Long? = null) {
        val old = load(context, key)
        val now = Instant.now()
        val next = if (due != null && old.due == due && old.rule != null)
            OfflineBackupSchedule.next(old.rule, now).toEpochMilli() else old.due
        write(context, key, old.copy(due = next, failed = published == null,
            success = if (published != null) now.toEpochMilli() else old.success, bytes = published?.bytes ?: old.bytes))
    }

    suspend fun runDue(context: Context, key: String, prepare: suspend () -> AppDatabase): ListenableWorker.Result {
        val state = load(context, key)
        if (state.rule == null || state.due > System.currentTimeMillis()) return ListenableWorker.Result.success()
        val prefs = PersistentPreferenceInventory.open(context, "google_drive_prefs")
        fun connected() = !prefs.getBoolean("user_disconnected", false) &&
            prefs.getString("connected_email", null)?.let(::account) == key &&
            !prefs.getBoolean("drive_reauthorization_required", false)
        if (!connected()) return ListenableWorker.Result.success()
        try {
            val database = prepare()
            database.openHelper.writableDatabase
            OfflineBackupCoordinator.shared.awaitInitialization()
            if (OfflineBackupCoordinator.shared.observeRestoreJournal(context)) return ListenableWorker.Result.retry()
            val email = requireNotNull(prefs.getString("connected_email", null))
            check(account(email) == key)
            val token = prefs.getString("access_token", null)?.takeIf(String::isNotBlank)?.also {
                check(System.currentTimeMillis() < prefs.getLong("access_token_expires_at", 0))
            } ?: GoogleAuthUtil.getToken(context, email, "oauth2:https://www.googleapis.com/auth/drive.file")
            check(connected())
            val folder = requireNotNull(GoogleDriveClient.findAppDataFolder(token))
            val transport = DriveBackupArchiveTransport(context, token, folder.id)
            val guarded = object : OfflineBackupArchiveEngine.Target by transport {
                override suspend fun publish(source: OfflineBackupArchiveEngine.Prepared,
                    generation: OfflineBackupKeyEnvelope.Generation, progress: (OfflineBackupArchiveEngine.Stage) -> Unit):
                    OfflineBackupArchiveEngine.Published {
                    currentCoroutineContext().ensureActive()
                    check(connected() && load(context, key).due == state.due)
                    return transport.publish(source, generation, progress)
                }
            }
            result(context, key, OfflineBackupArchiveEngine(context, database).publishCloud(guarded, true), state.due)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { result(context, key, null, state.due) }
        return ListenableWorker.Result.success()
    }
}

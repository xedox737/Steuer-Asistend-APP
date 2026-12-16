package com.example.api

import android.content.Context
import android.net.Uri
import com.example.data.DrivePendingWrites
import com.example.data.OfflineBackupArchiveEngine
import com.example.data.OfflineBackupArchiveHeader
import com.example.data.StableDocumentIdentity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.BufferedSink
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject

/**
 * File-backed upload of one already prepared, encrypted full archive.
 *
 * The encrypted file is streamed from disk; no complete archive is ever materialised in the
 * heap. Identity comes from the authenticated archive header and appProperties, never from a
 * filename. A Google-allocated ID is reserved locally before the first POST, so an uncertain
 * media result can be retried against the same owned object instead of creating a second copy.
 */
internal class DriveBackupArchiveTransport(
    private val context: Context,
    private val accessToken: String,
    private val folderId: String,
    private val mimeType: String = DEFAULT_MIME,
    private val executor: suspend (Request) -> Response = { request -> defaultExecutor(request, accessToken) }
) : OfflineBackupArchiveEngine.Target {

    data class RemoteArchive(val fileId: String, val name: String, val archiveId: String,
        val bytes: Long, val sha256: String, val createdMillis: Long? = null)

    init {
        require(accessToken.isNotBlank()) { "Drive-Zugang fehlt." }
        require(folderId.matches(Regex("[A-Za-z0-9_-]{1,256}"))) { "Drive-Zielordner fehlt oder ist ungültig." }
        require(mimeType.contains('/') && mimeType.isNotBlank()) { "Ungültiger MIME-Typ." }
    }

    override fun preflight(expectedCipherBytes: Long) {
        // The engine calls preflight() before the snapshot exists; zero means "not known yet".
        if (expectedCipherBytes == 0L) return
        require(expectedCipherBytes in 1..MAX_CIPHER_BYTES) {
            "Die verschlüsselte Sicherung liegt außerhalb der unterstützten Größe."
        }
    }

    /** Only finished archives in this app's backup folder are offered for restore. */
    suspend fun listCompleted(): List<RemoteArchive> = withContext(Dispatchers.IO) {
        val result = mutableListOf<RemoteArchive>()
        var pageToken: String? = null
        val seenPages = mutableSetOf<String>()
        do {
            pageToken?.let { require(seenPages.add(it)) { "Die Drive-Archivliste wiederholt eine Seite." } }
            val url = "https://www.googleapis.com/drive/v3/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", "'$folderId' in parents and trashed = false")
                .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,parents,appProperties,createdTime,sha256Checksum)")
                .addQueryParameter("pageSize", "1000")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }.build()
            val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
            val page = execute(request).use { response ->
                if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
                JSONObject(response.body?.string().orEmpty())
            }
            val files = if (page.has("files")) page.getJSONArray("files") else JSONArray()
            for (index in 0 until files.length()) {
                currentCoroutineContext().ensureActive()
                parseComplete(files.getJSONObject(index))?.let(result::add)
            }
            require(result.size <= 10_000) { "Zu viele Drive-Sicherungen im Zielordner." }
            pageToken = page.optString("nextPageToken").takeIf(String::isNotBlank)
        } while (pageToken != null)
        result.sortedByDescending { it.createdMillis }
    }

    /** Download is never installed directly. The encrypted bytes must pass restore inspection. */
    suspend fun downloadForRestore(remote: RemoteArchive, destination: File): File = withContext(Dispatchers.IO) {
        require(!destination.exists()) { "Der private Downloadplatz ist bereits belegt." }
        val current = parseComplete(readMetadata(remote.fileId))
            ?: throw DriveAccessFailure(DriveAccessFailure.Reason.INVALID_METADATA)
        require(current == remote) { "Die ausgewählte Drive-Sicherung hat sich geändert. Bitte neu auswählen." }
        val url = "https://www.googleapis.com/drive/v3/files/${remote.fileId}?alt=media".toHttpUrl()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
        var complete = false
        try {
            execute(request).use { response ->
                if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
                val input = response.body?.byteStream()
                    ?: throw DriveAccessFailure(DriveAccessFailure.Reason.INVALID_METADATA)
                val hash = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                input.use { source -> FileOutputStream(destination).use { target ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        copied += count
                        require(copied <= remote.bytes) { "Die Drive-Sicherung ist größer als angegeben." }
                        target.write(buffer, 0, count)
                        hash.update(buffer, 0, count)
                    }
                    target.fd.sync()
                } }
                require(copied == remote.bytes && hex(hash.digest()) == remote.sha256) {
                    "Die Drive-Sicherung ist unvollständig oder beschädigt."
                }
            }
            val header = destination.inputStream().use { OfflineBackupArchiveHeader.read(it) }
            require(header.dataKey.archiveId == remote.archiveId) { "Die Drive-Sicherung hat eine andere Archiv-ID." }
            complete = true
            destination
        } finally { if (!complete) destination.delete() }
    }

    private fun parseComplete(meta: JSONObject): RemoteArchive? {
        val id = meta.optString("id")
        val props = meta.optJSONObject("appProperties") ?: return null
        val parents = meta.optJSONArray("parents") ?: return null
        val archiveId = props.optString("archiveId")
        val hash = props.optString("contentSha256").lowercase(Locale.ROOT)
        val bytes = meta.optLong("size", -1L)
        if (!id.matches(Regex("[A-Za-z0-9_-]{1,256}")) || parents.length() != 1 ||
            parents.optString(0) != folderId || meta.optString("mimeType") != mimeType ||
            props.optString("appName") != DriveEnvironment.appIdentifier ||
            props.optString("entityType") != ENTITY_TYPE || props.optString("schemaVersion") != SCHEMA_VERSION ||
            props.optString("state") != STATE_COMPLETE || archiveId.isBlank() ||
            !hash.matches(Regex("[0-9a-f]{64}")) || bytes !in 1..MAX_CIPHER_BYTES) return null
        val driveHash = meta.optString("sha256Checksum").takeIf(String::isNotBlank)
        if (driveHash != null && !driveHash.equals(hash, true)) return null
        val created = meta.optString("createdTime").takeIf(String::isNotBlank)?.let {
            runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
        }
        return RemoteArchive(id, meta.optString("name"), archiveId, bytes, hash, created)
    }

    override suspend fun publish(
        source: OfflineBackupArchiveEngine.Prepared,
        generation: com.example.data.OfflineBackupKeyEnvelope.Generation,
        progress: (OfflineBackupArchiveEngine.Stage) -> Unit
    ): OfflineBackupArchiveEngine.Published = GoogleDriveClient.withCreateRecovery(context) {
        withContext(Dispatchers.IO) {
            val file = source.file
            require(file.isFile && file.length() in 1..MAX_CIPHER_BYTES) {
                "Das vorbereitete verschlüsselte Archiv ist nicht vollständig."
            }
            val bytes = file.length()
            val header = file.inputStream().use { OfflineBackupArchiveHeader.read(it) }
            require(header.recovery.generationId == generation.recovery.generationId) {
                "Die Schlüsselgeneration passt nicht zum vorbereiteten Archiv."
            }
            val archiveId = header.dataKey.archiveId
            val localSha256 = sha256(file)

            val identity = JSONObject()
                .put("entityType", ENTITY_TYPE)
                .put("archiveId", archiveId)
            val properties = JSONObject()
                .put("appName", DriveEnvironment.appIdentifier)
                .put("entityType", ENTITY_TYPE)
                .put("schemaVersion", SCHEMA_VERSION)
                .put("archiveId", archiveId)
                .put("contentSha256", localSha256)
                .put("state", STATE_PENDING)
            val scope = creationScope(context)
            val key = StableDocumentIdentity.sha256(canonicalDriveJson(identity).toByteArray(Charsets.UTF_8))
            val journal = DrivePendingWrites(context)
            // The reservation is the only authority for a retry after an unclear result.
            // pendingCreation is read-only; allocation is suspend and must happen outside
            // the journal lock. A previously journaled hash of this exact archive is reused.
            val pending = journal.pendingCreation(scope, key)
            val creation = if (pending != null && pending.hashes.contains(localSha256)) pending
            else {
                val allocated = allocateId()
                journal.creation(scope, key, localSha256) { allocated }
            }
            val fileId = creation.fileId

            val alreadyComplete = createMetadataOnly(fileId, archiveId, properties)
            if (alreadyComplete) {
                // A lost finalization response must be recognised, never overwritten.
                progress(OfflineBackupArchiveEngine.Stage.VERIFYING)
                verifyRemote(fileId, bytes, localSha256,
                    JSONObject(properties.toString()).put("state", STATE_COMPLETE), finalize = false)
            } else {
                progress(OfflineBackupArchiveEngine.Stage.WRITING)
                uploadMedia(fileId, file, bytes, localSha256)
                progress(OfflineBackupArchiveEngine.Stage.VERIFYING)
                verifyRemote(fileId, bytes, localSha256, properties, finalize = true)
            }
            progress(OfflineBackupArchiveEngine.Stage.FINALIZING)

            OfflineBackupArchiveEngine.Published(
                uri = Uri.parse("https://www.googleapis.com/drive/v3/files/$fileId"),
                backupId = archiveId,
                bytes = bytes,
                sha256 = localSha256,
                archiveInfo = source.archiveInfo,
                summary = source.summary
            )
        }
    }

    private suspend fun allocateId(): String {
        val url = "https://www.googleapis.com/drive/v3/files/generateIds?count=1&space=drive&type=files".toHttpUrl()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
        execute(request).use { response ->
            if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
            val ids = JSONObject(response.body?.string().orEmpty()).getJSONArray("ids")
            require(ids.length() == 1) { "Drive hat keine eindeutige Datei-ID reserviert." }
            val id = ids.getString(0)
            require(id.matches(Regex("[A-Za-z0-9_-]{1,256}"))) { "Die reservierte Drive-ID ist ungültig." }
            return id
        }
    }

    /** Returns true only for an already verified complete object of this exact reservation. */
    private suspend fun createMetadataOnly(fileId: String, archiveId: String, properties: JSONObject): Boolean {
        val metadata = JSONObject()
            .put("id", fileId)
            .put("name", "ImmoPilot-$archiveId.immopilot")
            .put("mimeType", mimeType)
            .put("parents", JSONArray().put(folderId))
            .put("appProperties", properties)
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files".toHttpUrl())
            .header("Authorization", "Bearer $accessToken")
            .post(metadata.toString().toRequestBody(JSON_MIME))
            .build()
        var duplicate = false
        execute(request).use { response ->
            when (response.code) {
                200, 201 -> {
                    val created = JSONObject(response.body?.string().orEmpty())
                    require(created.getString("id") == fileId) { "Drive hat eine andere Datei-ID vergeben." }
                }
                // A retry after an unclear POST result reaches this branch. Presence alone is
                // never authority: the owned object must match our reserved identity and parent.
                409 -> { response.close(); duplicate = true }
                else -> throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
            }
        }
        return if (duplicate) validateReservedFile(fileId, properties) else false
    }

    private suspend fun uploadMedia(fileId: String, file: File, bytes: Long, localSha256: String) {
        val url = "https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media".toHttpUrl()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .patch(ArchiveBody(file, bytes, localSha256, mimeType))
            .build()
        try {
            execute(request).use { response ->
                if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
            }
        } catch (error: SocketTimeoutException) {
            currentCoroutineContext().ensureActive()
            // Never expose transport details: only the classified kind reaches the UI.
            throw DriveAccessFailure(DriveAccessFailure.Reason.TIMEOUT)
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            if (error is DriveAccessFailure) throw error
            throw DriveAccessFailure(DriveAccessFailure.Reason.NETWORK)
        }
    }

    private suspend fun verifyRemote(fileId: String, bytes: Long,
        localSha256: String, expectedProperties: JSONObject, finalize: Boolean) {
        val meta = readMetadata(fileId)
        require(meta.getString("id") == fileId) { "Die geprüfte Drive-Datei hat eine andere ID." }
        require(meta.getString("mimeType") == mimeType) { "Die geprüfte Drive-Datei hat einen anderen MIME-Typ." }
        val parents = meta.getJSONArray("parents")
        require(parents.length() == 1 && parents.getString(0) == folderId) { "Die geprüfte Drive-Datei liegt außerhalb des Zielordners." }
        expectedProperties.keys().asSequence().forEach { key ->
            require(meta.optJSONObject("appProperties")?.optString(key) == expectedProperties.getString(key)) {
                "Die geprüfte Drive-Datei hat abweichende Archiv-Eigenschaften."
            }
        }
        val remoteSize = meta.optLong("size", -1L)
        if (remoteSize != bytes) throw DriveSyncConflict(
            DriveSyncCheck.ORIGINAL_SIZE_INVALID, expectedBytes = bytes, actualBytes = remoteSize)
        val remoteHash = meta.optString("sha256Checksum").takeIf { it.isNotBlank() && it != "null" }
            ?.lowercase(Locale.ROOT)
            ?: sha256OfRemoteBytes(fileId, bytes)
        if (!remoteHash.equals(localSha256, ignoreCase = true)) throw DriveSyncConflict(
            DriveSyncCheck.ORIGINAL_CHECKSUM_MISMATCH, expectedBytes = bytes, actualBytes = remoteSize)
        if (finalize) markComplete(fileId, expectedProperties)
    }

    /** Metadata GET used for both the 409 retry fence and the final verification. */
    private suspend fun readMetadata(fileId: String): JSONObject {
        val fields = "id,name,mimeType,size,parents,appProperties,createdTime,sha256Checksum,version"
        val url = "https://www.googleapis.com/drive/v3/files/$fileId?fields=$fields".toHttpUrl()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
        return execute(request).use { response ->
            if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
            JSONObject(response.body?.string().orEmpty())
        }
    }

    /** A reserved ID that already exists is accepted only as our own object; returns its state. */
    private suspend fun validateReservedFile(fileId: String, properties: JSONObject): Boolean {
        val meta = readMetadata(fileId)
        require(meta.getString("id") == fileId) { "Die reservierte Drive-Datei hat eine andere ID." }
        require(meta.getString("mimeType") == mimeType) { "Die reservierte Drive-Datei hat einen anderen MIME-Typ." }
        val parents = meta.getJSONArray("parents")
        require(parents.length() == 1 && parents.getString(0) == folderId) { "Die reservierte Drive-Datei liegt außerhalb des Zielordners." }
        val owned = meta.optJSONObject("appProperties")
            ?: throw DriveSyncConflict(DriveSyncCheck.LOCAL_PRECONDITION)
        listOf("appName", "entityType", "schemaVersion", "archiveId", "contentSha256").forEach { key ->
            require(owned.optString(key) == properties.getString(key)) {
                "Die reservierte Drive-Datei hat abweichende Archiv-Eigenschaften."
            }
        }
        val state = owned.optString("state")
        require(state == STATE_PENDING || state == STATE_COMPLETE) {
            "Die reservierte Drive-Datei hat einen unbekannten Status."
        }
        return state == STATE_COMPLETE
    }

    /** Only a fully verified archive may present itself as a finished backup. */
    private suspend fun markComplete(fileId: String, properties: JSONObject) {
        val complete = JSONObject(properties.toString()).put("state", STATE_COMPLETE)
        val metadata = JSONObject().put("appProperties", complete)
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId".toHttpUrl())
            .header("Authorization", "Bearer $accessToken")
            .patch(metadata.toString().toRequestBody(JSON_MIME))
            .build()
        try {
            execute(request).use { response ->
                if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
                val body = JSONObject(response.body?.string().orEmpty())
                require(body.getString("id") == fileId) { "Die fertige Drive-Datei hat eine andere ID." }
            }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            if (error is DriveAccessFailure) throw error
            throw DriveAccessFailure(DriveAccessFailure.Reason.NETWORK)
        }
        val state = readMetadata(fileId).optJSONObject("appProperties")?.optString("state")
        require(state == STATE_COMPLETE) { "Die Drive-Datei konnte nicht als fertig markiert werden." }
    }

    private suspend fun sha256OfRemoteBytes(fileId: String, expectedBytes: Long): String {
        val url = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media".toHttpUrl()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $accessToken").build()
        execute(request).use { response ->
            if (!response.isSuccessful) throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, response.code)
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var remaining = expectedBytes
            response.body?.byteStream()?.use { input ->
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val wanted = minOf(buffer.size.toLong(), remaining).toInt()
                    val count = input.read(buffer, 0, wanted)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                    remaining -= count.toLong()
                }
                require(remaining == 0L) { "Die heruntergeladene Sicherung ist unvollständig." }
                require(input.read() == -1) { "Die heruntergeladene Sicherung ist zu groß." }
            } ?: throw DriveAccessFailure(DriveAccessFailure.Reason.INVALID_METADATA)
            return hex(digest.digest())
        }
    }

    private suspend fun execute(request: Request): Response {
        val response = try {
            executor(request)
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw error
        }
        if (response.code == 401) {
            response.close()
            throw DriveAccessFailure(DriveAccessFailure.Reason.HTTP, 401)
        }
        return response
    }

    private inner class ArchiveBody(
        private val file: File,
        private val expectedBytes: Long,
        private val expectedSha256: String,
        private val mediaType: String
    ) : RequestBody() {
        override fun contentType() = mediaType.toMediaType()
        override fun contentLength() = expectedBytes
        override fun writeTo(sink: BufferedSink) {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var written = 0L
            file.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    written += count
                    require(written <= expectedBytes) { "Das Archiv ist während der Übertragung gewachsen." }
                    digest.update(buffer, 0, count)
                    sink.write(buffer, 0, count)
                }
            }
            require(written == expectedBytes) { "Das Archiv wurde nicht vollständig übertragen." }
            require(hex(digest.digest()) == expectedSha256) { "Das Archiv wurde während der Übertragung geändert." }
        }
    }

    companion object {
        private const val ENTITY_TYPE = "backupArchive"
        private const val SCHEMA_VERSION = "1"
        private const val STATE_PENDING = "pending"
        private const val STATE_COMPLETE = "complete"
        private const val DEFAULT_MIME = "application/octet-stream"
        private const val MAX_CIPHER_BYTES = 2L * 1024 * 1024 * 1024 + 64L * 1024 * 1024
        private val JSON_MIME = "application/json; charset=UTF-8".toMediaType()
        private val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.MINUTES)
            .writeTimeout(10, TimeUnit.MINUTES)
            .callTimeout(30, TimeUnit.MINUTES)
            .build()
        /** Blocking OkHttp calls and their response bodies are cancelled by a suspended child
         * watcher, not by invokeOnCompletion on an already blocked owner coroutine. */
        private suspend fun defaultExecutor(request: Request, token: String): Response {
            val owner = currentCoroutineContext()[Job]
            val send: (Request) -> Response = { actual ->
                val call = client.newCall(actual)
                val watcher = owner?.let {
                    CoroutineScope(it + Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                }
                try {
                    val response = DriveSyncTrace.raw(actual) { call.execute() }
                    val body = response.body
                    if (body == null || watcher == null) {
                        watcher?.cancel()
                        response
                    } else {
                        val watchedBody = object : ResponseBody() {
                            private val watchedSource = object : ForwardingSource(body.source()) {
                                override fun close() {
                                    try { super.close() } finally { watcher.cancel() }
                                }
                            }.buffer()
                            override fun contentType() = body.contentType()
                            override fun contentLength() = body.contentLength()
                            override fun source() = watchedSource
                        }
                        response.newBuilder().body(watchedBody).build()
                    }
                } catch (error: Throwable) {
                    watcher?.cancel()
                    throw error
                }
            }
            if (request.method != "GET") {
                val id = request.url.encodedPath.substringAfterLast('/')
                DriveEnvironment.currentReadProof(token)?.let { proof ->
                    proof.syncJson.remove(id)
                    proof.syncOriginals.remove(id)
                    proof.backupOriginals.entries.removeIf { entry -> entry.value.fileId == id }
                }
            }
            return DriveEnvironment.execute(request, send)
        }
        private fun creationScope(context: Context): String {
            val account = com.example.data.PersistentPreferenceInventory
                .open(context, "google_drive_prefs")
                .getString("connected_email", null)?.trim()?.lowercase(Locale.ROOT)
                ?.takeIf(String::isNotBlank)
                ?: throw DriveAccessFailure(DriveAccessFailure.Reason.INVALID_METADATA)
            return StableDocumentIdentity.sha256("${DriveEnvironment.appIdentifier}\u0000$account".toByteArray())
        }
        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            return hex(digest.digest())
        }
        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}

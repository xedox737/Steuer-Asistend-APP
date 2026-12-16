package com.example.api

import android.content.Context
import com.example.data.DrivePendingWrites
import com.example.data.OfflineBackupArchiveCrypto
import com.example.data.OfflineBackupArchiveEngine
import com.example.data.OfflineBackupArchiveHeader
import com.example.data.OfflineBackupArchiveInfo
import com.example.data.OfflineBackupKeyEnvelope
import com.example.data.OfflineBackupResourceBudget
import com.example.data.OfflineBackupSnapshot
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DriveBackupArchiveTransportTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val token = "synthetic-token"
    private val folderId = "synthetic-folder"

    private class PreparedArchive(
        val prepared: OfflineBackupArchiveEngine.Prepared,
        val generation: OfflineBackupKeyEnvelope.Generation,
        val archiveId: String,
        val sha256: String,
        val bytes: Long
    )

    private fun preparedArchive(): PreparedArchive {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("google_drive_prefs", Context.MODE_PRIVATE).edit()
            .putString("connected_email", "qa-synthetic@example.invalid").commit()
        val password = "synthetic-password".toCharArray()
        val generation = OfflineBackupKeyEnvelope.create(password)
        val file = File(context.cacheDir, "transport-${UUID.randomUUID()}.immopilot")
        runBlocking {
            FileOutputStream(file).use { output ->
                OfflineBackupArchiveCrypto.encrypt(generation, output) { plain ->
                    plain.write("synthetic encrypted archive bytes".toByteArray(Charsets.UTF_8))
                }
            }
        }
        val header = file.inputStream().use { OfflineBackupArchiveHeader.read(it) }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = file.readBytes().also { digest.update(it) }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val prepared = OfflineBackupArchiveEngine.Prepared(
            file,
            OfflineBackupSnapshot.Summary(mapOf("receipts" to 1L), 1, 0, bytes.size.toLong()),
            OfflineBackupResourceBudget.Estimate(0L, bytes.size.toLong(), 0),
            OfflineBackupArchiveInfo.create()
        )
        return PreparedArchive(prepared, generation, header.dataKey.archiveId, sha, bytes.size.toLong())
    }

    /** Synthetic Drive endpoint. It is injected in place of the real executor; no account is used. */
    private class FakeDrive(
        private val bytes: ByteArray,
        private val sha256: String,
        private val folderId: String
    ) {
        val calls = mutableListOf<String>()
        var generateCount = 0
        private var fileId: String? = null
        private var properties = JSONObject()
        var failMedia = false
        var badRemoteHash = false
        var duplicateMetadata = false
        var duplicateWrongParent = false
        var loseFinalizeResponse = false
        var omitChecksum = false
        var extraBytes = false
        private var duplicateParentOverride: String? = null

        fun executor(request: Request): Response {
            val path = request.url.encodedPath
            return when {
                path.endsWith("/generateIds") -> {
                    generateCount++
                    calls += "generateIds"
                    json(request, 200, JSONObject().put("ids", JSONArray().put("reserved-file-id")).toString())
                }
                request.method == "POST" && path == "/drive/v3/files" -> {
                    calls += "metadata"
                    val body = JSONObject(requireNotNull(request.body).let { sink ->
                        val buffer = okio.Buffer().also { sink.writeTo(it) }
                        buffer.readUtf8()
                    })
                    fileId = body.getString("id")
                    if (duplicateMetadata) {
                        if (duplicateWrongParent) {
                            duplicateParentOverride = "foreign-folder"
                            properties = body.getJSONObject("appProperties")
                        }
                        json(request, 409, JSONObject().put("error", JSONObject().put("code", 409)).toString())
                    } else {
                        properties = body.getJSONObject("appProperties")
                        json(request, 200, JSONObject().put("id", fileId).toString())
                    }
                }
                request.method == "GET" && path == "/drive/v3/files" -> {
                    calls += "list"
                    if (fileId == null) return json(request, 200, "{}")
                    val meta = JSONObject().put("id", fileId).put("name", "ImmoPilot-synthetic.immopilot")
                        .put("mimeType", "application/octet-stream").put("size", bytes.size)
                        .put("parents", JSONArray().put(folderId)).put("appProperties", properties)
                        .put("sha256Checksum", sha256)
                    json(request, 200, JSONObject().put("files", JSONArray().put(meta)).toString())
                }
                request.method == "PATCH" && path.startsWith("/drive/v3/files/") -> {
                    calls += "finalize"
                    val body = JSONObject(requireNotNull(request.body).let { sink ->
                        val buffer = okio.Buffer().also { sink.writeTo(it) }
                        buffer.readUtf8()
                    })
                    properties.put("state", body.getJSONObject("appProperties").getString("state"))
                    if (loseFinalizeResponse) throw IOException("synthetic lost finalization response")
                    json(request, 200, JSONObject().put("id", fileId).toString())
                }
                request.method == "PATCH" && path.startsWith("/upload/drive/v3/files/") -> {
                    calls += "media"
                    val consumed = okio.Buffer().also { requireNotNull(request.body).writeTo(it) }
                    assertEquals(bytes.size.toLong(), request.body?.contentLength())
                    assertEquals(bytes.size.toLong(), consumed.size)
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    digest.update(consumed.readByteArray())
                    assertEquals(sha256, digest.digest().joinToString("") { "%02x".format(it) })
                    if (failMedia) throw IOException("synthetic interrupted upload")
                    json(request, 200, JSONObject().put("id", fileId).toString())
                }
                request.method == "GET" && request.url.queryParameter("alt") == "media" -> {
                    calls += "bytes"
                    val payload = if (extraBytes) bytes + byteArrayOf(7) else bytes
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                        .body(payload.toResponseBody("application/octet-stream".toMediaType())).build()
                }
                request.method == "GET" && path.startsWith("/drive/v3/files/") -> {
                    calls += "verify"
                    val meta = JSONObject()
                        .put("id", fileId)
                        .put("name", "ImmoPilot-synthetic.immopilot")
                        .put("mimeType", "application/octet-stream")
                        .put("size", bytes.size)
                        .put("parents", JSONArray().put(duplicateParentOverride ?: folderId))
                        .put("appProperties", properties)
                        .put("sha256Checksum", if (omitChecksum) "" else if (badRemoteHash) "0".repeat(64) else sha256)
                    json(request, 200, meta.toString())
                }
                else -> throw AssertionError("Unexpected synthetic request: ${request.method} $path")
            }
        }

        fun state(): String = properties.optString("state")
        fun copyStateFrom(other: FakeDrive) { properties = JSONObject(other.properties.toString()) }

        private fun json(request: Request, code: Int, body: String) = Response.Builder()
            .request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private fun transport(fake: FakeDrive) = DriveBackupArchiveTransport(
        context, token, folderId, executor = { request -> fake.executor(request) }
    )

    @Test fun completedArchiveCanBeListedAndDownloadedOnlyWithMatchingBytes() = runBlocking {
        val archive = preparedArchive()
        val bytes = archive.prepared.file.readBytes()
        val fake = FakeDrive(bytes, archive.sha256, folderId)
        val output = File(context.cacheDir, "drive-restore-${UUID.randomUUID()}.immopilot")
        try {
            val transport = transport(fake)
            assertTrue(transport.listCompleted().isEmpty())
            transport.publish(archive.prepared, archive.generation) {}
            val selected = transport.listCompleted().single()
            assertEquals(archive.archiveId, selected.archiveId)
            transport.downloadForRestore(selected, output)
            org.junit.Assert.assertArrayEquals(bytes, output.readBytes())
            output.delete()
            fake.extraBytes = true
            assertTrue(runCatching { transport.downloadForRestore(selected, output) }.isFailure)
            assertTrue(!output.exists())
        } finally {
            output.delete()
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun streamsEncryptedFileWithReservedIdAndVerifiesHashAndSize() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            val published = transport(fake).publish(archive.prepared, archive.generation) {}
            assertEquals(archive.archiveId, published.backupId)
            assertEquals(archive.bytes, published.bytes)
            assertEquals(archive.sha256, published.sha256)
            assertEquals(listOf("generateIds", "metadata", "media", "verify", "finalize", "verify"), fake.calls)
            assertEquals("complete", fake.state())
            assertEquals(1, fake.generateCount)
            val scope = com.example.data.StableDocumentIdentity.sha256(
                "${DriveEnvironment.appIdentifier}\u0000qa-synthetic@example.invalid".toByteArray()
            )
            val key = com.example.data.StableDocumentIdentity.sha256(
                canonicalDriveJson(JSONObject().put("entityType", "backupArchive")
                    .put("archiveId", archive.archiveId)).toByteArray(Charsets.UTF_8)
            )
            assertEquals("reserved-file-id", DrivePendingWrites(context).pendingCreation(scope, key)!!.fileId)
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun unclearMediaResultKeepsReservationAndRetriesSameFileId() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            fake.failMedia = true
            val failed = runCatching { transport(fake).publish(archive.prepared, archive.generation) {} }
            assertTrue(failed.exceptionOrNull() is DriveAccessFailure)
            assertEquals(listOf("generateIds", "metadata", "media"), fake.calls)

            assertEquals("pending", fake.state())
            fake.failMedia = false
            fake.duplicateMetadata = true
            fake.calls.clear()
            val published = transport(fake).publish(archive.prepared, archive.generation) {}
            assertEquals(1, fake.generateCount)
            assertEquals(archive.sha256, published.sha256)
            assertEquals(listOf("metadata", "verify", "media", "verify", "finalize", "verify"), fake.calls)
            assertEquals("complete", fake.state())
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun wrongRemoteHashBlocksWithoutAnyFallback() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            fake.badRemoteHash = true
            val failed = runCatching { transport(fake).publish(archive.prepared, archive.generation) {} }
            val conflict = failed.exceptionOrNull() as? DriveSyncConflict
            assertEquals(DriveSyncCheck.ORIGINAL_CHECKSUM_MISMATCH, conflict?.check)
            assertEquals(archive.bytes, conflict?.expectedBytes)
            assertTrue(!fake.calls.contains("finalize"))
            assertEquals("pending", fake.state())
            assertEquals(1, fake.generateCount)
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun sizeLimitIsCheckedBeforeAnyDriveRequest() {
        val fake = FakeDrive(byteArrayOf(), "0".repeat(64), folderId)
        val transport = transport(fake)
        val tooLarge = 2L * 1024 * 1024 * 1024 + 64L * 1024 * 1024 + 1
        assertTrue(runCatching { transport.preflight(tooLarge) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun generationMismatchIsRejectedBeforeAnyDriveRequest() = runBlocking {
        val archive = preparedArchive()
        val other = OfflineBackupKeyEnvelope.create("other-synthetic-password".toCharArray())
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            val failed = runCatching { transport(fake).publish(archive.prepared, other) {} }
            assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
            assertTrue(fake.calls.isEmpty())
        } finally {
            other.close()
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun preflightZeroMeansUnknownSizeAndIsAllowed() {
        val fake = FakeDrive(byteArrayOf(), "0".repeat(64), folderId)
        transport(fake).preflight(0L)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun duplicateWithForeignParentIsRejectedBeforeMediaUpload() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            fake.duplicateMetadata = true
            fake.duplicateWrongParent = true
            val failed = runCatching { transport(fake).publish(archive.prepared, archive.generation) {} }
            assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
            assertTrue(!fake.calls.contains("media"))
            assertTrue(!fake.calls.contains("finalize"))
            assertEquals("pending", fake.state())
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun missingChecksumDownloadsExactlyTheExpectedBytes() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            fake.omitChecksum = true
            val published = transport(fake).publish(archive.prepared, archive.generation) {}
            assertEquals(archive.sha256, published.sha256)
            assertEquals(1, fake.calls.count { it == "bytes" })
            assertEquals("complete", fake.state())
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun oversizedDownloadIsRejectedWithoutFinishing() = runBlocking {
        val archive = preparedArchive()
        try {
            val fake = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            fake.omitChecksum = true
            fake.extraBytes = true
            val failed = runCatching { transport(fake).publish(archive.prepared, archive.generation) {} }
            assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
            assertTrue(!fake.calls.contains("finalize"))
            assertEquals("pending", fake.state())
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }

    @Test fun completeAfterLostFinalizationIsRecognisedNeverOverwritten() = runBlocking {
        val archive = preparedArchive()
        try {
            val first = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            first.loseFinalizeResponse = true
            val failed = runCatching { transport(first).publish(archive.prepared, archive.generation) {} }
            assertTrue(failed.exceptionOrNull() is DriveAccessFailure)
            assertEquals("complete", first.state())

            val retry = FakeDrive(File(archive.prepared.file.path).readBytes(), archive.sha256, folderId)
            retry.copyStateFrom(first)
            retry.duplicateMetadata = true
            retry.calls.clear()
            val published = transport(retry).publish(archive.prepared, archive.generation) {}
            assertEquals(archive.sha256, published.sha256)
            assertEquals(0, retry.generateCount)
            assertTrue(!retry.calls.contains("media"))
            assertTrue(!retry.calls.contains("finalize"))
        } finally {
            archive.generation.close()
            archive.prepared.close()
        }
    }
}

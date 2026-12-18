package com.example.ui

import android.content.Context
import com.example.data.*
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class BackupIssue(val name: String, val date: String, val property: String, val reason: String, val detail: String)
internal data class BackupInventory(val receipts: Int, val documents: Int, val transactions: Long,
    val bytes: Long?, val issues: List<BackupIssue>, val originals: Int? = null)

/** Read-only hints for the dashboard. Only the full snapshot decides if an archive can be published. */
internal suspend fun readBackupInventory(context: Context, db: AppDatabase, deep: Boolean) = withContext(Dispatchers.IO) {
    val rows = db.receiptDao().getAllReceiptsList()
    val docs = db.managedDocumentDao().getAll()
    val properties = db.propertyDao().getAllProperties()
    val names = properties.associate { it.propertyId to it.name }
    val transactions = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM bank_transactions").use {
        check(it.moveToFirst()); it.getLong(0)
    }
    val available = runCatching { OfflineBackupFileInventory(context).available() }.getOrNull()
    val bytes = runCatching {
        val originals = requireNotNull(available).sumOf { it.source.length() }
        val path = db.openHelper.readableDatabase.path.orEmpty()
        originals + listOf("", "-wal", "-shm").sumOf { File(path + it).length() }
    }.getOrNull()
    val resolver = OfflineBackupResolver(context)
    val issues = linkedMapOf<String, BackupIssue>()
    val seen = mutableSetOf<String>()
    suspend fun inspect(path: String, name: String, date: String, property: String, owner: String,
        hash: String = "", size: Long = 0) {
        val file = runCatching { LocalOriginalPath.resolve(context, path) }.getOrNull()
        val key = file?.path ?: path.ifBlank { owner }
        if (!seen.add(key) && hash.isBlank() && size == 0L) return
        val reason = when {
            path.isBlank() -> "Original ist nicht lokal gespeichert."
            file == null && !path.startsWith("content:") -> "Lokale Zuordnung fehlt."
            file != null && (!file.isFile || !file.canRead()) -> "Original fehlt oder ist nicht lesbar."
            file != null && (file.length() == 0L || size > 0 && file.length() != size) -> "Dateigröße stimmt nicht."
            deep -> try {
                val proof = resolver.observe(path, name)
                if (hash.isNotBlank() && !hash.equals(proof.sha256, true)) "Dateiinhalt wurde verändert." else null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { "Original nicht lesbar." }
            else -> null
        }
        if (reason != null) issues[key] = BackupIssue(name.ifBlank { "Originaldatei" }, date,
            names[property].orEmpty(), reason, "$owner · $path")
    }
    val linked = docs.groupBy { it.receiptInternalId }
    val receipts = rows.groupBy { it.internalId }
    for (doc in docs) {
        val row = receipts[doc.receiptInternalId]?.singleOrNull()
        if (doc.localUri.isBlank() && doc.driveFileId.isNullOrBlank() && doc.sha256.isBlank() && doc.fileSizeBytes == 0L) continue
        inspect(doc.localUri, row?.aussteller ?: doc.title.ifBlank { doc.originalFilename },
            row?.datum ?: doc.documentDate, doc.propertyId, doc.documentId, doc.sha256, doc.fileSizeBytes)
    }
    for (row in rows) {
        val paths = runCatching { ReceiptOriginalChain.paths(row.imageUrl) }.getOrElse { listOf(row.imageUrl) }
        if (paths.isEmpty() && !row.driveFileId.isNullOrBlank() && linked[row.internalId].isNullOrEmpty())
            inspect("", row.aussteller, row.datum, row.propertyId, row.internalId)
        for (path in paths) inspect(path, row.aussteller, row.datum, row.propertyId, row.internalId)
    }
    for (property in properties) if (property.bildPfad.isNotBlank())
        inspect(property.bildPfad, "Objektbild", "", property.propertyId, property.propertyId)
    BackupInventory(rows.size, docs.count { it.receiptInternalId.isNullOrBlank() }, transactions, bytes, issues.values.toList(), available?.count { it.kind == OfflineBackupFileInventory.Kind.ORIGINAL })
}

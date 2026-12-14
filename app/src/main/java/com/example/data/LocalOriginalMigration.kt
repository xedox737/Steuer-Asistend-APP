package com.example.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Copies still-readable legacy originals into persistent app storage before changing a reference. */
internal class LocalOriginalMigration(private val context: Context, private val database: AppDatabase) {
    data class Report(val migrated: Int, val unresolved: List<String>)
    private data class Reference(val table: String, val column: String, val rowId: Long,
        val raw: String, val sha256: String?, val size: Long?, val ownerId: String, val filename: String)
    private val resolver = OfflineBackupResolver(context)
    private val privateRoot = context.filesDir.canonicalFile
    private val destination = File(privateRoot, "managed_documents")

    suspend fun run(): Report = withContext(Dispatchers.IO) {
        LocalOriginalPath.initialize(context)
        val references = database.withTransaction { collectReferences() }
        // Managed documents are collected first. Never rebind another row to an
        // original that just failed verification, or copy a shared URI twice.
        val imported = mutableMapOf<String, String>()
        val failed = mutableSetOf<String>()
        var migrated = 0
        val unresolved = mutableListOf<String>()
        for (reference in references) {
            currentCoroutineContext().ensureActive()
            val paths = try { if (reference.column == "localUri" ||
                reference.table == "property_metadata" && reference.column == "bildPfad") listOf(reference.raw)
                else ReceiptOriginalChain.paths(reference.raw) }
            catch (_: Exception) { unresolved += label(reference) + ": Dateiverweis ist ungültig."; continue }
            if (paths.isEmpty() || paths.all(::isPersistentPrivateFile) && portableValue(reference.raw)) continue
            val copies = mutableListOf<File>()
            var updateAttempted = false
            try {
                OfflineBackupCoordinator.shared.beginWrite().use {
                    val replacements = paths.map { path ->
                        if (reference.table != "managed_documents") {
                            check(path !in failed) { "Das zugehörige Dokument konnte nicht geprüft werden." }
                            imported[path]?.let { return@map it }
                        }
                        if (isPersistentPrivateFile(path)) LocalOriginalPath.store(context,
                            LocalOriginalPath.resolve(context, path)) else {
                            val linked = linkedReceiptOriginal(path, reference)
                            if (linked != null && isPersistentPrivateFile(linked.first)) {
                                val verified = resolver.observe(linked.first, label(reference))
                                check(verified.sha256.equals(linked.second, true) &&
                                    (linked.third == null || verified.bytes == linked.third)) {
                                    "Das zugeordnete lokale Original stimmt nicht mit seinem Inhaltsnachweis überein."
                                }
                                linked.first
                            } else {
                                val copied = copyOriginal(path, reference, linked)
                                copies += copied
                                LocalOriginalPath.store(context, copied)
                            }
                        }
                    }
                    val newValue = if (paths.size == 1) replacements.single()
                        else ReceiptOriginalChain.encodePaths(replacements)
                    val copiedHash = if (reference.table == "managed_documents") {
                        val observed = resolver.observe(replacements.single(), label(reference))
                        check(reference.sha256 == null || reference.sha256.equals(observed.sha256, true)) {
                            "Die lokale Originaldatei stimmt nicht mit ihrem Inhaltsnachweis überein."
                        }
                        check(reference.size == null || reference.size == observed.bytes) {
                            "Die lokale Originaldatei hat eine andere Größe als der gespeicherte Nachweis."
                        }
                        observed.sha256
                    } else null
                    updateAttempted = true
                    val changed = database.withTransaction { replaceIfCurrent(reference, newValue, copiedHash) }
                    if (changed) {
                        migrated++
                        if (reference.table == "managed_documents") imported[reference.raw] = newValue
                    } else {
                        if (reference.table == "managed_documents") failed += reference.raw
                        copies.forEach(File::delete)
                        unresolved += label(reference) + ": Zuordnung wurde während der Übernahme geändert. Erneut prüfen."
                    }
                }
            } catch (error: CancellationException) {
                if (!updateAttempted) copies.forEach(File::delete)
                throw error
            } catch (error: Exception) {
                if (reference.table == "managed_documents") failed += reference.raw
                // A failed copy never authorizes replacing the old reference or deleting its source.
                // After a transaction attempt, preserve the new copies: commit may have succeeded
                // even if its acknowledgement failed, and a live row may already reference them.
                if (!updateAttempted) copies.forEach(File::delete)
                unresolved += label(reference) + ": " + (error.message ?: "Original konnte nicht übernommen werden.")
            }
        }
        unresolved += missingRemoteOriginals()
        Report(migrated, unresolved)
    }

    private fun missingRemoteOriginals(): List<String> {
        val db = database.openHelper.readableDatabase
        val missing = mutableListOf<String>()
        db.query("""SELECT documentId, originalFilename FROM managed_documents
                    WHERE COALESCE(localUri,'')='' AND COALESCE(driveFileId,'')<>'' ORDER BY documentId""").use { cursor ->
            while (cursor.moveToNext()) missing += "Dokument ${cursor.getString(0)} " +
                "(${cursor.getString(1).orEmpty().take(100).ifBlank { "Dateiname fehlt" }}): " +
                "Original liegt nur in Drive. Bitte lokal wiederherstellen."
        }
        db.query("""SELECT id, COALESCE(NULLIF(displayId,''), NULLIF(internalId,''), ''), COALESCE(storedFilename,'') FROM receipts
                    WHERE COALESCE(imageUrl,'')='' AND COALESCE(driveFileId,'')<>'' ORDER BY id""").use { cursor ->
            while (cursor.moveToNext()) missing += "Beleg ${cursor.getString(1).ifBlank { cursor.getLong(0).toString() }} " +
                "(${cursor.getString(2).take(100).ifBlank { "Dateiname fehlt" }}): " +
                "Original liegt nur in Drive. Bitte lokal wiederherstellen."
        }
        return missing
    }

    private fun collectReferences(): List<Reference> {
        val db = database.openHelper.writableDatabase
        val tables = db.query("SELECT name FROM sqlite_master WHERE type='table'").use { cursor -> buildSet {
            while (cursor.moveToNext()) add(cursor.getString(0))
        } }
        val result = mutableListOf<Reference>()
        for ((table, column) in listOf("managed_documents" to "localUri", "receipts" to "imageUrl",
            "receipt_entities" to "pdfPath", "belege" to "bildPfad", "property_metadata" to "bildPfad")) {
            if (table !in tables) continue
            val columns = db.query("PRAGMA table_info(`$table`)").use { cursor -> buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            } }
            if (column !in columns) continue
            val extra = when (table) {
                "managed_documents" -> ", documentId, originalFilename, sha256, fileSizeBytes"
                "receipts" -> ", internalId, displayId"
                else -> ""
            }
            db.query("SELECT rowid, `$column`$extra FROM `$table` WHERE `$column` IS NOT NULL AND `$column` <> ''").use { cursor ->
                while (cursor.moveToNext()) {
                    val raw = cursor.getString(1)
                    val hash = if (table == "managed_documents") cursor.getString(4)?.takeIf(String::isNotBlank) else null
                    val size = if (table == "managed_documents" && !cursor.isNull(5)) cursor.getLong(5).takeIf { it > 0 } else null
                    val ownerId = when (table) {
                        "managed_documents" -> cursor.getString(2)
                        "receipts" -> cursor.getString(3)?.takeIf(String::isNotBlank)
                            ?: cursor.getString(2)?.takeIf(String::isNotBlank)
                            ?: cursor.getLong(0).toString()
                        else -> cursor.getLong(0).toString()
                    }
                    val filename = if (table == "managed_documents") cursor.getString(3).orEmpty()
                        else Uri.parse(raw).lastPathSegment.orEmpty()
                    result += Reference(table, column, cursor.getLong(0), raw, hash, size, ownerId, filename)
                }
            }
        }
        return result
    }

    private suspend fun copyOriginal(path: String, reference: Reference,
        linked: Triple<String, String, Long?>? = linkedReceiptOriginal(path, reference)): File {
        check(destination.isDirectory || destination.mkdirs()) { "Der lokale Originalspeicher ist nicht verfügbar." }
        val staging = File(destination, "legacy-import-${UUID.randomUUID()}.tmp")
        val source = linked?.first ?: path
        val local = runCatching { LocalOriginalPath.resolve(context, source) }.getOrNull()
        if (local != null) {
            val root = local.canonicalFile.relativeToOrNull(privateRoot)?.invariantSeparatorsPath?.substringBefore('/')
            check(root !in setOf("backups", "offline-backup-staging", "exports", "reports")) {
                "Sicherungen und Exporte sind keine Originaldateien."
            }
        }
        val name = reference.filename.ifBlank { Uri.parse(source).lastPathSegment.orEmpty() }
        val extension = name.substringAfterLast('.', "bin").lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
        val final = File(destination, "${UUID.randomUUID()}.$extension")
        try {
            val actualHash = resolver.copy(source, staging, label(reference), linked?.second ?: reference.sha256,
                linked?.third ?: reference.size, emptyList())
            check(!final.exists() && staging.renameTo(final)) { "Die lokale Originalkopie konnte nicht veröffentlicht werden." }
            val verified = resolver.observe(final.absolutePath, label(reference))
            check(verified.sha256 == actualHash && verified.bytes == final.length()) {
                "Die lokale Originalkopie konnte nicht geprüft werden."
            }
            return final
        } catch (error: Exception) {
            final.delete()
            throw error
        } finally { staging.delete() }
    }

    /** A legacy Drive receipt may store only the remote filename while its linked document
     * already contains a verified local original. Never guess when the join is ambiguous. */
    private fun linkedReceiptOriginal(path: String, reference: Reference): Triple<String, String, Long?>? {
        if (reference.table != "receipts" || '/' in path || '\\' in path || Uri.parse(path).scheme != null) return null
        return database.openHelper.writableDatabase.query(
            """SELECT d.localUri, d.sha256, d.fileSizeBytes FROM receipts r JOIN managed_documents d
                 ON d.receiptInternalId=r.internalId AND d.driveFileId=r.driveFileId
                AND d.propertyId=r.propertyId
                WHERE r.rowid=? AND r.imageUrl=? AND r.internalId<>'' AND r.driveFileId<>''
                  AND r.imageUrl IN (d.storedFilename,d.originalFilename)
                  AND d.localUri<>'' AND length(d.sha256)=64 LIMIT 2""",
            arrayOf(reference.rowId, path)
        ).use { cursor ->
            if (cursor.count != 1 || !cursor.moveToFirst()) null else Triple(cursor.getString(0), cursor.getString(1),
                cursor.getLong(2).takeIf { it > 0 })
        }
    }

    private fun replaceIfCurrent(reference: Reference, replacement: String, copiedHash: String?): Boolean {
        val db = database.openHelper.writableDatabase
        val document = reference.table == "managed_documents"
        val sql = if (document) {
            "UPDATE `managed_documents` SET localUri=?, sha256=CASE WHEN sha256='' THEN ? ELSE sha256 END, " +
                "fileSizeBytes=CASE WHEN fileSizeBytes=0 THEN ? ELSE fileSizeBytes END " +
                "WHERE rowid=? AND localUri=? AND COALESCE(sha256,'')=? AND fileSizeBytes=?"
        } else "UPDATE `${reference.table}` SET `${reference.column}`=? WHERE rowid=? AND `${reference.column}`=?"
        val statement = db.compileStatement(sql)
        statement.bindString(1, replacement)
        if (document) {
            val file = LocalOriginalPath.resolve(context, replacement)
            val hash = reference.sha256 ?: requireNotNull(copiedHash)
            statement.bindString(2, hash)
            statement.bindLong(3, file.length())
            statement.bindLong(4, reference.rowId)
            statement.bindString(5, reference.raw)
            statement.bindString(6, reference.sha256.orEmpty())
            statement.bindLong(7, reference.size ?: 0L)
        } else {
            statement.bindLong(2, reference.rowId)
            statement.bindString(3, reference.raw)
        }
        return statement.executeUpdateDelete() == 1
    }

    private fun isPersistentPrivateFile(path: String): Boolean = runCatching {
        val uri = Uri.parse(path)
        val file = if (LocalOriginalPath.isPortable(path)) LocalOriginalPath.resolve(context, path).canonicalFile else when (uri.scheme) {
            null -> File(path)
            "file" -> {
                require(uri.authority.isNullOrEmpty() && uri.query == null && uri.fragment == null)
                File(requireNotNull(uri.path))
            }
            else -> return false
        }.canonicalFile
        if (file.path != privateRoot.path && !file.path.startsWith(privateRoot.path + File.separator)) return false
        // A readable private legacy file outside the portable roots still needs copying.
        file.isFile && file.canRead() && LocalOriginalPath.isPortable(LocalOriginalPath.store(context, file))
    }.getOrDefault(false)

    private fun portableValue(raw: String): Boolean = runCatching {
        if (raw.trimStart().startsWith("[")) {
            val array = org.json.JSONArray(raw)
            array.length() > 0 && (0 until array.length()).all { LocalOriginalPath.isPortable(array.getString(it)) }
        } else raw.split(',').all(LocalOriginalPath::isPortable)
    }.getOrDefault(false)

    private fun label(reference: Reference) =
        "${if (reference.table == "receipts") "Beleg" else reference.table} ${reference.ownerId} " +
            "(${reference.filename.take(100).replace(Regex("[\\p{Cntrl}]"), " ").ifBlank { "Dateiname fehlt" }})"
}

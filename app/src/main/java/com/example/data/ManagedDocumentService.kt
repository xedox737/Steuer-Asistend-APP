package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.api.ManagedDocumentAiResult
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

sealed class ManagedDocumentImportResult {
    data class Imported(val document: ManagedDocument) : ManagedDocumentImportResult()
    data class ExactDuplicate(val existing: ManagedDocument) : ManagedDocumentImportResult()
    data class PossibleDuplicate(val candidate: ManagedDocument, val existing: ManagedDocument) : ManagedDocumentImportResult()
    data class Error(val message: String) : ManagedDocumentImportResult()
}

class ManagedDocumentService(
    private val context: Context,
    private val repository: ReceiptRepository,
    private val ocrService: DocumentOcrService = DocumentOcrService()
) {
    init { LocalOriginalPath.initialize(context) }
    /** [scanName] ist der Dateiname eines Scans; der Scanner selbst vergibt nur interne Namen. */
    suspend fun prepareImport(uri: Uri, property: PropertyMetadata, unitId: String? = null, scanName: String? = null): ManagedDocumentImportResult {
        return try {
        val resolver = context.contentResolver
        val originalName = scanName ?: resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }.orEmpty().ifBlank { "Dokument" }
        val mime = resolver.getType(uri).orEmpty().ifBlank { mimeFromName(originalName) }
        if (!isSupported(mime, originalName)) return ManagedDocumentImportResult.Error("Dieses Dateiformat wird nicht unterstützt.")
        val staged = stageOriginal(uri)
            ?: return ManagedDocumentImportResult.Error("Die ausgewählte Datei konnte nicht gelesen werden.")
        try {
        if (staged.length() == 0L) return ManagedDocumentImportResult.Error("Die ausgewählte Datei ist leer.")
        val now = Instant.now().toString()
        val id = UUID.randomUUID().toString()
        val extension = originalName.substringAfterLast('.', "bin").lowercase()
        val localDir = File(context.filesDir, "managed_documents").apply { mkdirs() }
        val candidate = ManagedDocument(
            documentId = id,
            propertyId = property.propertyId,
            unitId = unitId,
            documentDate = LocalDate.now().toString(),
            title = originalName.substringBeforeLast('.'),
            originalFilename = originalName,
            storedFilename = DocumentFilenameGenerator.document(ManagedDocumentType.SONSTIGES, LocalDate.now().toString(), originalName.substringBeforeLast('.'), extension, id),
            mimeType = mime,
            localUri = LocalOriginalPath.store(context, File(localDir, "$id.$extension")),
            sha256 = digest(staged),
            fileSizeBytes = staged.length(),
            createdAt = now,
            updatedAt = now,
            source = (if (scanName == null) DocumentSource.DATEIIMPORT else DocumentSource.SCANNER).name
        )
        val known = repository.getAllManagedDocuments()
        // Ein Dokument im Papierkorb zählt nur als dasselbe Original, nicht als ähnliches.
        val duplicate = DocumentDuplicatePolicy.detect(candidate, known).takeIf { it.kind == DocumentDuplicateKind.EXACT }
            ?: DocumentDuplicatePolicy.detect(candidate, known.filterNot(DocumentTrash::isDeleted))
        when (duplicate.kind) {
            DocumentDuplicateKind.EXACT -> ManagedDocumentImportResult.ExactDuplicate(repository.getManagedDocument(requireNotNull(duplicate.existingDocumentId))!!)
            DocumentDuplicateKind.POSSIBLE -> ManagedDocumentImportResult.PossibleDuplicate(candidate, repository.getManagedDocument(requireNotNull(duplicate.existingDocumentId))!!)
            DocumentDuplicateKind.NONE -> persistPrepared(candidate, staged)
        }
        } finally { staged.delete() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ManagedDocumentImportResult.Error(e.message ?: "Dokumentimport fehlgeschlagen.")
        }
    }

    suspend fun persistPossibleDuplicate(candidate: ManagedDocument, uri: Uri): ManagedDocumentImportResult {
        return try {
            val staged = stageOriginal(uri)
                ?: return ManagedDocumentImportResult.Error("Die ausgewählte Datei konnte nicht erneut gelesen werden.")
            try {
            if (staged.length() != candidate.fileSizeBytes || digest(staged) != candidate.sha256) {
                return ManagedDocumentImportResult.Error("Die ausgewählte Datei hat sich seit der Prüfung verändert. Bitte erneut importieren.")
            }
            val id = UUID.randomUUID().toString()
            val extension = candidate.localUri.substringAfterLast('.', "bin")
            persistPrepared(candidate.copy(documentId = id, localUri = LocalOriginalPath.store(context,
                File(context.filesDir, "managed_documents/$id.$extension"))), staged)
            } finally { staged.delete() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ManagedDocumentImportResult.Error(e.message ?: "Dokumentimport fehlgeschlagen.")
        }
    }

    fun hasOriginal(document: ManagedDocument): Boolean = document.localUri.isNotBlank() &&
        runCatching { LocalOriginalPath.resolve(context, document.localUri).isFile }.getOrDefault(false)

    /** Null, wenn es das Dokument nicht mehr gibt oder der vorhandene Text der bessere ist. */
    suspend fun runOcr(documentId: String): ManagedDocument? {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val document = repository.getManagedDocument(documentId) ?: return null
            check(document.localUri.isNotBlank()) { "Das Original fehlt lokal. Bitte zuerst wiederherstellen." }
            repository.updateManagedDocumentProcessing(document, ocrStatus = DocumentProcessingStatus.LAEUFT.name) ?: return null
            val result = ocrService.extract(LocalOriginalPath.resolve(context, document.localUri), document.mimeType)
            // Ein früher gelesener Text bleibt, wenn es diesmal nicht klappt.
            if (result.status != DocumentProcessingStatus.ERFOLGREICH && document.ocrText.isNotBlank()) {
                repository.updateManagedDocumentProcessing(document, ocrStatus = DocumentProcessingStatus.ERFOLGREICH.name)
                return null
            }
            return repository.updateManagedDocumentProcessing(document, ocrStatus = result.status.name, ocrText = result.text)
        }
    }

    suspend fun analyze(documentId: String, property: PropertyMetadata, units: List<com.example.ui.WohneinheitStatus>): ManagedDocumentAiResult? {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val document = repository.getManagedDocument(documentId) ?: return null
            if (property.propertyId != document.propertyId) return null
            val withText = when {
                document.ocrStatus != DocumentProcessingStatus.ERFOLGREICH.name -> runOcr(documentId) ?: document.takeIf { it.ocrText.isNotBlank() } ?: return null
                DocumentPageText.isOutdated(document) && hasOriginal(document) -> runOcr(documentId) ?: document
                else -> document
            }
            repository.updateManagedDocumentProcessing(withText, aiStatus = DocumentProcessingStatus.LAEUFT.name) ?: return null
            val contextText = buildString {
                append("Property ${property.propertyId}: ${property.name}, ${property.adresse}\n")
                units.forEach { append("Unit ${it.unitId}: ${it.name}, ${it.label}\n") }
            }
            return try {
                val result = com.example.ui.KiAnschluss.lesen(context).readDocument(withText.ocrText, contextText)
                    ?.let { com.example.api.ManagedDocumentAiTask.check(it, withText.ocrText, java.time.LocalDate.now(), com.example.app.dokumente.Dokumentart.von(withText)) }
                    ?.let { checked -> checked.copy(suggestedUnitId = com.example.api.ManagedDocumentAiTask.unit(checked.suggestedUnitId, withText.ocrText,
                        units.map { com.example.api.ManagedDocumentAiTask.Unit(it.unitId, listOf(it.name, it.label), it.mieter) })) }
                val updated = repository.updateManagedDocumentProcessing(
                    withText,
                    aiStatus = if (result == null) DocumentProcessingStatus.FEHLGESCHLAGEN.name else DocumentProcessingStatus.ERFOLGREICH.name,
                    confidence = result?.confidence,
                    fieldsJson = result?.toPendingJson()
                )
                result.takeIf { updated != null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                repository.updateManagedDocumentProcessing(withText, aiStatus = DocumentProcessingStatus.FEHLGESCHLAGEN.name)
                null
            }
        }
    }

    suspend fun confirmReview(document: ManagedDocument, type: ManagedDocumentType, date: String, unitId: String?, fieldsJson: String): ManagedDocument {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val extension = document.storedFilename.substringAfterLast('.', document.originalFilename.substringAfterLast('.', "bin"))
            val targetFilename = DocumentFilenameGenerator.document(type, date, document.title, extension, document.documentId)
            val targetRelevantFieldsChanged = document.documentType != type.name || document.documentDate != date ||
                document.unitId != unitId || document.storedFilename != targetFilename
            val preservedDescription = runCatching {
                JSONObject(document.extractedFieldsJson.ifBlank { "{}" }).optString("_displayDescription")
            }.getOrDefault("")
            val mergedFieldsJson = runCatching { JSONObject(fieldsJson.ifBlank { "{}" }) }
                .getOrDefault(JSONObject())
                .apply {
                    if (preservedDescription.isNotBlank()) put("_displayDescription", preservedDescription)
                }
                .toString()
            val updated = document.copy(
                documentType = type.name,
                documentCategory = DocumentDrivePathResolver.route(document.propertyId, "", "", type, date, unitId).segments.drop(1).joinToString("/"),
                documentDate = date,
                unitId = unitId,
                storedFilename = targetFilename,
                extractedFieldsJson = mergedFieldsJson,
                reviewStatus = DocumentReviewStatus.GEPRUEFT.name,
                migrationStatus = ManagedDocumentDriveReorganization.statusAfterConfirmedChange(
                    !document.driveFileId.isNullOrBlank(), targetRelevantFieldsChanged, document.migrationStatus
                ),
                updatedAt = Instant.now().toString()
            )
            return repository.updateManagedDocumentReview(document, updated)
                ?: throw IllegalStateException("Das Dokument ist nicht mehr verfügbar oder wurde neu zugeordnet.")
        }
    }

    private suspend fun persistPrepared(candidate: ManagedDocument, staged: File): ManagedDocumentImportResult {
        OfflineBackupCoordinator.shared.beginWrite().use {
            val file = LocalOriginalPath.resolve(context, candidate.localUri)
            check(!file.exists()) { "Die Originaldatei existiert bereits." }
            check(staged.renameTo(file)) { "Die Originaldatei konnte nicht dauerhaft gespeichert werden." }
            val verified = file.length() == candidate.fileSizeBytes && digest(file) == candidate.sha256
            if (!verified) file.delete()
            check(verified) {
                "Die gespeicherte Originaldatei ist beschädigt."
            }
            repository.upsertManagedDocument(candidate)
            return ManagedDocumentImportResult.Imported(candidate)
        }
    }

    private fun stageOriginal(uri: Uri): File? {
        val directory = File(context.filesDir, "managed_documents")
        check(directory.isDirectory || directory.mkdirs()) { "Der lokale Dokumentenspeicher ist nicht verfügbar." }
        val staged = File.createTempFile("document-import-", ".tmp", directory)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: run { staged.delete(); return null }
            input.use { source -> staged.outputStream().use { target ->
                source.copyTo(target)
                target.fd.sync()
            } }
            return staged
        } catch (failure: Exception) {
            staged.delete()
            throw failure
        }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isSupported(mime: String, name: String): Boolean = mime.startsWith("image/") || mime == "application/pdf" || mime.startsWith("text/") || name.substringAfterLast('.', "").lowercase() in setOf("pdf", "jpg", "jpeg", "png", "webp", "txt")
    private fun mimeFromName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"; "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "txt" -> "text/plain"; else -> "application/octet-stream"
    }

    private fun ManagedDocumentAiResult.toPendingJson(): String = JSONObject().apply {
        put("documentType", documentType); put("confidence", confidence)
        put("suggestedPropertyId", suggestedPropertyId); put("suggestedUnitId", suggestedUnitId)
        put("documentDate", documentDate); put("targetArea", targetArea)
        put("fields", JSONArray().apply { fields.forEach { field -> put(JSONObject().apply {
            put("key", field.key); put("label", field.label); put("value", field.value)
            put("confidence", field.confidence); put("sourcePage", field.sourcePage)
            put("decision", DocumentFieldDecision.AUSSTEHEND.name)
        }) } })
    }.toString()
}

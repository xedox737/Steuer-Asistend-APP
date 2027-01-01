package com.example.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.util.DatevOriginalAttachmentPolicy
import com.example.util.csvField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A user-readable copy of the selected originals. Never changes accounting or backup state. */
internal class UserDocumentExport(private val context: Context, private val database: AppDatabase) {
    private data class Inventory(val receipts: List<Receipt>, val documents: List<ManagedDocument>, val properties: List<PropertyMetadata>)

    suspend fun write(target: Uri, selected: Set<Int>?, includeDocuments: Boolean): Int = withContext(Dispatchers.IO) {
        val capture = OfflineBackupCoordinator.shared.beginCapture()
        val inventory = database.withTransaction {
            Inventory(database.receiptDao().getAllReceiptsList(), database.managedDocumentDao().getAll(), database.propertyDao().getAllProperties())
        }
        val staging = File(context.filesDir, "offline-backup-staging")
        require(staging.isDirectory || staging.mkdirs()) { "Export-Arbeitsbereich nicht verfügbar." }
        val export = File.createTempFile("original-export-", ".tmp", staging)
        try {
            val receipts = inventory.receipts.filter { selected == null || it.id in selected }
            require(selected == null || receipts.size == selected.size) { "Die Belegauswahl wurde zwischenzeitlich geändert." }
            val duplicates = inventory.receipts.groupingBy { it.internalId }.eachCount()
            val propertyNames = inventory.properties.associate { it.propertyId to segment(it.name.ifBlank { it.adresse }, "Immobilie") }
            val names = propertyNames.values.groupingBy { it.lowercase(Locale.ROOT) }.eachCount()
            fun folder(id: String): String {
                val name = propertyNames[id] ?: return "Immobilie-" + segment(id, "unbekannt")
                return if (names[name.lowercase(Locale.ROOT)] == 1) name else name + "-" + segment(id, "unbekannt")
            }
            val entries = mutableSetOf<String>()
            val csv = StringBuilder("Beleg-ID;Immobilie;Datum;Wohneinheit;Aussteller;Kategorie;Betrag;Dateipfad\r\n")
            ZipOutputStream(FileOutputStream(export).buffered()).use { zip ->
                suspend fun copy(path: String, file: File, hash: String, expectedSize: Long) {
                    require(entries.add(path.lowercase(Locale.ROOT))) { "Mehrdeutiger Exportpfad: $path" }
                    zip.putNextEntry(ZipEntry(path))
                    val actual = file.inputStream().use { digestCopy(it, zip) }
                    require(actual.first > 0 && (expectedSize <= 0 || actual.first == expectedSize) &&
                        (hash.isBlank() || hash.equals(actual.second, true))) { "Das Original von $path hat sich verändert." }
                    zip.closeEntry()
                }
                val documents = inventory.documents.groupBy { it.receiptInternalId }
                val exportedDocumentIds = mutableSetOf<String>()
                for (receipt in receipts.sortedBy { it.id }) {
                    val id = receipt.getEffectiveDisplayId()
                    require(receipt.internalId.isBlank() || duplicates[receipt.internalId] == 1) { "Mehrdeutige Beleg-ID: $id. Bitte die Originalzuordnung prüfen." }
                    val originals = DatevOriginalAttachmentPolicy.resolveAll(
                        if (receipt.internalId.isBlank()) receipt.copy(internalId = "local-row-${receipt.id}") else receipt,
                        if (receipt.internalId.isBlank()) emptyList() else documents[receipt.internalId].orEmpty())
                    require(originals.isNotEmpty()) { "Beleg $id: Original fehlt oder ist nicht eindeutig lesbar. Bitte die Datei lokal bereitstellen." }
                    for ((index, original) in originals.withIndex()) {
                        val ext = original.originalFilename.substringAfterLast('.', "")
                            .takeIf { it.equals(original.extension, true) || (original.extension == "jpg" && it.equals("jpeg", true)) }
                            ?: original.extension
                        val path = folder(receipt.propertyId) + "/" + receiptPath(receipt, index, originals.size, ext)
                        copy(path, original.file, original.sha256, original.file.length())
                        exportedDocumentIds += original.attachmentId
                        val values = listOf(id, folder(receipt.propertyId), receipt.datum, receipt.wohneinheit, receipt.aussteller,
                            receipt.unterkategorie.ifBlank { receipt.hauptkategorie }, receipt.bruttobetrag.toString(), path)
                        csv.append(values.joinToString(";") { value ->
                            csvField(if (value.trimStart().firstOrNull() in setOf('=', '+', '-', '@')) "'$value" else value)
                        }).append("\r\n")
                    }
                }
                if (includeDocuments) {
                    for (doc in inventory.documents.filter { it.documentId !in exportedDocumentIds && !DocumentTrash.isDeleted(it) }) {
                        require(doc.localUri.isNotBlank()) { "Dokument ${doc.documentId}: Original ${doc.originalFilename} fehlt lokal." }
                        val file = LocalOriginalPath.resolve(context, doc.localUri)
                        require(file.isFile && file.canRead()) { "Dokument ${doc.documentId}: Original ${doc.originalFilename} fehlt lokal." }
                        val name = segment(doc.originalFilename.substringBeforeLast('.', doc.originalFilename), "Dokument")
                        val extension = doc.originalFilename.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,12}")) }
                        val filename = name + "_" + segment(doc.documentId, "ID-fehlt") + extension?.let { ".$it" }.orEmpty()
                        val path = folder(doc.propertyId) + "/Dokumente/" + documentFolder(doc) + "/" + filename
                        copy(path, file, doc.sha256, doc.fileSizeBytes)
                    }
                }
                require(entries.isNotEmpty()) { "Keine Originaldateien für diesen Export ausgewählt." }
                zip.putNextEntry(ZipEntry("Beleguebersicht.csv"))
                zip.write(csv.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            OfflineBackupCoordinator.shared.completeCapture(capture)
            publish(target, export)
            entries.size
        } finally { export.delete() }
    }

    suspend fun writePdf(target: Uri, id: Int, expectedId: String) = withContext(Dispatchers.IO) {
        val capture = OfflineBackupCoordinator.shared.beginCapture()
        val (receipt, docs) = database.withTransaction {
            val row = requireNotNull(database.receiptDao().getReceiptById(id))
            require(row.internalId == expectedId && row.deletionStatus in setOf("ACTIVE", "RESTORED"))
            if (expectedId.isBlank()) row.copy(internalId = "local-row-$id") to emptyList()
            else {
                require(database.receiptDao().getRowsByInternalId(expectedId).size == 1)
                row to database.managedDocumentDao().getAll().filter { it.receiptInternalId == expectedId }
            }
        }
        val parts = DatevOriginalAttachmentPolicy.resolveAll(receipt, docs)
        require(parts.isNotEmpty()) { "Original fehlt oder ist nicht eindeutig lesbar." }
        val staging = File(context.filesDir, "offline-backup-staging")
        require(staging.isDirectory || staging.mkdirs())
        val export = File.createTempFile("receipt-pdf-", ".tmp", staging)
        try {
            export.outputStream().use { writeReceiptPdf(parts, it) }
            require(export.length() > 0)
            OfflineBackupCoordinator.shared.completeCapture(capture)
            publish(target, export)
        } finally { export.delete() }
    }

    private suspend fun publish(target: Uri, export: File) {
        val resolver = context.contentResolver
        val written = requireNotNull(resolver.openOutputStream(target, "wt")).use { out -> export.inputStream().use { digestCopy(it, out) } }
        val saved = requireNotNull(resolver.openInputStream(target)).use { digestCopy(it, null) }
        require(saved == written) { "Die gespeicherte Exportdatei ist unvollständig." }
    }

    private suspend fun digestCopy(input: InputStream, output: OutputStream?): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            output?.write(buffer, 0, n)
            digest.update(buffer, 0, n)
            bytes += n
        }
        return bytes to digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal fun documentFolder(document: ManagedDocument): String = when (document.documentType) {
            ManagedDocumentType.MIETVERTRAG.name -> "Mietverträge"
            ManagedDocumentType.KAUFVERTRAG.name, ManagedDocumentType.NOTARUNTERLAGE.name,
            ManagedDocumentType.GRUNDBUCHAUSZUG.name -> "Kaufunterlagen"
            ManagedDocumentType.GRUNDRISS.name -> "Grundrisse"
            ManagedDocumentType.VERSICHERUNGSPOLICE.name -> "Versicherungsverträge"
            else -> segment(document.documentCategory.substringAfterLast('/').replace('_', ' ')
                .replace(Regex("^\\d+\\s+"), ""), "Kategorie-fehlt")
        }

        internal fun segment(raw: String, missing: String, maxBytes: Int = 40): String {
            val clean = raw.trim().replace(Regex("""[\p{Cntrl}\\/:*?"<>|]+"""), "-").trim(' ', '.', '-')
            var used = 0
            val result = StringBuilder()
            for (point in clean.codePoints().toArray()) {
                val text = String(Character.toChars(point))
                val bytes = text.toByteArray(Charsets.UTF_8).size
                if (used + bytes > maxBytes) break
                result.append(text)
                used += bytes
            }
            return result.toString().trimEnd(' ', '.').ifBlank { missing }
        }

        internal fun receiptPath(receipt: Receipt, index: Int, count: Int, extension: String): String {
            val date = runCatching { LocalDate.parse(receipt.datum) }.getOrNull()
            val unit = when {
                receipt.unitId.isBlank() && receipt.wohneinheit in setOf("Gesamtobjekt / Allgemein", "GESAMT", "ALLG") -> "ALLG"
                else -> segment(receipt.wohneinheit.ifBlank { receipt.unitId }, "Einheit-fehlt")
            }
            val category = segment(receipt.unterkategorie.ifBlank { receipt.hauptkategorie }, "Kategorie-fehlt")
            val area = when (receipt.hauptkategorie) {
                "Sonstige Einnahmen", "Miete, Nebenkosten & Kaution" -> "Einnahmen"
                "Betriebs- / Nebenkosten" -> "Nebenkosten"
                "Finanzierung, Kredite & Versicherungen" -> if (category.contains("Versicherung", true)) "Ausgaben" else "Finanzierung"
                "Anschaffungskosten", "Renovierungs- / Reparaturkosten & Investitionen", "Sonstige Ausgaben" -> "Ausgaben"
                else -> segment(receipt.hauptkategorie, "Bereich-fehlt")
            }
            val parts = listOf(date?.toString() ?: "Datum-fehlt", unit, segment(receipt.aussteller, "Aussteller-fehlt"),
                category, segment(receipt.getEffectiveDisplayId(), "Beleg-ID-fehlt"))
            val suffix = if (count > 1) "_${(index + 1).toString().padStart(2, '0')}" else ""
            return "${date?.year ?: "Jahr-fehlt"}/$area/$category/" + parts.joinToString("_") + suffix + "." + extension
        }
    }
}

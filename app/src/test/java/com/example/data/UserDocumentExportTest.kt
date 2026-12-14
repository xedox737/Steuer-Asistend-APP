package com.example.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
class UserDocumentExportTest {
    private val receipt = Receipt(aussteller = "Hornbach", datum = "2026-03-15", uhrzeit = "",
        bruttobetrag = 120.0, hauptkategorie = "Renovierungs- / Reparaturkosten & Investitionen",
        unterkategorie = "Elektro", kontoNr = "", beschreibung = "", wohneinheit = "OG-L",
        internalId = "stable-id", displayId = "BLG-000123")

    @Test fun multipleAttachmentsUseCurrentMetadataAndRetainOriginalExtension() {
        assertEquals("2026/Ausgaben/Elektro/2026-03-15_OG-L_Hornbach_Elektro_BLG-000123_02.jpeg",
            UserDocumentExport.receiptPath(receipt, 1, 2, "jpeg"))
        val edited = receipt.copy(wohneinheit = "Gesamtobjekt / Allgemein", unterkategorie = "Dach")
        assertEquals("2026/Ausgaben/Dach/2026-03-15_ALLG_Hornbach_Dach_BLG-000123.pdf",
            UserDocumentExport.receiptPath(edited, 0, 1, "pdf"))
    }

    @Test fun missingUnitIsExplicitAndSegmentsCannotEscapeOrExceedFileLimits() {
        val path = UserDocumentExport.receiptPath(receipt.copy(wohneinheit = "", aussteller = "../" + "界".repeat(150)), 0, 1, "png")
        assertTrue(path.contains("Einheit-fehlt"))
        assertFalse(path.contains("../"))
        assertTrue(path.substringAfterLast('/').toByteArray().size < 255)
    }

    @Test fun normalExportIncludesUnreviewedReceiptAndStandaloneDocumentWithoutChangingOriginals() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val directory = File(context.filesDir, "export-test-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            database.propertyDao().insertPropertyMetadata(PropertyMetadata(propertyId = "export-property", name = "Testhaus"))
            val receiptBytes = "%PDF-1.4\nOriginal receipt\n%%EOF".toByteArray()
            val documentBytes = "%PDF-1.4\nOriginal document\n%%EOF".toByteArray()
            val orphanBytes = "%PDF-1.4\nOrphaned linked document\n%%EOF".toByteArray()
            val receiptFile = File(directory, "receipt.pdf").apply { writeBytes(receiptBytes) }
            val documentFile = File(directory, "document.pdf").apply { writeBytes(documentBytes) }
            val orphanFile = File(directory, "orphan.pdf").apply { writeBytes(orphanBytes) }
            val id = database.receiptDao().insertReceipt(receipt.copy(propertyId = "export-property", imageUrl = receiptFile.absolutePath,
                pruefstatus = "UNGEPRUEFT", exportStatus = "ZU_PRUEFEN"))
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "export-doc", propertyId = "export-property",
                documentType = ManagedDocumentType.MIETVERTRAG.name,
                documentCategory = "01_Einheiten/WE 01/Mietvertrag", originalFilename = "Vertrag.pdf", localUri = documentFile.absolutePath,
                sha256 = StableDocumentIdentity.sha256(documentBytes), fileSizeBytes = documentBytes.size.toLong()))
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "orphan-doc", propertyId = "export-property",
                receiptInternalId = "removed-receipt", originalFilename = "Orphan.pdf", localUri = orphanFile.absolutePath,
                sha256 = StableDocumentIdentity.sha256(orphanBytes), fileSizeBytes = orphanBytes.size.toLong()))
            val categorized = listOf(
                Triple("purchase-doc", ManagedDocumentType.KAUFVERTRAG, "Kaufunterlagen"),
                Triple("plan-doc", ManagedDocumentType.GRUNDRISS, "Grundrisse"),
                Triple("insurance-doc", ManagedDocumentType.VERSICHERUNGSPOLICE, "Versicherungsverträge")
            ).map { (documentId, type, folder) ->
                val bytes = "%PDF-1.4\n$documentId\n%%EOF".toByteArray()
                val file = File(directory, "$documentId.pdf").apply { writeBytes(bytes) }
                database.managedDocumentDao().upsert(ManagedDocument(documentId = documentId, propertyId = "export-property",
                    documentType = type.name, originalFilename = "$documentId.pdf", localUri = file.absolutePath,
                    sha256 = StableDocumentIdentity.sha256(bytes), fileSizeBytes = bytes.size.toLong()))
                Triple(file, folder, bytes)
            }
            val zipFile = File(directory, "export.zip")
            UserDocumentExport(context, database).write(Uri.fromFile(zipFile), setOf(id.toInt()), includeDocuments = true)
            ZipFile(zipFile).use { zip ->
                val paths = zip.entries().asSequence().map { it.name }.toList()
                val receiptPath = paths.single { it.contains("BLG-000123") && it.endsWith(".pdf") }
                val documentPath = paths.single { it.contains("Vertrag_export-doc.pdf") }
                val orphanPath = paths.single { it.contains("Orphan_orphan-doc.pdf") }
                assertTrue(documentPath.contains("/Dokumente/Mietverträge/"))
                assertTrue(orphanPath.contains("/Dokumente/"))
                assertArrayEquals(receiptBytes, zip.getInputStream(zip.getEntry(receiptPath)).readBytes())
                assertArrayEquals(documentBytes, zip.getInputStream(zip.getEntry(documentPath)).readBytes())
                assertArrayEquals(orphanBytes, zip.getInputStream(zip.getEntry(orphanPath)).readBytes())
                categorized.forEach { (file, folder, bytes) ->
                    val path = paths.single { it.endsWith("${file.nameWithoutExtension}_${file.nameWithoutExtension}.pdf") }
                    assertTrue(path, path.contains("/Dokumente/$folder/"))
                    assertArrayEquals(bytes, zip.getInputStream(zip.getEntry(path)).readBytes())
                }
                assertTrue(paths.contains("Beleguebersicht.csv"))
            }
            assertArrayEquals(receiptBytes, receiptFile.readBytes())
            assertArrayEquals(documentBytes, documentFile.readBytes())
            assertArrayEquals(orphanBytes, orphanFile.readBytes())
            categorized.forEach { (file, _, bytes) -> assertArrayEquals(bytes, file.readBytes()) }
        } finally {
            database.close()
            directory.deleteRecursively()
        }
    }
}

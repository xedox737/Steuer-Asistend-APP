package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalOriginalMigrationTest {
    @Test fun reportsDriveOnlyOriginalsWithoutChangingTheirReferences() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val receiptId = database.receiptDao().insertReceipt(Receipt(aussteller = "Test", datum = "2026-01-01",
                uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "Ausgaben", unterkategorie = "Test",
                kontoNr = "", beschreibung = "", internalId = "remote-receipt", displayId = "BLG-REMOTE",
                driveFileId = "remote-file", storedFilename = "scan.pdf", imageUrl = ""))
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "remote-document", propertyId = "property-1",
                driveFileId = "remote-document-file", localUri = "", originalFilename = "vertrag.pdf"))

            val report = LocalOriginalMigration(context, database).run()

            assertEquals(0, report.migrated)
            assertTrue(report.unresolved.toString(), report.unresolved.any {
                it.contains("BLG-REMOTE") && it.contains("scan.pdf")
            })
            assertTrue(report.unresolved.toString(), report.unresolved.any {
                it.contains("remote-document") && it.contains("vertrag.pdf")
            })
            assertEquals("", database.receiptDao().getReceiptById(receiptId.toInt())!!.imageUrl)
            assertEquals("", database.managedDocumentDao().getById("remote-document")!!.localUri)
        } finally { database.close() }
        Unit
    }

    @Test fun resolvesLegacyDriveFilenameFromExactlyLinkedLocalDocument() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val source = File(context.cacheDir, "linked-${UUID.randomUUID()}.pdf")
        val bytes = "%PDF-1.4\nLinked original\n%%EOF".toByteArray()
        source.writeBytes(bytes)
        try {
            val id = database.receiptDao().insertReceipt(Receipt(aussteller = "Test", datum = "2026-01-01",
                uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "Ausgaben", unterkategorie = "Test",
                kontoNr = "", beschreibung = "", internalId = "linked-receipt", propertyId = "property-1",
                driveFileId = "drive-original-1", imageUrl = source.name))
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "linked-document", propertyId = "property-1",
                receiptInternalId = "linked-receipt", driveFileId = "drive-original-1", localUri = source.absolutePath,
                originalFilename = source.name, storedFilename = source.name,
                sha256 = StableDocumentIdentity.sha256(bytes), fileSizeBytes = bytes.size.toLong()))
            val report = LocalOriginalMigration(context, database).run()
            assertEquals(report.unresolved.toString(), 2, report.migrated)
            val migrated = database.receiptDao().getReceiptById(id.toInt())!!.imageUrl
            assertEquals(database.managedDocumentDao().getById("linked-document")!!.localUri, migrated)
            assertTrue(LocalOriginalPath.isPortable(migrated))
            assertArrayEquals(bytes, LocalOriginalPath.resolve(context, migrated).readBytes())
            assertArrayEquals(bytes, source.readBytes())
            LocalOriginalPath.resolve(context, migrated).delete()
            LocalOriginalPath.resolve(context, database.managedDocumentDao().getById("linked-document")!!.localUri).delete()
        } finally {
            database.close()
            source.delete()
        }
        Unit
    }

    @Test fun copiesPersistedProviderReferenceBeforeReplacingDocumentPath() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val source = File(context.cacheDir, "provider-${UUID.randomUUID()}.pdf")
        val bytes = "%PDF-1.4\nProvider original\n%%EOF".toByteArray()
        source.writeBytes(bytes)
        @Suppress("UNCHECKED_CAST")
        val providerCache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            .apply { isAccessible = true }.get(null) as MutableMap<Any?, Any?>
        providerCache.clear()
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".provider", source)
        try {
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "provider-document", propertyId = "property-1",
                localUri = uri.toString(), originalFilename = source.name,
                sha256 = StableDocumentIdentity.sha256(bytes), fileSizeBytes = bytes.size.toLong()))
            val report = LocalOriginalMigration(context, database).run()
            assertEquals(report.unresolved.toString(), 1, report.migrated)
            val privatePath = database.managedDocumentDao().getById("provider-document")!!.localUri
            assertNotEquals(uri.toString(), privatePath)
            assertTrue(LocalOriginalPath.isPortable(privatePath))
            assertArrayEquals(bytes, LocalOriginalPath.resolve(context, privatePath).readBytes())
            assertArrayEquals(bytes, source.readBytes())
            LocalOriginalPath.resolve(context, privatePath).delete()
        } finally {
            database.close()
            source.delete()
        }
        Unit
    }

    @Test fun missingPageKeepsEveryExistingReferenceAndNamesTheReceipt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val present = File(context.cacheDir, "legacy-page-${UUID.randomUUID()}.jpg")
        val missing = File(context.cacheDir, "missing-page-${UUID.randomUUID()}.jpg")
        present.writeBytes(byteArrayOf(1, 2, 3))
        val original = org.json.JSONArray(listOf(present.absolutePath, missing.absolutePath)).toString()
        try {
            val id = database.receiptDao().insertReceipt(Receipt(aussteller = "Test", datum = "2026-01-01",
                uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "Ausgaben", unterkategorie = "Test",
                kontoNr = "", beschreibung = "", internalId = "missing-receipt", displayId = "BLG-TEST-MISSING",
                imageUrl = original))
            val report = LocalOriginalMigration(context, database).run()
            assertEquals(0, report.migrated)
            assertTrue(report.unresolved.toString(), report.unresolved.any { it.contains("BLG-TEST-MISSING") })
            assertEquals(original, database.receiptDao().getReceiptById(id.toInt())!!.imageUrl)
            assertArrayEquals(byteArrayOf(1, 2, 3), present.readBytes())
        } finally {
            database.close()
            present.delete()
        }
        Unit
    }

    @Test fun copiesLegacyReceiptAndDocumentWithoutDeletingSourcesAndIsRepeatable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val source = File(context.cacheDir, "legacy-${UUID.randomUUID()}.pdf")
        val bytes = "%PDF-1.4\nLegacy original\n%%EOF".toByteArray()
        source.writeBytes(bytes)
        try {
            val receiptId = database.receiptDao().insertReceipt(Receipt(aussteller = "Test", datum = "2026-01-01",
                uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "Ausgaben", unterkategorie = "Test",
                kontoNr = "", beschreibung = "", internalId = "legacy-receipt", imageUrl = source.absolutePath))
            database.managedDocumentDao().upsert(ManagedDocument(documentId = "legacy-document", propertyId = "property-1",
                localUri = source.absolutePath, originalFilename = source.name,
                sha256 = StableDocumentIdentity.sha256(bytes), fileSizeBytes = bytes.size.toLong()))
            val migration = LocalOriginalMigration(context, database)
            val first = migration.run()
            assertEquals(first.unresolved.toString(), 2, first.migrated)
            assertTrue(first.unresolved.isEmpty())
            val receiptPath = database.receiptDao().getReceiptById(receiptId.toInt())!!.imageUrl
            val documentPath = database.managedDocumentDao().getById("legacy-document")!!.localUri
            assertNotEquals(source.absolutePath, receiptPath)
            assertNotEquals(source.absolutePath, documentPath)
            assertTrue(LocalOriginalPath.isPortable(receiptPath))
            assertTrue(LocalOriginalPath.isPortable(documentPath))
            assertArrayEquals(bytes, LocalOriginalPath.resolve(context, receiptPath).readBytes())
            assertArrayEquals(bytes, LocalOriginalPath.resolve(context, documentPath).readBytes())
            assertArrayEquals(bytes, source.readBytes())
            assertEquals(0, migration.run().migrated)
            assertEquals(receiptPath, database.receiptDao().getReceiptById(receiptId.toInt())!!.imageUrl)
            LocalOriginalPath.resolve(context, receiptPath).delete()
            LocalOriginalPath.resolve(context, documentPath).delete()
        } finally {
            database.close()
            source.delete()
        }
        Unit
    }
    @Test fun privateLegacyPathIsCopiedOnceAndFailedProofBlocksRelatedReceipt() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val source = File(context.filesDir, "legacy/${UUID.randomUUID()}.pdf")
        source.parentFile!!.mkdirs()
        source.writeText("synthetic original")
        try {
            val receiptId = database.receiptDao().insertReceipt(Receipt(aussteller = "Test", datum = "2026-01-01",
                uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "Ausgaben", unterkategorie = "Test",
                kontoNr = "", beschreibung = "", internalId = "old", imageUrl = source.absolutePath)).toInt()
            val doc = ManagedDocument(documentId = "old", propertyId = "house", localUri = source.absolutePath,
                originalFilename = source.name, sha256 = "0".repeat(64))
            database.managedDocumentDao().upsert(doc)
            val migration = LocalOriginalMigration(context, database)
            assertEquals(0, migration.run().migrated)
            assertEquals(source.absolutePath, database.receiptDao().getReceiptById(receiptId)!!.imageUrl)
            database.managedDocumentDao().upsert(doc.copy(sha256 = StableDocumentIdentity.sha256(source.readBytes())))
            assertEquals(2, migration.run().migrated)
            val path = database.managedDocumentDao().getById("old")!!.localUri
            assertTrue(LocalOriginalPath.isPortable(path))
            assertEquals(path, database.receiptDao().getReceiptById(receiptId)!!.imageUrl)
            assertArrayEquals(source.readBytes(), LocalOriginalPath.resolve(context, path).readBytes())
            assertEquals(0, migration.run().migrated)
            LocalOriginalPath.resolve(context, path).delete()
        } finally { database.close(); source.delete() }
    }

    @Test fun propertyPhotoRejectsMissingEmptyAndInvalidInputAndPreservesPng() = runBlocking<Unit> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val source = File(context.cacheDir, "${UUID.randomUUID()}.bin")
        val dao = database.propertyDao()
        val house = PropertyMetadata(id = 7, propertyId = "house", bildPfad = "previous.jpg")
        try {
            dao.insertPropertyMetadata(house)
            for (bytes in listOf(null, byteArrayOf(), "not an image".toByteArray())) {
                if (bytes != null) source.writeBytes(bytes)
                assertTrue(runCatching { importPropertyImage(context, database, house, source.path) }.isFailure)
                assertEquals(house.bildPfad, dao.getPropertyByPropertyId("house")!!.bildPfad)
            }
            source.writeBytes(java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAACAAAAAgCAIAAAD8GO2jAAAALUlEQVR4nGNMCZjGQEvARFPTRy0YtWDUglELRi0YtWDUglELRi0YtWDUAioCAC+ZAYopCJCbAAAAAElFTkSuQmCC"))
            importPropertyImage(context, database, house, source.path)
            val path = dao.getPropertyByPropertyId("house")!!.bildPfad
            assertTrue(path.startsWith("appfile:property-images/") && path.endsWith(".png"))
            val photo = LocalOriginalPath.resolve(context, path)
            assertArrayEquals(source.readBytes(), photo.readBytes())
            assertTrue(runCatching { importPropertyImage(context, database, house, source.path) }.isFailure)
            assertEquals(path, dao.getPropertyByPropertyId("house")!!.bildPfad)
            photo.delete()
        } finally { database.close(); source.delete() }
    }
}

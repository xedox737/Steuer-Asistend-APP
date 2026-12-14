package com.example.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.api.TestAndroidKeyStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards the live connection state across a restore. The restore must not run ATTACH DATABASE on
 * the live Room connection: the framework then disables WAL for the whole pool and replaces the
 * primary connection, which drops Room's TEMP invalidation table and breaks every later Flow.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineRestoreConnectionStateTest {
    private fun syncTestDirectory(directory: File) {
        java.nio.channels.FileChannel.open(directory.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
    }
    private fun atomicTestRename(from: File, to: File) {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }
    private lateinit var root: File
    private lateinit var source: Context
    private lateinit var target: Context
    private lateinit var sourceDb: AppDatabase
    private lateinit var live: AppDatabase
    private val namespace = "restore-connection-${UUID.randomUUID()}"
    private fun password() = "synthetic-recovery-password".toCharArray()
    private fun context(base: Context, name: String): Context = object : ContextWrapper(base) {
        private fun directory(child: String) = File(root, "$name/$child").apply { check(isDirectory || mkdirs()) }
        override fun getFilesDir() = directory("files")
        override fun getCacheDir() = directory("cache")
        override fun getNoBackupFilesDir() = directory("no-backup")
        override fun getSharedPreferences(store: String, mode: Int): SharedPreferences =
            base.getSharedPreferences("${namespace}_${name}_$store", mode)
    }
    @Before fun setup() = runBlocking<Unit> {
        val base = ApplicationProvider.getApplicationContext<Context>()
        root = File(base.cacheDir, namespace).apply { check(mkdirs()) }
        source = context(base, "source"); target = context(base, "target")
        sourceDb = Room.inMemoryDatabaseBuilder(source, AppDatabase::class.java)
            .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory()).build()
        live = Room.databaseBuilder(base, AppDatabase::class.java,
            target.getDatabasePath("receipt_database").absolutePath)
            .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory()).build()
    }
    @After fun cleanup() {
        sourceDb.close(); live.close(); TestAndroidKeyStore.remove()
        listOf(source, target).forEach { context -> PersistentPreferenceInventory.stores.forEach {
            context.getSharedPreferences(it.name, 0).edit().clear().commit()
        }; context.getSharedPreferences("ai_provider_settings", 0).edit().clear().commit() }
        root.deleteRecursively()
    }
    @Test fun rescueRestoresReadableOriginalAndKeepsMissingReferenceVisible() = runBlocking<Unit> {
        sourceDb.propertyDao().insertPropertyMetadata(PropertyMetadata(id = 5, propertyId = "house", name = "Haus"))
        val file = File(source.filesDir, "managed_documents/ok.pdf").apply { parentFile!!.mkdirs(); writeText("synthetic") }
        for (id in listOf("ok", "missing")) sourceDb.managedDocumentDao().upsert(
            ManagedDocument(id, "house", originalFilename = "$id.pdf", localUri = "appfile:managed_documents/$id.pdf"))
        val bytes = archive(true)
        file.delete()
        OfflineBackupRestoreInspector.inspect(target, password()) { bytes.inputStream() }.use { prepared ->
            assertTrue(prepared.preview.missing.single().contains("missing.pdf"))
            prepared.acquireLease().use { OfflineRestoreCoordinator.restore(target, live, prepared, false, {},
                OfflineRestoreCoordinator.FileOperations(::syncTestDirectory, ::atomicTestRename)) }
        }
        val docs = live.managedDocumentDao().getAll().associateBy { it.documentId }
        assertEquals("synthetic", LocalOriginalPath.resolve(target, docs.getValue("ok").localUri).readText())
        assertTrue(!LocalOriginalPath.resolve(target, docs.getValue("missing").localUri).exists())
        assertTrue(runCatching { OfflineBackupSnapshot.capture(target, live).close() }.exceptionOrNull() is OfflineBackupValidationException)
    }

    private suspend fun archive(rescue: Boolean = false): ByteArray = OfflineBackupKeyEnvelope.create(password()).use { generation ->
        OfflineBackupSnapshot.capture(source, sourceDb, rescue = rescue, credentials = null).use { snapshot ->
            val bytes = ByteArrayOutputStream()
            OfflineBackupArchiveCrypto.encrypt(generation, bytes) { snapshot.writeArchive(it) }
            bytes.toByteArray()
        }
    }
    private data class ConnectionState(val journalMode: String, val hasTrackingTable: Boolean)
    private fun state(db: SupportSQLiteDatabase): ConnectionState {
        // Room's TEMP state is connection-local; pin both probes to the write connection.
        db.beginTransactionNonExclusive()
        return try {
            val journalMode = db.query("PRAGMA main.journal_mode").use { check(it.moveToFirst()); it.getString(0) }
            val hasTrackingTable = db.query(
                "SELECT 1 FROM sqlite_temp_master WHERE type = 'table' AND name = 'room_table_modification_log'"
            ).use { it.moveToFirst() }
            db.setTransactionSuccessful()
            ConnectionState(journalMode, hasTrackingTable)
        } finally { db.endTransaction() }
    }
    @Test fun restoreKeepsJournalModeAndRoomTrackingTableOfTheLiveConnection() = runBlocking<Unit> {
        val restored = PropertyMetadata(id = 5, propertyId = "restored-house", name = "Wiederhergestellt")
        sourceDb.propertyDao().insertPropertyMetadata(restored)
        live.propertyDao().insertPropertyMetadata(PropertyMetadata(id = 9, propertyId = "old-house", name = "Alt"))
        val encrypted = archive()
        val before = state(live.openHelper.writableDatabase)
        assertTrue("Room-TEMPTabelle fehlt vor der Wiederherstellung", before.hasTrackingTable)
        OfflineBackupRestoreInspector.inspect(target, password()) { ByteArrayInputStream(encrypted) }.use { prepared ->
            prepared.acquireLease().use { OfflineRestoreCoordinator.restore(target, live, prepared, false, {}) }
        }
        val after = state(live.openHelper.writableDatabase)
        assertEquals("Die Wiederherstellung darf den Journalmodus nicht verändern", before.journalMode, after.journalMode)
        assertTrue("Room-TEMPTabelle fehlt nach der Wiederherstellung", after.hasTrackingTable)
        assertEquals(restored, live.propertyDao().getPropertyByPropertyId("restored-house"))
        assertNull(live.propertyDao().getPropertyByPropertyId("old-house"))
    }

    @Test fun roomInvalidationBookkeepingStaysWritableWhileMaintenanceHoldsTheGate() = runBlocking<Unit> {
        val coordinator = OfflineBackupCoordinator()
        val database = Room.inMemoryDatabaseBuilder(target, AppDatabase::class.java)
            .openHelperFactory(coordinator.sqliteFactory()).build()
        try {
            // Room creates its connection-local TEMP invalidation log once an observer starts tracking.
            database.invalidationTracker.createFlow("property_metadata").first()
            val db = database.openHelper.writableDatabase
            coordinator.beginMaintenance().use {
                // Business rows stay locked for the whole restore.
                assertThrows(OfflineBackupValidationException::class.java) {
                    db.execSQL("DELETE FROM property_metadata")
                }
                // Room's refresh coroutine runs without the maintenance permit; its bookkeeping
                // write must not be rejected or it crashes the process as an uncaught exception.
                db.execSQL("UPDATE room_table_modification_log SET invalidated = 0 WHERE invalidated = 1")
                db.execSQL("INSERT OR IGNORE INTO room_table_modification_log VALUES(999, 0)")
            }
        } finally { database.close() }
    }
}

package com.example.e2e

import android.content.ContextWrapper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.data.OfflineBackupArchiveEngine
import com.example.data.OfflineBackupCoordinator
import com.example.data.OfflineBackupHistory
import com.example.data.OfflineBackupKeyManager
import com.example.data.OfflineBackupRestoreInspector
import com.example.data.OfflineRestoreCoordinator
import com.example.data.PropertyMetadata
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineBackupRestoreEmulatorTest {
    @get:Rule val environment = EmulatorEnvironmentRule { 1f }

    @Test
    fun encryptedArchiveRestoresStablePropertyWithoutSourceKeyState() = runBlocking(Dispatchers.IO) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(base.cacheDir.canonicalFile, "restore-emulator-${UUID.randomUUID()}").apply { check(mkdirs()) }
        fun device(name: String) = object : ContextWrapper(base) {
            private val privateState = File(root, name).apply { check(mkdirs()) }
            override fun getNoBackupFilesDir(): File = privateState
        }
        val source = device("source")
        val target = device("target")
        val database = AppDatabase.getDatabase(base, this)
        database.openHelper.writableDatabase
        OfflineBackupCoordinator.shared.awaitInitialization()
        val properties = database.propertyDao()
        val property = PropertyMetadata(id = properties.nextPropertyId(), propertyId = "portable-property", name = "Testobjekt")
        val password = "Emulator-only-test-password"
        val emissions = Channel<List<PropertyMetadata>>(Channel.CONFLATED)
        val collector = launch { properties.getAllPropertiesFlow().collect { emissions.send(it) } }
        suspend fun awaitEmission(stage: String, predicate: (List<PropertyMetadata>) -> Boolean): List<PropertyMetadata> =
            checkNotNull(withTimeoutOrNull(10_000) { emissions.receiveAsFlow().first(predicate) }) {
                "Keine Property-Flow-Emission für $stage innerhalb von 10 Sekunden"
            }
        try {
            properties.insertPropertyMetadata(property)
            OfflineBackupKeyManager(source).initialize(password.toCharArray(), password.toCharArray())
            OfflineBackupArchiveEngine(source, database).prepare().use { archive ->
                awaitEmission("Ausgangszustand") { rows -> property in rows }
                properties.deletePropertyByPropertyId(property.propertyId)
                assertNull(properties.getPropertyByPropertyId(property.propertyId))
                awaitEmission("Abwesenheit vor der Wiederherstellung") { rows -> rows.none { it.propertyId == property.propertyId } }
                val live = database.openHelper.writableDatabase
                val before = connectionState(live)
                assertEquals("WAL vor der Wiederherstellung erwartet", "wal", before.journalMode.lowercase())
                assertTrue("Room-TEMPTabelle fehlt vor der Wiederherstellung", before.hasTrackingTable)
                OfflineBackupRestoreInspector.inspect(target, password.toCharArray(), archive.file::inputStream).use { prepared ->
                    prepared.acquireLease().use {
                        OfflineRestoreCoordinator.restore(target, database, prepared, false, {})
                    }
                }
                assertEquals(property, properties.getPropertyByPropertyId(property.propertyId))
                assertEquals(OfflineBackupHistory.Outcome.RESTORED, OfflineBackupHistory(target).load().lastRestore?.outcome)
                val after = connectionState(live)
                assertEquals("Die Wiederherstellung darf den Journalmodus nicht verändern", before.journalMode, after.journalMode)
                assertTrue("Room-TEMPTabelle fehlt nach der Wiederherstellung", after.hasTrackingTable)
                val rows = awaitEmission("wiederhergestelltes Objekt") { emitted ->
                    emitted.any { it.propertyId == property.propertyId }
                }
                assertEquals(property, rows.single { it.propertyId == property.propertyId })
            }
        } finally {
            collector.cancel()
            if (!OfflineBackupCoordinator.shared.restorePending.value) root.deleteRecursively()
        }
        Unit
    }

    private data class ConnectionState(val journalMode: String, val hasTrackingTable: Boolean)

    private fun connectionState(db: SupportSQLiteDatabase): ConnectionState {
        // Room's TEMP state is connection-local; pin both probes to the write connection.
        db.beginTransactionNonExclusive()
        return try {
            val journalMode = db.query("PRAGMA main.journal_mode").use {
                check(it.moveToFirst())
                it.getString(0)
            }
            val hasTrackingTable = db.query(
                "SELECT 1 FROM sqlite_temp_master WHERE type = 'table' AND name = 'room_table_modification_log'"
            ).use { it.moveToFirst() }
            db.setTransactionSuccessful()
            ConnectionState(journalMode, hasTrackingTable)
        } finally { db.endTransaction() }
    }
}

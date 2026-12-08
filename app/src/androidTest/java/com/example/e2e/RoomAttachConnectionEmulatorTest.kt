package com.example.e2e

import android.os.Build
import android.util.Log
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.AppDatabase
import com.example.data.OfflineBackupCoordinator
import com.example.data.PropertyMetadata
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomAttachConnectionEmulatorTest {
    @Test
    fun recordsPrimaryConnectionStateAcrossAttachAndDetach() = runBlocking(Dispatchers.IO) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(InstrumentationRegistry.getArguments().getString("immopilotDisposableEmulator") == "true")
        val context = instrumentation.targetContext
        val root = File(context.cacheDir, "room-attach-${UUID.randomUUID()}").apply { check(mkdir()) }

        try {
            val database = Room.databaseBuilder(context, AppDatabase::class.java, File(root, "main.db").absolutePath)
                .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory())
                .build()
            try {
                val property = PropertyMetadata(id = 41, propertyId = "attach-fixture", name = "Synthetic property")
                database.propertyDao().insertPropertyMetadata(property)
                val db = database.openHelper.writableDatabase
                db.beginTransactionNonExclusive()
                try {
                    // This marker is never recreated and only exists on the original connection.
                    db.execSQL("CREATE TEMP TABLE attach_connection_marker (id INTEGER PRIMARY KEY)")
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }

                val before = snapshot(db, "before ATTACH")
                assertEquals("WAL baseline required", "wal", before.journalMode.lowercase())
                assertTrue("Room TEMP tracking was not initialized", before.hasRoomTracking)
                assertTrue(before.hasConnectionMarker)
                assertFalse(before.hasAttachment)

                db.execSQL("ATTACH DATABASE ? AS synthetic_attachment", arrayOf(File(root, "attached.db").absolutePath))
                try {
                    assertTrue(snapshot(db, "after ATTACH / before DETACH").hasAttachment)
                } finally {
                    db.execSQL("DETACH DATABASE synthetic_attachment")
                }
                assertFalse(snapshot(db, "after DETACH").hasAttachment)

                db.query("PRAGMA main.integrity_check").use {
                    assertTrue(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext())
                }
                assertEquals(property, database.propertyDao().getPropertyByPropertyId(property.propertyId))
            } finally {
                database.close()
            }
        } finally {
            check(root.deleteRecursively()) { "Could not remove the synthetic ATTACH fixture" }
        }
        Unit
    }

    private data class ConnectionState(
        val journalMode: String,
        val tempStore: Int,
        val hasRoomTracking: Boolean,
        val hasConnectionMarker: Boolean,
        val hasAttachment: Boolean
    )

    private fun snapshot(db: SupportSQLiteDatabase, stage: String): ConnectionState {
        // Pin every read in this sample to one primary connection. End the
        // transaction before ATTACH/DETACH so Android can reconfigure its pool.
        db.beginTransactionNonExclusive()
        val state = try {
            val journalMode = db.query("PRAGMA main.journal_mode").use {
                check(it.moveToFirst())
                it.getString(0)
            }
            val tempStore = db.query("PRAGMA temp_store").use {
                check(it.moveToFirst())
                it.getInt(0)
            }
            val hasRoomTracking = db.query(
                "SELECT 1 FROM sqlite_temp_master WHERE type = 'table' AND name = 'room_table_modification_log'"
            ).use { it.moveToFirst() }
            val hasConnectionMarker = db.query(
                "SELECT 1 FROM sqlite_temp_master WHERE type = 'table' AND name = 'attach_connection_marker'"
            ).use { it.moveToFirst() }
            val hasAttachment = db.query("PRAGMA database_list").use { cursor ->
                generateSequence { if (cursor.moveToNext()) cursor.getString(1) else null }
                    .any { it == "synthetic_attachment" }
            }
            db.setTransactionSuccessful()
            ConnectionState(journalMode, tempStore, hasRoomTracking, hasConnectionMarker, hasAttachment)
        } finally {
            db.endTransaction()
        }
        Log.i("RoomAttachExperiment", "API ${Build.VERSION.SDK_INT}, $stage: $state")
        return state
    }
}

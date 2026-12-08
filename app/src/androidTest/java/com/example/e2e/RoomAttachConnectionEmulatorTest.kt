package com.example.e2e

import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteException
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
        var phase = "environment"
        fun cleanup(stage: String, action: () -> Unit) {
            val previousPhase = phase
            phase = stage
            action()
            phase = previousPhase
        }
        try {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            check(Build.HARDWARE in setOf("ranchu", "goldfish"))
            check(instrumentation.targetContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            check(instrumentation.getArguments().getString("immopilotDisposableEmulator") == "true")
            val context = instrumentation.targetContext
            phase = "fixture_directory"
            val root = File(context.cacheDir, "room-attach-${UUID.randomUUID()}").apply { check(mkdir()) }

            try {
                phase = "room_open"
                val database = Room.databaseBuilder(context, AppDatabase::class.java, File(root, "main.db").absolutePath)
                    .openHelperFactory(OfflineBackupCoordinator.shared.sqliteFactory())
                    .build()
                try {
                    phase = "fixture_insert"
                    val property = PropertyMetadata(id = 41, propertyId = "attach-fixture", name = "Synthetic property")
                    database.propertyDao().insertPropertyMetadata(property)
                    val db = database.openHelper.writableDatabase
                    phase = "create_temp_marker"
                    db.beginTransactionNonExclusive()
                    try {
                        // This marker is never recreated and only exists on the original connection.
                        db.execSQL("CREATE TEMP TABLE attach_connection_marker (id INTEGER PRIMARY KEY)")
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }

                    phase = "before_attach_snapshot"
                    val before = snapshot(db, "before ATTACH")
                    phase = "baseline_wal"
                    assertEquals("WAL baseline required", "wal", before.journalMode.lowercase())
                    phase = "baseline_room_tracking"
                    assertTrue("Room TEMP tracking was not initialized", before.hasRoomTracking)
                    phase = "baseline_connection_marker"
                    assertTrue(before.hasConnectionMarker)
                    phase = "baseline_attachment"
                    assertFalse(before.hasAttachment)

                    phase = "attach"
                    db.execSQL("ATTACH DATABASE ? AS synthetic_attachment", arrayOf(File(root, "attached.db").absolutePath))
                    try {
                        phase = "after_attach_snapshot"
                        val attached = snapshot(db, "after ATTACH / before DETACH")
                        phase = "check_attachment"
                        assertTrue(attached.hasAttachment)
                    } finally {
                        cleanup("detach") { db.execSQL("DETACH DATABASE synthetic_attachment") }
                    }

                    phase = "after_detach_snapshot"
                    val detached = snapshot(db, "after DETACH")
                    phase = "check_detached"
                    assertFalse(detached.hasAttachment)
                    phase = "integrity_check"
                    db.query("PRAGMA main.integrity_check").use {
                        assertTrue(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext())
                    }
                    phase = "check_stable_property"
                    assertEquals(property, database.propertyDao().getPropertyByPropertyId(property.propertyId))
                    Log.i("RoomAttachIntegrity", "API ${Build.VERSION.SDK_INT}, integrity: sqlite=ok, stableProperty=true")
                } finally {
                    cleanup("room_close") { database.close() }
                }
            } finally {
                cleanup("fixture_cleanup") {
                    check(root.deleteRecursively()) { "Could not remove the synthetic ATTACH fixture" }
                }
            }
        } catch (failure: Throwable) {
            reportFailure(phase, failure)
            throw failure
        }
        Unit
    }

    private fun reportFailure(phase: String, failure: Throwable) {
        val category = when (failure) {
            is SQLiteException -> "sqlite"
            is AssertionError -> "assertion"
            is IllegalStateException -> "state"
            else -> "other"
        }
        Log.i("RoomAttachFailure", "API ${Build.VERSION.SDK_INT}, phase=$phase, category=$category")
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

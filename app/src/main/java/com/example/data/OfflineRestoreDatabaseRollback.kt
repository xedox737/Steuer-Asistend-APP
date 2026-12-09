package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Replays verified database rows under maintenance; the caller keeps the recovery journal. */
internal object OfflineRestoreDatabaseRollback {
    private val tables get() = (OfflineBackupMetadataWriter.BUSINESS_TABLES + OfflineBackupMetadataWriter.LOCAL_TABLES).sorted()

    suspend fun apply(context: Context, live: AppDatabase, token: OfflineBackupCoordinator.Maintenance, entry: OfflineRestoreJournal.Entry) {
        try {
            OfflineBackupCoordinator.shared.requireMaintenance(token)
            require(entry.phase == OfflineRestoreJournal.Phase.ROLLBACK)
            withContext(Dispatchers.IO) {
                token.suspending {
                    val verified = OfflineRestoreDatabaseVerifier.verify(context, entry)
                    val index = OfflineRestoreRollbackVerifier.verifyIndex(context, entry)
                    require(index == verified.files.index && OfflineRestoreJournal(context).load() == entry)
                    currentCoroutineContext().ensureActive()
                    token.writing {
                        // Read-only: the verified rollback artifact must keep its recorded bytes.
                        // ATTACH on the live connection would disable its WAL mode and drop Room's
                        // connection-local TEMP invalidation table.
                        val rollback = SQLiteDatabase.openDatabase(index.database.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                        try {
                            val source = OfflineRestoreRowTransfer.of(rollback)
                            val db = live.openHelper.writableDatabase
                            db.beginTransaction()
                            try {
                                db.execSQL("PRAGMA defer_foreign_keys=ON")
                                tables.forEach { db.execSQL("DELETE FROM main.`$it`") }
                                for (table in tables) OfflineRestoreRowTransfer.copy(source, db, table)
                                OfflineRestoreRowTransfer.copySequences(source, db)
                                for (table in tables) OfflineRestoreRowTransfer.requireIdentical(source, db, table)
                                OfflineRestoreRowTransfer.requireSequences(source, db)
                                require(OfflineRestoreJournal(context).load() == entry)
                                db.setTransactionSuccessful()
                            } finally { db.endTransaction() }
                        } finally { rollback.close() }
                    }
                    // The invalidations were recorded by the live connection's TEMP triggers.
                    live.invalidationTracker.refreshAsync()
                    // Search is a derived FTS cache, not part of the business-table snapshot.
                    // If interrupted, the journal remains in ROLLBACK and replay can start again.
                    ReceiptRepository(live.receiptDao(), live.propertyDao(), managedDocumentDao = live.managedDocumentDao())
                        .rebuildDocumentSearchIndex()
                    require(OfflineRestoreJournal(context).load() == entry)
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (error: OfflineBackupValidationException) { throw error }
        catch (_: IllegalArgumentException) { invalid() }
        catch (_: IllegalStateException) { invalid() }
        catch (_: SecurityException) { invalid() }
        catch (_: android.database.SQLException) { invalid() }
    }

    private fun invalid(): Nothing = throw OfflineBackupValidationException(
        "Die Datenbank konnte nicht vollständig zurückgesetzt werden. Der Rückfall bleibt gesperrt und kann erneut versucht werden."
    )
}

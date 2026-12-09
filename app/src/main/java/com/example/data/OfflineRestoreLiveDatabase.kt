package com.example.data

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Replaces business rows only after complete archive, file and rollback validation. */
internal object OfflineRestoreLiveDatabase {
    suspend fun apply(context: Context, live: AppDatabase, token: OfflineBackupCoordinator.Maintenance,
        entry: OfflineRestoreJournal.Entry, archive: OfflineBackupRestoreInspector.Prepared) {
        try {
            OfflineBackupCoordinator.shared.requireMaintenance(token)
            require(entry.phase == OfflineRestoreJournal.Phase.DATABASE)
            withContext(Dispatchers.IO) { token.suspending {
                OfflineRestoreDatabaseVerifier.verify(context, entry)
                OfflineRestoreStagedDatabase.prepare(context, token, entry, archive).use { staged ->
                    // Rows are transferred through the live Room connection. ATTACH DATABASE is not
                    // usable here: the framework disables WAL for the whole pool on the first ATTACH
                    // and drops Room's connection-local TEMP invalidation table.
                    val source = OfflineRestoreRowTransfer.of(staged.database.openHelper.writableDatabase)
                    val plan = OfflineRestoreImportedFiles.verifyInstalled(context, token, entry)
                    require(OfflineRestoreJournal(context).load() == entry)
                    currentCoroutineContext().ensureActive()
                    token.writing {
                        val database = live.openHelper.writableDatabase
                        val tables = OfflineBackupMetadataWriter.BUSINESS_TABLES.sorted()
                        database.beginTransaction()
                        try {
                            database.execSQL("PRAGMA defer_foreign_keys=ON")
                            tables.forEach { database.execSQL("DELETE FROM main.`$it`") }
                            // Device-local migration work refers to the old inventory and must not restart.
                            OfflineBackupMetadataWriter.LOCAL_TABLES.sorted().forEach { database.execSQL("DELETE FROM main.`$it`") }
                            tables.forEach { table ->
                                val expected = staged.manifest.rowCounts.getValue(table)
                                require(OfflineRestoreRowTransfer.copy(source, database, table) == expected) {
                                    "Die Zeilenzahl der Tabelle $table weicht ab."
                                }
                                OfflineRestoreRowTransfer.copySequence(source, database, table)
                            }
                            tables.forEach { table ->
                                OfflineRestoreRowTransfer.requireIdentical(source, database, table,
                                    staged.manifest.rowCounts.getValue(table))
                                OfflineRestoreRowTransfer.requireSequence(source, database, table)
                            }
                            require(!database.query("PRAGMA main.foreign_key_check").use { it.moveToFirst() })
                            require(OfflineRestoreJournal(context).load() == entry)
                            database.setTransactionSuccessful()
                        } finally { database.endTransaction() }
                    }
                    // The invalidations were recorded by the live connection's TEMP triggers;
                    // the coordinator notifies Room's observers once the restore gate is released.
                    // The search index is derived and can be replayed after a process interruption.
                    ReceiptRepository(live.receiptDao(), live.propertyDao(), managedDocumentDao = live.managedDocumentDao())
                        .rebuildDocumentSearchIndex()
                    require(OfflineRestoreImportedFiles.verifyInstalled(context, token, entry) == plan)
                    require(OfflineRestoreJournal(context).load() == entry)
                }
            } }
        } catch (error: kotlinx.coroutines.CancellationException) { throw error }
        catch (error: OfflineBackupValidationException) { throw error }
        catch (_: IOException) { invalid() }
        catch (_: android.database.SQLException) { invalid() }
        catch (_: IllegalArgumentException) { invalid() }
        catch (_: IllegalStateException) { invalid() }
        catch (_: NoSuchElementException) { invalid() }
        catch (_: SecurityException) { invalid() }
    }
    private fun invalid(): Nothing = throw OfflineBackupValidationException(
        "Die Datenbank konnte nicht vollständig wiederhergestellt werden. Der Rückfall bleibt gesperrt und kann ausgeführt werden."
    )
}

package com.example.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Version 35 ergänzt nur leere Spalten: Bestand, ältere Sicherungen und der Rückweg über Drive bleiben erhalten. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AddedColumnsMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val loan = Loan(id = 7, bezeichnung = "Bestand", bank = "Bank", darlehensbetrag = 100_000.25, restschuld = 90_000.5, sollzinsProzent = 3.125,
        monatlicheRate = 512.34, startDatum = "2020-01-01", notiz = "alt", propertyId = "haus")
    private val property = PropertyMetadata(id = 3, propertyId = "haus", name = "Haus", wohneinheiten = "WE 01", notizen = "alt", afaShorterConfirmed = true)
    private val fullLoan = loan.copy(darlehensnummer = "D-1", abbuchungskonto = "Mietkonto", faelligkeitstag = 30, ersteRate = "2020-02-28",
        sondertilgungProJahr = 5_000.0, sondertilgungGeleistet = 1_250.5, sondertilgungJahr = 2026, sondertilgungGeplant = 2_000.0, sondertilgungGeplantAm = "2026-12-30")
    private val fullProperty = property.copy(geschosse = "3 + DG", stellplaetze = 4, heizung = "Gas", energieausweisBis = "2030-01-31", heizungswartungAm = "2027-02-01",
        amtsgericht = "Ulm", grundbuchblatt = "12", flurstueck = "34/5", aktenzeichenFinanzamt = "AZ", grundsteuerProJahr = 612.75, gebaeudeversicherung = "Versicherer",
        versicherungsnummer = "V-9", verwaltung = "Verwaltung", hausmeister = "Hausmeister", notfallHeizung = "Notdienst")

    private fun columns(db: SQLiteDatabase, table: String) = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
    }

    @Test fun roomOpensAVersion34DatabaseAndKeepsEveryStoredValue() {
        val name = "added-columns-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        try {
            fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(MIGRATION_34_35).allowMainThreadQueries().build()
            open().let { runBlocking { it.loanDao().upsertLoan(loan); it.propertyDao().insertPropertyMetadata(property) }; it.close() }
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                listOf("loans", "property_metadata").forEach { table ->
                    val added = OfflineBackupCompatibility.addedColumns.filter { it.table == table }.map { it.name }
                    val current = columns(db, table)
                    assertEquals("Neue Spalten stehen am Ende", added, current.takeLast(added.size))
                    val sql = db.rawQuery("SELECT sql FROM sqlite_master WHERE name=?", arrayOf(table)).use { it.moveToFirst(); it.getString(0) }
                    val old = added.fold(sql) { text, column -> text.replace(Regex(",\\s*`$column` [A-Z]+ NOT NULL"), "") }
                    assertNotEquals(sql, old)
                    val kept = current.dropLast(added.size).joinToString(",") { "`$it`" }
                    val indices = db.rawQuery("SELECT sql FROM sqlite_master WHERE type='index' AND sql IS NOT NULL AND tbl_name=?", arrayOf(table)).use { cursor ->
                        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                    }
                    db.execSQL("ALTER TABLE $table RENAME TO old_$table")
                    db.execSQL(old); db.execSQL("INSERT INTO $table SELECT $kept FROM old_$table"); db.execSQL("DROP TABLE old_$table")
                    indices.forEach(db::execSQL)
                    assertEquals(current.dropLast(added.size), columns(db, table))
                }
                db.execSQL("PRAGMA user_version = 34")
            }
            // Room prüft beim Öffnen das vollständige Schema; eine abweichende Spalte würde hier scheitern.
            open().let { database -> runBlocking {
                assertEquals(listOf(loan), database.loanDao().getAllLoans())
                assertEquals(listOf(property), database.propertyDao().getAllProperties())
                database.loanDao().upsertLoan(fullLoan); database.propertyDao().insertPropertyMetadata(fullProperty)
                assertEquals(listOf(fullLoan), database.loanDao().getAllLoans())
                assertEquals(listOf(fullProperty), database.propertyDao().getAllProperties())
                assertEquals(35, database.openHelper.writableDatabase.version)
            }; database.close() }
        } finally { context.deleteDatabase(name) }
    }

    private fun memory(block: suspend (AppDatabase) -> Unit) {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try { runBlocking { block(database) } } finally { database.close() }
    }

    @Test fun driveBackupRestoresTheNewFieldsTwiceWithoutDuplicates() = memory { source ->
        source.loanDao().upsertLoan(fullLoan); source.propertyDao().insertPropertyMetadata(fullProperty)
        val payload = SupplementalDriveBackup.createPayload(context, source)
        memory { target ->
            repeat(2) { SupplementalDriveBackup.restorePayload(context, target, payload) }
            assertEquals(listOf(fullLoan), target.loanDao().getAllLoans())
            assertEquals(listOf(fullProperty), target.propertyDao().getAllProperties())
        }
        // Eine ältere Sicherung kennt die Felder nicht: leer im neuen Bestand, unverändert im vorhandenen.
        val added = OfflineBackupCompatibility.addedColumns.map { it.name }
        listOf("loans", "properties").forEach { key ->
            val rows = payload.optJSONArray(key) ?: JSONArray()
            assertEquals(key, 1, rows.length())
            added.forEach { rows.getJSONObject(0).remove(it) }
        }
        memory { target ->
            SupplementalDriveBackup.restorePayload(context, target, payload)
            assertEquals(listOf(loan), target.loanDao().getAllLoans())
            assertEquals(listOf(property), target.propertyDao().getAllProperties())
        }
        source.propertyDao().upsertRestoredPropertyMetadata(property)
        assertEquals("Eingetragene Angaben bleiben", listOf(fullProperty), source.propertyDao().getAllProperties())
    }

    @Test fun snapshotUpgradeOnlyFillsColumnsUnknownToTheOlderVersion() {
        fun root() = JSONObject().put("databaseVersion", 34).put("tables", JSONObject()
            .put("loans", JSONObject().put("columns", JSONArray(listOf("id", "bank"))).put("rows", JSONArray().put(JSONArray(listOf(1, "A")))))
            .put("receipts", JSONObject().put("columns", JSONArray(listOf("id"))).put("rows", JSONArray())))
        val upgraded = root().also { OfflineBackupCompatibility.upgradeSnapshot(it, 35) }
        val loans = upgraded.getJSONObject("tables").getJSONObject("loans")
        assertEquals(35, upgraded.getInt("databaseVersion"))
        assertEquals(11, loans.getJSONArray("columns").length()); assertEquals(11, loans.getJSONArray("rows").getJSONArray(0).length())
        assertEquals("A", loans.getJSONArray("rows").getJSONArray(0).getString(1))
        assertEquals(1, upgraded.getJSONObject("tables").getJSONObject("receipts").getJSONArray("columns").length())
        val before = upgraded.toString(); OfflineBackupCompatibility.upgradeSnapshot(upgraded, 35); assertEquals(before, upgraded.toString())
        assertFalse(OfflineBackupCompatibility.accepts(33, 35)); assertTrue(OfflineBackupCompatibility.accepts(34, 35))
        assertTrue(OfflineBackupCompatibility.accepts(35, 35)); assertFalse(OfflineBackupCompatibility.accepts(36, 35))
    }

    @Test fun restoredTenantContactNeverReplacesTheOneOnTheDevice() {
        val prefs = PersistentPreferenceInventory.open(context, "tenant_history_prefs")
        fun entry(phone: String, mail: String) = JSONArray().put(JSONObject().put("id", 1).put("tenantName", "Muster").put("startDate", "2024-01-01").put("endDate", "")
            .put("kaltmiete", 500).put("nebenkosten", 0).put("sonstige", 0).put("telefon", phone).put("email", mail)).toString()
        prefs.edit().putString("history_v2_haus_we-1", entry("0731 1", "alt@example.org")).commit()
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(context, it) }
        prefs.edit().putString("history_v2_haus_we-1", entry("0731 2", "")).commit()
        repeat(2) { PersistentPreferenceInventory.restorePayload(context, payload, RestoreMode.MERGE) }
        val result = JSONArray(prefs.getString("history_v2_haus_we-1", null)).getJSONObject(0)
        assertEquals("0731 2", result.getString("telefon")); assertEquals("alt@example.org", result.getString("email"))
        prefs.edit().clear().commit()
    }
}

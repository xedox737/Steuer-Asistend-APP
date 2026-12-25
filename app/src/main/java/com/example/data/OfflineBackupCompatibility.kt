package com.example.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Vollsicherungen älterer App-Versionen bleiben lesbar: Spalten, die seitdem nur ergänzt wurden,
 * bekommen beim Einlesen denselben leeren Wert wie bei der Datenbank-Migration.
 * Neuere Sicherungen und jede andere Abweichung werden weiter abgelehnt.
 */
internal object OfflineBackupCompatibility {
    const val OLDEST_DATABASE_VERSION = 34

    /** Eine nachträglich ergänzte Spalte; [default] ist zugleich der Wert der Migration. */
    data class AddedColumn(val sinceVersion: Int, val table: String, val name: String, val default: Any) {
        val migrationSql: String get() = "ALTER TABLE $table ADD COLUMN $name " + when (default) {
            is Long -> "INTEGER NOT NULL DEFAULT $default"
            is Double -> "REAL NOT NULL DEFAULT $default"
            else -> "TEXT NOT NULL DEFAULT ''"
        }
    }

    private fun columns(version: Int, table: String, vararg columns: Pair<String, Any>) =
        columns.map { (name, default) -> AddedColumn(version, table, name, default) }

    /** Reihenfolge wie in den Entitäten; dort stehen neue Felder immer am Ende. */
    val addedColumns: List<AddedColumn> =
        columns(35, "loans", "darlehensnummer" to "", "abbuchungskonto" to "", "faelligkeitstag" to 0L, "ersteRate" to "",
            "sondertilgungProJahr" to 0.0, "sondertilgungGeleistet" to 0.0, "sondertilgungJahr" to 0L,
            "sondertilgungGeplant" to 0.0, "sondertilgungGeplantAm" to "") +
        columns(35, "property_metadata", "geschosse" to "", "stellplaetze" to 0L, "heizung" to "", "energieausweisBis" to "",
            "heizungswartungAm" to "", "amtsgericht" to "", "grundbuchblatt" to "", "flurstueck" to "", "aktenzeichenFinanzamt" to "",
            "grundsteuerProJahr" to 0.0, "gebaeudeversicherung" to "", "versicherungsnummer" to "", "verwaltung" to "",
            "hausmeister" to "", "notfallHeizung" to "")

    fun accepts(archiveVersion: Long, currentVersion: Int): Boolean =
        archiveVersion in OLDEST_DATABASE_VERSION.toLong()..currentVersion.toLong()

    /** Spalten, die eine Sicherung dieser Version noch nicht kennen kann. */
    fun missingColumns(table: String, archiveVersion: Long): List<AddedColumn> =
        addedColumns.filter { it.table == table && it.sinceVersion > archiveVersion }

    /** Ergänzt eine geprüfte ältere Sicherung im ersten Dateiformat; unveränderte Werte bleiben, wie sie sind. */
    fun upgradeSnapshot(root: JSONObject, currentVersion: Int) {
        val version = root.getLong("databaseVersion")
        val tables = root.getJSONObject("tables")
        addedColumns.filter { it.sinceVersion > version }.groupBy { it.table }.forEach { (name, added) ->
            val table = tables.optJSONObject(name) ?: return@forEach
            val columns = table.getJSONArray("columns"); val rows = table.getJSONArray("rows")
            val width = columns.length()
            // Kennt die Sicherung eine der Spalten schon, passt ihre Versionsangabe nicht zum Inhalt.
            if ((0 until width).any { index -> added.any { it.name == columns.getString(index) } })
                throw OfflineBackupValidationException("Die Version der Sicherung passt nicht zu ihrem Inhalt.")
            added.forEach { columns.put(it.name) }
            for (index in 0 until rows.length()) {
                val row: JSONArray = rows.getJSONArray(index)
                if (row.length() == width) added.forEach { row.put(it.default) }
            }
        }
        root.put("databaseVersion", currentVersion)
    }
}

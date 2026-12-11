package com.example.data

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteStatement

/**
 * Row-for-row transfer between two SQLite connections with explicit value bindings.
 *
 * Restore must never run `ATTACH DATABASE` on the live Room connection. Android's
 * `SQLiteDatabase.executeSql` disables write-ahead logging for the entire connection pool on the
 * first ATTACH (`STATEMENT_ATTACH` sets `mHasAttachedDbsLocked`), replaces the primary connection
 * and refuses to enable WAL again for the lifetime of that instance. That drops Room's
 * connection-local TEMP table `room_table_modification_log` and leaves the database in TRUNCATE
 * journal mode, so the next Room Flow collection fails with
 * "no such table: room_table_modification_log".
 */
internal object OfflineRestoreRowTransfer {
    /** Read-only view on one SQLite connection, so framework and SupportSQLite sources stay uniform. */
    fun interface Source {
        fun query(sql: String, args: Array<out Any?>?): Cursor
    }

    fun of(database: SupportSQLiteDatabase): Source = Source { sql, args ->
        if (args == null) database.query(sql) else database.query(sql, args)
    }

    /** Read-only sources only bind table names; the framework query API accepts text arguments. */
    fun of(database: android.database.sqlite.SQLiteDatabase): Source = Source { sql, args ->
        database.rawQuery(sql, args?.map { it.toString() }?.toTypedArray())
    }

    private fun columns(source: Source, table: String): List<String> =
        source.query("PRAGMA table_info(`$table`)", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }

    private fun primaryKey(source: Source, table: String): List<String> =
        source.query("PRAGMA table_info(`$table`)", null).use { cursor ->
            val keyed = mutableListOf<Pair<Int, String>>()
            while (cursor.moveToNext()) {
                val ordinal = cursor.getInt(5)
                if (ordinal > 0) keyed += ordinal to cursor.getString(1)
            }
            keyed.sortedBy { it.first }.map { it.second }
        }

    /** Copies every row of the already-empty target table and returns the copied row count. */
    fun copy(source: Source, target: SupportSQLiteDatabase, table: String): Long {
        val columns = columns(source, table)
        require(columns.isNotEmpty() && columns == columns(of(target), table)) {
            "Die Spalten der Tabelle $table stimmen nicht überein."
        }
        val names = columns.joinToString(", ") { "`$it`" }
        val statement = target.compileStatement(
            "INSERT INTO main.`$table` ($names) VALUES (${columns.joinToString(", ") { "?" }})"
        )
        var rows = 0L
        try {
            source.query("SELECT $names FROM `$table`", null).use { cursor ->
                require(cursor.columnCount == columns.size)
                while (cursor.moveToNext()) {
                    statement.clearBindings()
                    columns.indices.forEach { bind(statement, it + 1, cursor, it) }
                    statement.executeInsert()
                    rows++
                }
            }
        } finally { statement.close() }
        return rows
    }

    /** Proves that both connections hold the same rows, values and primary-key order. */
    fun requireIdentical(source: Source, target: SupportSQLiteDatabase, table: String, expected: Long? = null) {
        val columns = columns(of(target), table)
        require(columns.isNotEmpty())
        val key = primaryKey(of(target), table)
        val order = if (key.isEmpty()) "rowid" else key.joinToString(", ") { "`$it`" }
        val names = columns.joinToString(", ") { "`$it`" }
        val sql = "SELECT $names FROM `$table` ORDER BY $order"
        var rows = 0L
        source.query(sql, null).use { left ->
            target.query(sql).use { right ->
                require(left.columnCount == columns.size && right.columnCount == columns.size)
                while (true) {
                    val present = left.moveToNext()
                    require(present == right.moveToNext()) { "Die Zeilenzahl der Tabelle $table weicht ab." }
                    if (!present) break
                    for (index in columns.indices) requireSame(left, right, index, table)
                    rows++
                }
            }
        }
        require(expected == null || rows == expected) { "Die Zeilenzahl der Tabelle $table weicht ab." }
    }

    /** Keeps AUTOINCREMENT counters identical so restored IDs cannot collide with later inserts. */
    fun copySequence(source: Source, target: SupportSQLiteDatabase, table: String) {
        target.execSQL("DELETE FROM main.sqlite_sequence WHERE name = ?", arrayOf(table))
        source.query("SELECT name, seq FROM sqlite_sequence WHERE name = ?", arrayOf(table)).use { cursor ->
            if (cursor.moveToNext()) {
                target.execSQL("INSERT INTO main.sqlite_sequence (name, seq) VALUES (?, ?)",
                    arrayOf(cursor.getString(0), cursor.getLong(1)))
                require(!cursor.moveToNext())
            }
        }
    }

    fun requireSequence(source: Source, target: SupportSQLiteDatabase, table: String) {
        fun read(database: Source): List<Pair<String, Long>> =
            database.query("SELECT name, seq FROM sqlite_sequence WHERE name = ?", arrayOf(table)).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getLong(1)) }
            }
        require(read(source) == read(of(target))) { "Der Zählerstand der Tabelle $table weicht ab." }
    }

    /** Replaces every AUTOINCREMENT counter, as a complete rollback copy requires. */
    fun copySequences(source: Source, target: SupportSQLiteDatabase) {
        target.execSQL("DELETE FROM main.sqlite_sequence")
        source.query("SELECT name, seq FROM sqlite_sequence", null).use { cursor ->
            while (cursor.moveToNext()) {
                target.execSQL("INSERT INTO main.sqlite_sequence (name, seq) VALUES (?, ?)",
                    arrayOf(cursor.getString(0), cursor.getLong(1)))
            }
        }
    }

    fun requireSequences(source: Source, target: SupportSQLiteDatabase) {
        fun read(database: Source): List<Pair<String, Long>> =
            database.query("SELECT name, seq FROM sqlite_sequence ORDER BY name", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getLong(1)) }
            }
        require(read(source) == read(of(target))) { "Die Zählerstände der Datenbank weichen ab." }
    }

    private fun requireSame(left: Cursor, right: Cursor, index: Int, table: String) {
        val type = left.getType(index)
        require(type == right.getType(index)) { "Der Spaltentyp in Tabelle $table weicht ab." }
        val same = when (type) {
            Cursor.FIELD_TYPE_NULL -> true
            Cursor.FIELD_TYPE_INTEGER -> left.getLong(index) == right.getLong(index)
            Cursor.FIELD_TYPE_FLOAT -> left.getDouble(index) == right.getDouble(index)
            Cursor.FIELD_TYPE_STRING -> left.getString(index) == right.getString(index)
            Cursor.FIELD_TYPE_BLOB -> left.getBlob(index).contentEquals(right.getBlob(index))
            else -> false
        }
        require(same) { "Der Inhalt der Tabelle $table weicht ab." }
    }

    private fun bind(statement: SupportSQLiteStatement, index: Int, cursor: Cursor, column: Int) {
        when (cursor.getType(column)) {
            Cursor.FIELD_TYPE_NULL -> statement.bindNull(index)
            Cursor.FIELD_TYPE_INTEGER -> statement.bindLong(index, cursor.getLong(column))
            Cursor.FIELD_TYPE_FLOAT -> statement.bindDouble(index, cursor.getDouble(column))
            Cursor.FIELD_TYPE_STRING -> statement.bindString(index, cursor.getString(column))
            Cursor.FIELD_TYPE_BLOB -> statement.bindBlob(index, cursor.getBlob(column))
            else -> throw OfflineBackupValidationException("Ein Datenwert konnte nicht übertragen werden.")
        }
    }
}

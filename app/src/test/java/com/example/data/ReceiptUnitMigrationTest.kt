package com.example.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReceiptUnitMigrationTest {
    @Test
    fun migration33To34PreservesReceiptsAndAddsUnitId() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(33) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "CREATE TABLE receipts (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "aussteller TEXT NOT NULL, " +
                    "propertyId TEXT NOT NULL DEFAULT 'property-1')"
            )
            db.execSQL("INSERT INTO receipts(aussteller) VALUES ('Bestandsbeleg')")

            MIGRATION_33_34.migrate(db)

            db.query("SELECT aussteller, unitId FROM receipts").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Bestandsbeleg", cursor.getString(0))
                assertEquals("", cursor.getString(1))
            }

            val indexes = mutableSetOf<String>()
            db.query("PRAGMA index_list('receipts')").use { cursor ->
                val nameColumn = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) indexes += cursor.getString(nameColumn)
            }
            assertTrue(indexes.contains("index_receipts_unitId"))
        }
    }
}

package com.example.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SingleRecordLookupTest {
    private fun withDatabase(block: suspend (AppDatabase) -> Unit) = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try { block(db) } finally { db.close() }
    }

    @Test fun lookupPreservesInactiveLoanAndProperty() = withDatabase { db ->
        val dao = db.loanDao()
        val loan = Loan(id = 7, aktiv = false, propertyId = "A")
        dao.upsertLoan(loan)
        dao.upsertLoan(loan.copy(id = 8, aktiv = true, propertyId = "B"))
        assertEquals(loan, dao.getLoanById(7))
        assertNull(dao.getLoanById(9))
    }

    @Test fun renovationRequiresExactlyOneActiveReceiptAcrossProperties() = withDatabase { db ->
        val dao = db.receiptDao()
        val receipt = Receipt(1, "Firma", "2026-01-01", "", 15.0, "", "", "", "",
            internalId = "shared", propertyId = "A", unitId = "A1")
        dao.insertReceipt(receipt.copy(id = 2, deletionStatus = "DELETED"))
        dao.insertReceipt(receipt.copy(id = 3, internalId = "other"))
        assertNull(dao.getActiveCandidates("shared").singleOrNull())
        dao.insertReceipt(receipt)
        assertEquals(receipt, dao.getActiveCandidates("shared").singleOrNull())
        dao.insertReceipt(receipt.copy(id = 4, propertyId = "B", deletionStatus = ""))
        dao.insertReceipt(receipt.copy(id = 5, propertyId = "C"))
        assertEquals(2, dao.getActiveCandidates("shared").size)
        assertNull(dao.getActiveCandidates("shared").singleOrNull())
    }
}

package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankTransactionSplitInvariantTest {

    private fun tx(amount: Double = 1000.0, status: String = BankReconciliationStatus.OPEN) =
        BankTransaction(transactionId = "tx-1", accountId = "acc", bookingDate = "2026-09-10", amount = amount, reconciliationStatus = status)

    private fun link(amount: Double, txId: String = "tx-1", status: String = BankLinkStatus.CONFIRMED) =
        BankReceiptLink(linkId = "link-$amount", transactionId = txId, receiptId = 1, allocatedAmount = amount, status = status)

    private fun assignment(amount: Double, txId: String = "tx-1", status: String = BankRentAssignmentStatus.CONFIRMED) =
        BankRentAssignment(
            assignmentId = "assignment-$amount",
            transactionId = txId,
            propertyId = "p1",
            unitId = "u1",
            rentMonth = "2026-09",
            tenantReference = "tenant",
            allocatedAmount = amount,
            paymentType = BankSplitPaymentType.RENT,
            status = status,
            createdAt = "now",
            updatedAt = "now"
        )

    @Test
    fun allocatedAmountSumsOnlyConfirmedEntriesForSameTransaction() {
        val transaction = tx(1000.0)
        val links = listOf(link(300.0), link(100.0, status = "REVIEW"), link(50.0, txId = "other"))
        val assignments = listOf(assignment(200.0), assignment(50.0, status = BankRentAssignmentStatus.REVIEW), assignment(25.0, txId = "other"))

        val allocated = BankTransactionSplitPolicy.allocatedAmount(transaction.transactionId, links, assignments)

        assertEquals(500.0, allocated, 0.001)
    }

    @Test
    fun remainingAmountNeverExceedsOriginalAmount() {
        val transaction = tx(1000.0)
        val links = listOf(link(1200.0))

        val remaining = BankTransactionSplitPolicy.remainingAmount(transaction, links, emptyList())

        assertEquals(0.0, remaining, 0.001)
    }

    @Test
    fun statusForDistinguishesOpenPartialAndMatched() {
        val transaction = tx(1000.0)
        assertEquals(BankReconciliationStatus.OPEN, BankTransactionSplitPolicy.statusFor(transaction, emptyList(), emptyList()))
        assertEquals(BankReconciliationStatus.PARTIAL, BankTransactionSplitPolicy.statusFor(transaction, listOf(link(400.0)), emptyList()))
        assertEquals(BankReconciliationStatus.MATCHED, BankTransactionSplitPolicy.statusFor(transaction, listOf(link(1000.0)), emptyList()))
    }

    @Test
    fun previewRejectsOverAllocation() {
        val transaction = tx(1000.0)
        val positions = listOf(BankManualSplitPosition("tx-1", 600.0, BankSplitPaymentType.RENT, "p1", "u1", "tenant", "2026-09"))

        val preview = BankTransactionSplitPolicy.preview(transaction, listOf(link(500.0)), emptyList(), positions)

        assertFalse(preview.valid)
        assertTrue(preview.message.contains("überschreiten"))
    }

    @Test
    fun previewAllowsExactRemainingAllocation() {
        val transaction = tx(1000.0)
        val positions = listOf(BankManualSplitPosition("tx-1", 500.0, BankSplitPaymentType.RENT, "p1", "u1", "tenant", "2026-09"))

        val preview = BankTransactionSplitPolicy.preview(transaction, listOf(link(500.0)), emptyList(), positions)

        assertTrue(preview.valid)
        assertEquals(0.0, preview.remainingAmount, 0.001)
        assertEquals(BankReconciliationStatus.MATCHED, preview.statusAfter)
    }

    @Test
    fun validatePositionRejectsNonPositiveAndUnknownTypes() {
        val transaction = tx(1000.0)
        assertFalse(BankTransactionSplitPolicy.validatePosition(transaction, BankManualSplitPosition("tx-1", 0.0, BankSplitPaymentType.RENT, "p1", "u1")).allowed)
        assertFalse(BankTransactionSplitPolicy.validatePosition(transaction, BankManualSplitPosition("tx-1", 10.0, "UNKNOWN", "p1", "u1")).allowed)
        assertFalse(BankTransactionSplitPolicy.validatePosition(transaction, BankManualSplitPosition("other", 10.0, BankSplitPaymentType.RENT, "p1", "u1")).allowed)
    }

    @Test
    fun allocationPolicyGuardsTransactionAndReceiptLimits() {
        val transaction = tx(1000.0)
        val receipt = Receipt(id = 1, aussteller = "Vendor", datum = "2026-09-09", uhrzeit = "", bruttobetrag = 300.0, hauptkategorie = "Kosten", unterkategorie = "Test", kontoNr = "", beschreibung = "Synthetic", internalId = "r1", propertyId = "p1")

        val tooLargeForTransaction = BankAllocationPolicy.guardAllocation(transaction, receipt, 1100.0, emptyList())
        val tooLargeForReceipt = BankAllocationPolicy.guardAllocation(transaction, receipt, 400.0, emptyList())

        assertFalse(tooLargeForTransaction.allowed)
        assertFalse(tooLargeForReceipt.allowed)
    }
}

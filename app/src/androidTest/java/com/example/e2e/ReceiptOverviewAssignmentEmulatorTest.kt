package com.example.e2e

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.BankAccount
import com.example.data.BankReceiptLink
import com.example.data.BankTransaction
import com.example.ui.AppScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptOverviewAssignmentEmulatorTest : EmulatorTestSupport() {
    @Test fun persistedAssignmentAppearsInEveryOverviewAndDisappearsAfterUnlink() {
        val property = seedProperty("receipt-status-property", "Testobjekt")
        val receipt = expense(1881, 119.0, property.propertyId, "2026-10-01")
        val link = BankReceiptLink("receipt-status-link", "receipt-status-tx", receipt.id, receipt.internalId, 119.0)
        runBlocking(Dispatchers.IO) {
            db.receiptDao().insertReceipt(receipt)
            db.bankDao().upsertAccount(BankAccount("receipt-status-account", "Synthetisches Konto"))
            db.bankDao().upsertTransaction(BankTransaction(link.transactionId, "receipt-status-account", "2026-10-02", amount = -119.0))
            db.bankDao().upsertLink(link)
        }
        val model = vm
        ui.waitUntil(10_000) { model.receipts.value.size == 1 && model.bankReceiptLinks.value.size == 1 }
        clickTab(AppScreen.RECEIPTS_LIST)
        showAssignment()
        chooseView("Raster")
        showAssignment()
        chooseView("Tabelle")
        showAssignment()
        chooseView("Liste")
        scenario.recreate()
        showAssignment()
        capture("receipt-overview-assigned")
        ui.runOnIdle { vm.removeBankReceiptLink(link.linkId) }
        ui.waitUntil(10_000) { vm.bankReceiptLinks.value.isEmpty() }
        assignedBadge().assertDoesNotExist()
        overview().performScrollToNode(hasTestTag("receipt_item_${receipt.id}"))
        ui.onNodeWithTag("receipt_item_${receipt.id}").assertIsDisplayed()
        runBlocking(Dispatchers.IO) {
            assertEquals(receipt, db.receiptDao().getReceiptById(receipt.id))
        }
    }

    // Die Liste nennt die Bankbuchung, Raster und Tabelle zeigen die Marke.
    private val assigned = hasText("Bankbuchung") or hasText("Zugeordnet")
    private fun assignedBadge() = ui.onNode(assigned, useUnmergedTree = true)

    private fun overview() = ui.onNode(hasTestTag("receipts_list") or hasTestTag("receipts_grid") or hasTestTag("receipts_table"))

    private fun chooseView(name: String) {
        overview().performScrollToNode(hasTestTag("receipts_filter"))
        if (ui.onAllNodesWithTag("receipts_filter_panel").fetchSemanticsNodes().isEmpty()) ui.onNodeWithTag("receipts_filter").performClick()
        ui.onNodeWithText(name).performClick()
    }

    private fun showAssignment() {
        overview().performScrollToNode(assigned)
        assignedBadge().assertIsDisplayed()
    }
}

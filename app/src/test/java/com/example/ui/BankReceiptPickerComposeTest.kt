package com.example.ui

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import com.example.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** „Beleg wählen“ in der echten Bankseite: Der Vergleich mit vielen Belegen darf nie auf dem Hauptthread laufen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class BankReceiptPickerComposeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var database: AppDatabase
    private val models = ViewModelStore()
    private val instance = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
    private var previousDatabase: AppDatabase? = null

    @Before fun setUp() {
        val app = ui.activity.application as Application
        PersistentPreferenceInventory.stores.forEach { app.getSharedPreferences(it.name, 0).edit().clear().commit() }
        app.getSharedPreferences("google_drive_prefs", 0).edit().putBoolean("user_disconnected", true).commit()
        previousDatabase = instance.get(null) as AppDatabase?
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        instance.set(null, database)
    }

    @After fun tearDown() {
        ui.runOnUiThread { models.clear() }
        instance.set(null, previousDatabase)
        if (::database.isInitialized) database.close()
    }

    @Test fun pickerKeeps1250MatchesOffMainAndPreservesAllIds() = exercise(1_250)
    @Test fun pickerKeeps5000MatchesOffMainAndPreservesAllIds() = exercise(5_000)

    private fun exercise(count: Int) {
        val transaction = BankTransaction("picker-payment", "picker-account", "2026-10-08", amount = -100.0, counterparty = "Picker Merchant",
            purpose = "Picker Repair", bankReference = "PICKER-1", propertyId = "picker-property", unitId = "picker-unit", importRunId = "picker-import")
        val receipts = (0 until count).map { index ->
            Receipt(30_000 + index, "Picker Merchant R${index.toString().padStart(5, '0')}", "2026-10-08", "", 100.0 + index % 40,
                "Instandhaltung", "Reparatur", "4800", "Picker Repair $index",
                internalId = "picker-receipt-$index", propertyId = "picker-property", unitId = "picker-unit")
        }
        val links = listOf(BankReceiptLink("picker-existing-link", transaction.transactionId, receipts.last().id, receipts.last().internalId, 25.0))
        runBlocking(Dispatchers.IO) {
            database.bankDao().upsertAccount(BankAccount("picker-account", "Picker synthetic account"))
            database.bankDao().upsertTransaction(transaction)
            receipts.forEach { database.receiptDao().insertReceipt(it) }
            links.forEach { database.bankDao().upsertLink(it) }
        }
        val before = snapshot()
        // Unabhängig nachgerechnet: zulässige Belege, nach Punkten geordnet, höchstens 30.
        val expected = runBlocking(Dispatchers.Default) {
            receipts.filter { BankLinkPolicy.propose(transaction, it, links).allowed }
                .map { BankReceiptMatcher.score(transaction, it) }.sortedByDescending { it.score }.take(30)
        }
        val receiptById = receipts.associateBy { it.id }
        val guardedReceipts = MatcherThreadGuardList(receipts)
        lateinit var model: ReceiptViewModel
        ui.runOnUiThread {
            model = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(ui.activity.application))[ReceiptViewModel::class.java]
            // Test-only source seam: identical persisted values; guards inspect the stack once per iteration.
            replaceFlow(model, "receipts", guardedReceipts)
        }
        ui.setContent { MaterialTheme { BankScreen(model) } }
        ui.waitUntil(10_000) { model.bankReceiptLinks.value == links }
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("bank_row_picker-payment").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("bank_row_picker-payment").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("bank_detail_pick_receipt").fetchSemanticsNodes().isNotEmpty() }
        guardedReceipts.matchingIterations.set(0)
        ui.onNodeWithTag("bank_detail_pick_receipt").performScrollTo().performClick()
        // Native Robolectric does not settle this wrap-content text-input dialog.
        // Match the bounded device window setup in RentOverviewComposeTest.
        ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            val density = ui.activity.resources.displayMetrics.density
            dialog.window!!.setLayout((360 * density).toInt(), (700 * density).toInt())
        }
        fun name(match: BankMatchSuggestion) = receiptById.getValue(match.receiptId).aussteller
        fun inDialog(text: String) = ui.onNode(hasText(text) and hasAnyAncestor(isDialog()))
        ui.waitUntil(10_000) { ui.onAllNodes(hasText(name(expected.first())) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty() }
        val list = ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog()))
        list.performScrollToIndex(0); inDialog(name(expected.first())).assertIsDisplayed()
        list.performScrollToIndex(expected.lastIndex); inDialog(name(expected.last())).assertIsDisplayed()
        val matched = guardedReceipts.matchingIterations.get()
        assertTrue("Der Vergleich muss gelaufen sein", matched >= 1)
        ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement(name(expected.first())); ui.waitForIdle()
        inDialog(name(expected.last())).assertDoesNotExist()
        assertEquals("Die Suche darf den Vergleich nicht wiederholen", matched, guardedReceipts.matchingIterations.get())
        ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick()
        assertEquals("Vergleichen und Blättern erhalten jedes gespeicherte Feld und jede ID", before, snapshot())
    }

    private fun <T> replaceFlow(model: ReceiptViewModel, name: String, values: List<T>) {
        ReceiptViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }
            .set(model, MutableStateFlow(values))
    }

    private class MatcherThreadGuardList<T>(private val values: List<T>) : AbstractList<T>() {
        val matchingIterations = java.util.concurrent.atomic.AtomicInteger()
        override val size: Int get() = values.size
        override fun get(index: Int): T = values[index]
        override fun iterator(): Iterator<T> { checkMatchingThread(); return values.iterator() }
        override fun listIterator(): ListIterator<T> { checkMatchingThread(); return values.listIterator() }
        override fun listIterator(index: Int): ListIterator<T> { checkMatchingThread(); return values.listIterator(index) }
        private fun checkMatchingThread() {
            if (Throwable().stackTrace.any { it.className.startsWith(BankReceiptMatcher::class.java.name) }) {
                check(Looper.myLooper() != Looper.getMainLooper()) {
                    "BankReceiptMatcher must consume large inputs on a worker, never on Android's main thread"
                }
                matchingIterations.incrementAndGet()
            }
        }
    }

    private data class Snapshot(val transactions: List<BankTransaction>, val receipts: List<Receipt>, val links: List<BankReceiptLink>)
    private fun snapshot() = runBlocking(Dispatchers.IO) {
        Snapshot(database.bankDao().getAllTransactions(), database.receiptDao().getAllReceiptsIncludingDeletedList().sortedBy { it.id },
            database.bankDao().getAllLinks())
    }
}

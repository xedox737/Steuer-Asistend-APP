package com.example.ui

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.MainActivity
import com.example.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class PrimaryNavigationComposeTest {
    @get:Rule(order = 0) val applicationIsolation = IsolatedAndroidApplicationRule()
    // The Application is recreated for each Robolectric method. Its Room observers
    // must use that same Application, not the previous method's static database.
    @get:Rule(order = 1) val databaseIsolation = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val fixture = object : ExternalResource() {
        override fun before() = seedDatabase()
    }
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val fixtureContext get() = vm.getApplication<Application>()
    private lateinit var db: AppDatabase
    private val propertyId = "primary-property"
    private lateinit var storedUnits: List<WohneinheitStatus>
    private lateinit var storedReceipt: Receipt
    private lateinit var storedDocument: ManagedDocument
    private lateinit var storedTransaction: BankTransaction
    private lateinit var preferenceSnapshot: Map<String, Map<String, *>>
    private val prefs = listOf("wohneinheiten_prefs", "rent_plan_prefs", "tenant_history_prefs", "google_drive_prefs")

    // Seed before Activity/ViewModel observers start. Clearing an observed database
    // races its initial query/invalidation; the per-method rule owns teardown instead.
    private fun seedDatabase() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        db = AppDatabase.getDatabase(application, CoroutineScope(Dispatchers.IO))
        prefs.forEach { application.getSharedPreferences(it, 0).edit().clear().commit() }
        runBlocking(Dispatchers.IO) {
            db.propertyDao().insertPropertyMetadata(PropertyMetadata(id = 84, propertyId = propertyId,
                name = "Primärnavigation Haus", wohneinheiten = "WE 1"))
            storedReceipt = Receipt(id = 980, aussteller = "Primär-Beleg", datum = "2026-10-01", uhrzeit = "",
                bruttobetrag = 750.0, hauptkategorie = "Miete, Nebenkosten & Kaution", unterkategorie = "Kaltmiete",
                kontoNr = "8100", beschreibung = "Navigation", internalId = "primary-receipt", propertyId = propertyId)
            db.receiptDao().insertReceipt(storedReceipt)
            db.bankDao().upsertAccount(BankAccount("primary-account", "Testkonto"))
            storedTransaction = BankTransaction("primary-transaction", "primary-account", "2026-10-01",
                amount = 750.0, counterparty = "Primär-Buchung", purpose = "Miete")
            db.bankDao().upsertTransaction(storedTransaction)
            val file = File(application.filesDir, "managed_documents/primary-document.txt").apply { parentFile!!.mkdirs(); writeText("Erhaltene Unterlage") }
            storedDocument = ManagedDocument(documentId = "primary-document", propertyId = propertyId,
                title = "Primär-Dokument", originalFilename = file.name, storedFilename = file.name,
                mimeType = "text/plain", localUri = com.example.data.LocalOriginalPath.store(application, file), ocrText = "Erhaltene Unterlage")
            db.managedDocumentDao().upsert(storedDocument)
        }
    }

    @Before fun seed() {
        ui.waitUntilAndroidState(10000) { vm.properties.value.any { it.propertyId == propertyId } && vm.receipts.value.any { it.id == 980 } }
        ui.runOnIdle { vm.selectProperty(propertyId) }
        ui.waitUntilAndroidState(10000) { vm.propertyMetadata.value?.propertyId == propertyId && vm.wohneinheitenStatus.value.isNotEmpty() }
        ui.runOnIdle {
            val unit = vm.wohneinheitenStatus.value.single().copy(status = "Vermietet", mieter = "Primär-Mieter",
                kaltmiete = 600.0, mietvertragsstart = "2026-01-01")
            vm.updateWohneinheit(unit)
            PropertyUnitScopedData.setRentValues(fixtureContext, propertyId, unit, 150.0, 0.0)
            TenantHistoryStore.ensureCurrentPeriod(fixtureContext, unit, 150.0, 0.0, propertyId)
        }
        ui.waitForIdle()
        storedUnits = vm.wohneinheitenStatus.value.toList()
        preferenceSnapshot = prefs.associateWith { fixtureContext.getSharedPreferences(it, 0).all.toMap() }
    }

    @Test fun createTwentyFiveUnitsThroughViewModelKeepsAllIdsAndAreas() {
        val newId = "bulk-25-property"
        val units = (1..25).map { number ->
            WohneinheitStatus(
                name = "WE ${number.toString().padStart(2, '0')}",
                label = "Lage $number",
                status = "Leerstand",
                mieter = "",
                kaltmiete = 0.0,
                wohnflaeche = number + 50.5,
                unitId = java.util.UUID.randomUUID().toString()
            )
        }
        val property = PropertyMetadata(propertyId = newId, name = "Testhaus 25 Einheiten",
            wohneinheiten = units.joinToString(", ") { it.name })
        ui.runOnIdle { vm.createProperty(property, units) }
        ui.waitUntilAndroidState(15000) { vm.properties.value.any { it.propertyId == newId } }
        ui.waitUntilAndroidState(15000) {
            vm.properties.value.firstOrNull { it.propertyId == newId }?.let { saved ->
                val restored = vm.getWohneinheitenForProperty(saved)
                restored.size == 25 && restored.map { it.unitId } == units.map { it.unitId }
            } == true
        }
        ui.waitForIdle()
        val stored = vm.properties.value.single { it.propertyId == newId }
        val loaded = vm.getWohneinheitenForProperty(stored)
        assertEquals(25, loaded.size)
        assertEquals(25, loaded.map { it.unitId }.toSet().size)
        assertEquals(units.map { it.unitId }, loaded.map { it.unitId })
        assertEquals(units.map { it.wohnflaeche }, loaded.map { it.wohnflaeche })
        assertEquals(units.map { it.label }, loaded.map { it.label })
    }

    private fun clickTab(destination: AppScreen) {
        ui.onNodeWithTag("nav_item_${destination.name.lowercase()}").performClick()
        ui.waitForIdle()
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun assertRoot(destination: AppScreen) {
        assertEquals(destination, vm.currentScreen.value)
        // Der Zielzustand steht sofort fest, die Oberfläche zeichnet ihn erst danach. Bleibt sie stehen, schlägt der Test weiter fehl.
        ui.waitUntilAndroidState(10_000) {
            ui.onAllNodes(hasTestTag("nav_item_${destination.name.lowercase()}") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        // Beim erneuten Tippen auf den aktiven Bereich ist der Reiter schon gewählt; deshalb auch auf die Seite selbst warten.
        val page = when (destination) {
            AppScreen.DASHBOARD -> hasTestTag("dashboard")
            AppScreen.RECEIPTS_LIST -> hasTestTag("receipt_item_980")
            AppScreen.ADD_RECEIPT -> hasText("Beleg erfassen")
            AppScreen.PROPERTIES -> hasTestTag("properties_overview")
            else -> hasTestTag("more_group_Finanzen")
        }
        ui.waitUntilAndroidState(10_000) { ui.onAllNodes(page).fetchSemanticsNodes().any { it.boundsInRoot.height > 0f } }
        when (destination) {
            AppScreen.DASHBOARD -> ui.onNodeWithTag("dashboard").assertIsDisplayed()
            AppScreen.RECEIPTS_LIST -> {
                ui.onNode(hasTestTag("receipts_list") or hasTestTag("receipts_grid")).assertIsDisplayed()
                ui.onNodeWithTag("receipt_item_980").assertTextContains("Primär-Beleg")
            }
            AppScreen.ADD_RECEIPT -> ui.onNodeWithText("Beleg erfassen").assertExists()
            AppScreen.PROPERTIES -> ui.onNodeWithTag("properties_overview").assertIsDisplayed()
            AppScreen.MORE -> ui.onNodeWithTag("more_group_Finanzen").assertIsDisplayed()
            else -> error("Kein Hauptziel")
        }
        ui.onNodeWithText("ImmoPilot").assertIsDisplayed()
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        PRIMARY_NAVIGATION_SCREENS.forEach {
            val tab = ui.onNodeWithTag("nav_item_${it.name.lowercase()}")
            if (it == destination) tab.assertIsSelected() else tab.assertIsNotSelected()
        }
        ui.onNodeWithText("Buchungsdetails").assertDoesNotExist()
        ui.onNodeWithText("Dokumentdetail").assertDoesNotExist()
        assertNull(vm.selectedReceiptDetailId.value)
    }
    private fun assertDataPreserved() {
        assertEquals(propertyId, vm.propertyMetadata.value?.propertyId)
        assertEquals(storedUnits, vm.wohneinheitenStatus.value)
        assertEquals(storedReceipt, vm.receipts.value.single { it.id == storedReceipt.id })
        assertEquals(storedTransaction, vm.bankTransactions.value.single { it.transactionId == storedTransaction.transactionId })
        runBlocking { assertEquals(storedDocument, db.managedDocumentDao().getById(storedDocument.documentId)) }
        prefs.forEach { assertEquals(it, preferenceSnapshot[it], fixtureContext.getSharedPreferences(it, 0).all) }
    }
    private fun matrix(openSource: () -> Unit) {
        PRIMARY_NAVIGATION_SCREENS.forEach { destination ->
            openSource()
            clickTab(destination)
            assertRoot(destination)
            // The primary switch must never return into the departed child.
            if (destination != AppScreen.DASHBOARD) { back(); assertRoot(AppScreen.DASHBOARD) }
        }
        assertDataPreserved()
    }
    private fun openPropertyUnit() {
        clickTab(AppScreen.PROPERTIES)
        ui.onNodeWithTag("property_card_$propertyId").performScrollTo().performClick()
        ui.onNode(hasText("Einheiten") and hasClickAction()).performScrollTo().performClick()
        ui.onNodeWithText("WE 1", substring = false).performScrollTo().performClick()
        ui.onNodeWithTag("unit_detail_list").assertIsDisplayed()
    }
    private fun clickMore(label: String) {
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_$label"))
        ui.onNodeWithTag("more_item_$label").performClick()
    }
    private fun openMorePage(label: String, content: String) {
        clickTab(AppScreen.MORE)
        clickMore(label)
        // More sub-pages start at their top, so content further down must be scrolled
        // into the LazyColumn's composed window before it can be asserted.
        if (ui.onAllNodesWithTag("more_menu").fetchSemanticsNodes().isNotEmpty()) {
            ui.onNodeWithTag("more_menu").performScrollToNode(hasText(content))
        }
        ui.onNodeWithText(content).assertExists()
    }
    @Test fun propertyUnitToEveryPrimaryRootIncludingActiveProperties() = matrix { openPropertyUnit() }
    @Test fun afaToEveryPrimaryRootIncludingActiveMore() = matrix { openMorePage("AfA Gebäude", "Gebäude abschreiben") }
    @Test fun monitorToEveryPrimaryRootIncludingActiveMore() = matrix { openMorePage("Sanierungs-Monitor", "Sanierung & Prüfung") }
    @Test fun rulesToEveryPrimaryRootIncludingActiveMore() = matrix {
        openMorePage("App-Einstellungen", "KI-Einstellungen")
        ui.onNodeWithTag("settings_row_gehirn").performScrollTo().performClick(); ui.onNodeWithText("Im Gedächtnis suchen").assertExists()
    }
    @Test fun backupToEveryPrimaryRootIncludingActiveMore() = matrix { openMorePage("Backup & Cloud", "Datensicherung") }
    @Test fun receiptDetailToEveryPrimaryRootIncludingActiveReceipts() = matrix {
        clickTab(AppScreen.RECEIPTS_LIST)
        ui.runOnIdle { vm.openReceiptDetail(980) }
        ui.onNodeWithText("Bearbeiten").assertExists()
    }
    @Test fun receiptInlineEditorToEveryPrimaryRoot() = matrix {
        clickTab(AppScreen.RECEIPTS_LIST)
        ui.runOnIdle { vm.openReceiptDetail(980) }
        ui.onNodeWithText("Bearbeiten").performScrollTo().performClick()
        ui.onNodeWithTag("receipt_inline_editor").assertExists()
    }
    @Test fun bankDetailToEveryPrimaryRoot() = matrix {
        clickTab(AppScreen.MORE)
        clickMore("Bank & Kontoauszüge")
        ui.waitUntilAndroidState(10000) { vm.bankTransactions.value.any { it.transactionId == "primary-transaction" } }
        ui.waitUntil(10_000) { ui.onAllNodes(hasText("Primär-Buchung")).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Primär-Buchung").performScrollTo().performClick()
        ui.onNodeWithText("Buchungsdetails").assertExists()
    }
    @Test fun documentDetailToEveryPrimaryRoot() = matrix {
        clickTab(AppScreen.MORE)
        clickMore("Dokumentenakte")
        ui.waitUntilAndroidState(10000) { vm.managedDocuments.value.any { it.documentId == "primary-document" } }
        ui.onNodeWithText("Primär-Dokument").performScrollTo().performClick()
        ui.onNodeWithText("Dokumentdetail").assertExists()
    }
    @Test fun rentOverviewToEveryPrimaryRoot() = matrix {
        clickTab(AppScreen.MORE)
        clickMore("Mieteingänge")
        ui.onNodeWithTag("rent_month").assertIsDisplayed()
        ui.onNodeWithTag("nav_item_more").assertIsSelected()
    }
    @Test fun ledgerToEveryPrimaryRoot() = matrix {
        clickTab(AppScreen.MORE)
        clickMore("Einnahmen & Ausgaben")
        ui.onNodeWithTag("ledger_overview").assertIsDisplayed()
        ui.onNodeWithTag("nav_item_more").assertIsSelected()
    }
    @Test fun datevToEveryPrimaryRoot() = matrix {
        openMorePage("DATEV Export", "DATEV Export")
    }
    @Test fun logbookToEveryPrimaryRoot() = matrix {
        openMorePage("Fahrtenbuch", "Fahrtenbuch")
    }

    @Test fun scanReselectLeavesBankPrefillAndReturnsToFreshScanRoot() {
        ui.runOnIdle { vm.startReceiptFromBankTransaction(storedTransaction) }
        ui.onNode(hasSetTextAction() and hasText("Primär-Buchung")).assertExists()
        clickTab(AppScreen.ADD_RECEIPT)
        assertRoot(AppScreen.ADD_RECEIPT)
        ui.onNode(hasSetTextAction() and hasText("Primär-Buchung")).assertDoesNotExist()
        assertNull(vm.pendingBankTransactionId.value)
        assertEquals(ScanUiState.Idle, vm.scanState.value)
        assertDataPreserved()
    }
    @Test fun repeatedPrimarySwitchesDoNotAccumulateHistory() {
        repeat(3) {
            openPropertyUnit()
            clickTab(AppScreen.PROPERTIES); assertRoot(AppScreen.PROPERTIES)
            clickTab(AppScreen.MORE); assertRoot(AppScreen.MORE)
            clickTab(AppScreen.MORE); assertRoot(AppScreen.MORE)
            clickTab(AppScreen.DASHBOARD); assertRoot(AppScreen.DASHBOARD)
        }
        clickTab(AppScreen.MORE)
        back(); assertRoot(AppScreen.DASHBOARD)
        assertDataPreserved()
    }
    @Test fun primaryResetLeavesSettingsPageAndDoesNotReopenIt() {
        clickTab(AppScreen.MORE)
        clickMore("App-Einstellungen")
        ui.onNodeWithTag("settings_overview").assertIsDisplayed()
        clickTab(AppScreen.MORE); assertRoot(AppScreen.MORE)
        ui.onNodeWithTag("settings_overview").assertDoesNotExist()
        clickTab(AppScreen.PROPERTIES); clickTab(AppScreen.MORE); assertRoot(AppScreen.MORE)
        assertDataPreserved()
    }
    @Test fun localUnitBackStillReturnsToUnitsThenProperty() {
        openPropertyUnit()
        back()
        ui.onNodeWithTag("property_units_overview").assertExists()
        ui.onNodeWithContentDescription("Zurück").performClick()
        ui.onNodeWithTag("property_tasks").assertExists()
        back(); assertRoot(AppScreen.PROPERTIES)
    }
    @Test fun committedSaveFinishesWithoutOverridingANewerPrimaryDestination() {
        ui.runOnUiThread {
            vm.startReceiptFromBankTransaction(storedTransaction)
            vm.saveReceipt("Speichern läuft", "2026-10-01", "", 750.0,
                "Miete, Nebenkosten & Kaution", "Kaltmiete", "8100", "Speichertest", false)
            vm.navigateToPrimaryDestination(AppScreen.PROPERTIES)
        }
        ui.waitUntilAndroidState(10000) { vm.receipts.value.any { it.aussteller == "Speichern läuft" } }
        try {
            ui.waitUntilAndroidState(10000) { vm.bankReceiptLinks.value.any { it.transactionId == storedTransaction.transactionId } }
        } catch (failure: Throwable) {
            runCatching {
                val persisted = runBlocking(Dispatchers.IO) { db.bankDao().getAllLinks() }
                System.err.println("Banklink-Wartebedingung: persisted=$persisted; observed=${vm.bankReceiptLinks.value}; screen=${vm.currentScreen.value}")
            }.onFailure(failure::addSuppressed)
            throw failure
        }
        assertRoot(AppScreen.PROPERTIES)
        assertEquals(propertyId, vm.propertyMetadata.value?.propertyId)
        assertEquals(storedUnits, vm.wohneinheitenStatus.value)
    }

}

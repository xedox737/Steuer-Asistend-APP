package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Belegliste, Seite ohne Treffer und „Beleg prüfen“ in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class ReceiptsComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private fun receipt(id: Int, name: String, amount: Double, date: String, checked: Boolean) = Receipt(id = id, internalId = "b$id", displayId = "BLG-2026-000$id",
        aussteller = name, datum = date, uhrzeit = "", bruttobetrag = amount, hauptkategorie = "Betriebs- / Nebenkosten",
        unterkategorie = "Hauswart/Hausmeister", kontoNr = "4900", beschreibung = "Beschreibung $id", propertyId = "haus-a",
        pruefstatus = if (checked) "GEPRUEFT" else "UNGEPRUEFT", exportStatus = if (checked) "EXPORTBEREIT" else "KI_VORSCHLAG")

    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", wohneinheiten = "WE01"), emptyList()) }
        runBlocking {
            db.receiptDao().insertReceipt(receipt(801, "Handwerkerrechnung", 245.0, "2026-11-18", false))
            db.receiptDao().insertReceipt(receipt(802, "Versicherung", 120.0, "2026-11-10", true))
            db.receiptDao().insertReceipt(receipt(803, "Hausmeisterservice", 85.0, "2026-11-05", true))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 3 && vm.properties.value.any { it.propertyId == "haus-a" } }
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }
        waitFor("receipt_item_801")
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/receipts/$name.png")
    }
    private fun choose(tag: String, option: String) {
        ui.onNodeWithTag(tag).performClick(); waitFor("${tag}_choices")
        ui.onNode(hasText(option) and hasAnyAncestor(hasTestTag("${tag}_choices"))).performClick(); ui.waitForIdle()
        ui.onNodeWithTag("${tag}_choices").assertDoesNotExist()
    }
    private fun top(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun stored(id: Int) = runBlocking { db.receiptDao().getReceiptById(id)!! }

    @Test fun phoneFiltersByReviewStateAndExplainsMissingHits() {
        seed(); capture("handy-liste")
        ui.onNodeWithTag("receipts_status").performClick(); waitFor("receipts_status_choices"); capture("handy-status")
        assertTrue("Auswahl klappt unter dem Feld auf", top("receipts_status_choices") > top("receipts_status"))
        back(); ui.onNodeWithTag("receipts_status_choices").assertDoesNotExist(); assertEquals(AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
        choose("receipts_status", "Zu prüfen")
        ui.onNodeWithTag("receipt_item_801").assertIsDisplayed(); ui.onNodeWithTag("receipt_item_802").assertDoesNotExist()
        choose("receipts_status", "Bestätigt")
        ui.onNodeWithTag("receipt_item_801").assertDoesNotExist(); ui.onNodeWithTag("receipt_item_802").assertIsDisplayed()
        choose("receipts_status", "Zu prüfen")
        ui.onNodeWithTag("search_field").performTextInput("Dachdecker")
        waitFor("receipts_no_hit"); capture("handy-ohne-treffer")
        ui.onNodeWithText("Für „Dachdecker“ unter „Zu prüfen“ gibt es keinen Beleg. Deine Belege sind weiterhin vorhanden.").assertExists()
        ui.onNodeWithText("Filter zurücksetzen").performClick()
        waitFor("receipt_item_803")
        assertEquals(ReceiptReviewFilter.ALL, vm.receiptReviewFilter.value); assertEquals("", vm.searchQuery.value)
        assertEquals(3, vm.receipts.value.size)
    }

    @Test fun confirmingChangesOnlyTheReviewStateAndReturnsToTheList() {
        seed()
        val before = stored(801)
        ui.onNodeWithTag("receipt_item_801").performClick(); waitFor("receipt_review"); capture("handy-pruefen")
        ui.onNodeWithTag("receipt_review_OBJEKT").assert(hasText("Haus A"))
        ui.onNodeWithTag("receipt_review_confirm").performScrollTo().performClick()
        waitFor("receipts_list")
        assertEquals(before.copy(pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT"), stored(801))
        assertEquals("OFFEN", stored(801).freigabestatus)
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Zu prüfen").fetchSemanticsNodes().isEmpty() }
        back(); assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value)
    }

    @Test fun knowledgeAppearsOnReviewAndDetailsAndKnowsThePurchaseDate() {
        seed()
        ui.onNodeWithTag("receipt_item_801").performClick(); waitFor("receipt_review")
        ui.onNodeWithTag("receipt_knowledge").performScrollTo(); ui.onNodeWithText("Reparaturen und Verwaltung gehören nicht dazu.", substring = true).assertExists(); capture("handy-pruefen-wissen")
        back()
        runBlocking { db.receiptDao().insertReceipt(stored(802).copy(hauptkategorie = "Renovierungs- / Reparaturkosten & Investitionen", unterkategorie = "Sanitär")) }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 802 && it.unterkategorie == "Sanitär" } }
        // Ein bestätigter Beleg öffnet die Details, auch wenn zuvor die Prüfseite eines anderen offen war.
        ui.onNodeWithTag("receipt_item_802").performClick(); waitFor("receipt_detail_screen"); waitFor("receipt_knowledge")
        ui.onNodeWithText("In den ersten drei Jahren nach dem Kauf zählt sie für die 15-%-Grenze.", substring = true).assertExists()
        ui.runOnIdle { vm.updatePropertyMetadata(vm.properties.value.single { it.propertyId == "haus-a" }.copy(notariellesKaufdatum = "2025-03-01")) }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Dieser Beleg liegt in den ersten drei Jahren", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("receipt_knowledge").performScrollTo(); capture("handy-details-wissen")
        // Ohne belegten Hinweis zur Kategorie verschwindet die Karte.
        runBlocking { db.receiptDao().insertReceipt(stored(802).copy(hauptkategorie = "Betriebs- / Nebenkosten", unterkategorie = "Winterdienst")) }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("receipt_knowledge").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithTag("receipt_detail_screen").assertExists()
    }

    @Test fun reviewLeadsToEditorAndDetailsAndBackStepByStep() {
        seed()
        ui.onNodeWithTag("receipt_item_801").performClick(); waitFor("receipt_review")
        ui.onNodeWithTag("receipt_review_BETRAG").performScrollTo().performClick(); waitFor("receipt_inline_editor")
        back(); waitFor("receipt_review")
        ui.onNodeWithTag("receipt_review_details").performScrollTo().performClick(); waitFor("receipt_detail_screen")
        ui.onNodeWithTag("receipt_review_open").performScrollTo().performClick(); waitFor("receipt_review")
        back(); waitFor("receipt_detail_screen")
        back(); assertEquals(AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
        ui.onNodeWithTag("receipt_item_802").performClick(); waitFor("receipt_detail_screen")
        ui.onNodeWithTag("receipt_review_open").assertDoesNotExist()
    }

    @Test fun editorMenusOpenBelowTheFieldAndKeepTheirRules() {
        seed()
        runBlocking { db.receiptDao().insertReceipt(stored(801).copy(propertyId = "")) }
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 72, propertyId = "haus-b", name = "Haus B"),
            listOf(com.example.ui.WohneinheitStatus("WE07", "WE07", "Leer", "", 0.0, 40.0, "", "we-7"))) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-b" } && vm.receipts.value.any { it.id == 801 && it.propertyId.isBlank() } }
        ui.onNodeWithTag("receipt_item_801").performClick(); waitFor("receipt_review")
        ui.onNodeWithTag("receipt_review_BETRAG").performScrollTo().performClick(); waitFor("receipt_inline_editor")
        fun open(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); waitFor("${tag}_choices") }
        fun choose(tag: String, option: String) {
            open(tag); ui.onNode(hasText(option) and hasAnyAncestor(hasTestTag("${tag}_choices"))).performScrollTo().performClick(); ui.waitForIdle()
            ui.onNodeWithTag("${tag}_choices").assertDoesNotExist(); ui.onNodeWithTag(tag).assertTextContains(option)
        }
        val category = com.example.ui.ReceiptCategories.mainCategories.last()
        open("edit_receipt_hauptkategorie"); capture("handy-bearbeiten-kategorie")
        back(); ui.onNodeWithTag("edit_receipt_hauptkategorie_choices").assertDoesNotExist(); ui.onNodeWithTag("receipt_inline_editor").assertExists()
        choose("edit_receipt_hauptkategorie", category)
        ui.onNodeWithTag("edit_receipt_unterkategorie").assertTextContains(com.example.ui.ReceiptCategories.subCategoriesMap.getValue(category).first())
        ui.onNodeWithTag("edit_receipt_property").performScrollTo().assertTextContains("Nicht zugeordnet")
        choose("edit_receipt_property", "Haus B"); choose("edit_receipt_wohneinheit_dropdown", "WE07"); capture("handy-bearbeiten-einheit")
        // Beim Wechsel der Immobilie darf keine fremde Einheit übrig bleiben.
        choose("edit_receipt_property", "Haus A"); ui.onNodeWithTag("edit_receipt_wohneinheit_dropdown").assertTextContains("Gesamtobjekt / Allgemein")
    }

    @Test fun openStepsLeadFromCategoryToDatevReleaseAndThenDisappear() {
        seed()
        runBlocking { db.receiptDao().insertReceipt(stored(803).copy(hauptkategorie = "", unterkategorie = "", kontoNr = "", bruttobetrag = -61.57, zahlungsart = "Girocard/EC")) }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 803 && it.hauptkategorie.isBlank() } }
        ui.onNodeWithTag("receipt_item_803").performClick(); waitFor("receipt_open_steps"); capture("handy-details-offen")
        ui.onNodeWithText("Noch 2 Dinge offen").assertExists()
        ui.onNodeWithTag("receipt_fact_category").performScrollTo().assert(hasText("Fehlt noch"))
        // Ohne Kategorie gibt es keine Freigabe.
        ui.onNodeWithTag("receipt_step_datev").performScrollTo().assertIsNotEnabled().performClick()
        ui.onNodeWithTag("receipt_datev_release").assertDoesNotExist()

        ui.onNodeWithTag("receipt_step_category").performScrollTo().performClick(); waitFor("receipt_step_category_choices"); capture("handy-details-kategorie")
        assertTrue("Auswahl klappt unter dem Schritt auf", top("receipt_step_category_choices") > top("receipt_step_category"))
        ui.onNode(hasText("Renovierungs- / Reparaturkosten & Investitionen") and hasAnyAncestor(hasTestTag("receipt_step_category_choices"))).performScrollTo().performClick()
        waitFor("receipt_step_subcategory_choices")
        assertEquals("Erst der zweite Tipp speichert", "", stored(803).hauptkategorie)
        ui.onNode(hasText("Sanitär") and hasAnyAncestor(hasTestTag("receipt_step_subcategory_choices"))).performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("receipt_step_category").fetchSemanticsNodes().isEmpty() }
        val categorised = stored(803)
        assertEquals("Renovierungs- / Reparaturkosten & Investitionen" to "Sanitär", categorised.hauptkategorie to categorised.unterkategorie)
        assertEquals("4830", categorised.kontoNr); assertEquals("Beschreibung 803", categorised.beschreibung); assertEquals("haus-a", categorised.propertyId)

        ui.onNodeWithText("Noch eine Sache offen").assertExists()
        ui.onNodeWithTag("receipt_step_datev").performScrollTo().performClick(); waitFor("receipt_datev_release")
        ui.onNode(hasText("-61,57 €") and hasAnyAncestor(hasTestTag("receipt_datev_release"))).assertExists(); capture("handy-details-datev")
        assertEquals("OFFEN", stored(803).freigabestatus)
        ui.onNodeWithTag("receipt_datev_confirm").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("receipt_open_steps").fetchSemanticsNodes().isEmpty() }
        assertEquals("FREIGEGEBEN", stored(803).freigabestatus)
        ui.onNodeWithTag("receipt_more_data").performScrollTo().performClick()
        ui.onNodeWithTag("receipt_approval_status").performScrollTo().assertTextEquals("DATEV-Freigabe: Freigegeben")
        ui.onNodeWithText("Beschreibung 803").assertExists(); capture("handy-details-fertig")
    }

    @Test fun fullScreenTurnsThroughAllPages() {
        seed()
        val files = (1..2).map { page -> java.io.File(ui.activity.filesDir, "seite$page.png").apply {
            outputStream().use { android.graphics.Bitmap.createBitmap(60, 90 + page, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } }
        val paths = files.map { it.absolutePath }
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme { ReceiptFullScreen(paths, paths.first(), receiptDetailBitmap(paths.first())!!) {} } } }
        waitFor("receipt_full_page")
        ui.onNodeWithTag("receipt_full_page").assertTextEquals("Seite 1 von 2"); ui.onNodeWithTag("receipt_full_previous").assertIsNotEnabled()
        ui.onNodeWithTag("receipt_full_next").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("receipt_full_page").assertTextEquals("Seite 2 von 2"); ui.onNodeWithTag("receipt_full_next").assertIsNotEnabled()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithContentDescription("Vollbild Beleg").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun missingAmountBlocksConfirmation() {
        seed()
        runBlocking { db.receiptDao().insertReceipt(stored(801).copy(bruttobetrag = 0.0)) }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 801 && it.bruttobetrag == 0.0 } }
        ui.onNodeWithTag("receipt_item_801").performClick(); waitFor("receipt_review")
        ui.onNodeWithTag("receipt_review_BETRAG").assert(hasText("Betrag fehlt")); capture("handy-pruefen-fehlt")
        ui.onNodeWithTag("receipt_review_confirm").performScrollTo().assertIsNotEnabled()
        assertEquals("UNGEPRUEFT", stored(801).pruefstatus)
    }

    @Test fun gridAndTableKeepTheirFunctions() {
        seed()
        ui.onNodeWithTag("receipts_filter").performClick(); waitFor("receipts_filter_panel"); capture("handy-filter")
        ui.onNodeWithText("Raster").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("receipts_grid").performScrollToNode(hasTestTag("receipt_grid_item_802"))
        ui.onNodeWithTag("receipt_grid_item_802").assertIsDisplayed(); capture("handy-raster")
        ui.onNodeWithTag("receipts_grid").performScrollToNode(hasText("Tabelle")); ui.onNodeWithText("Tabelle").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("receipts_table").performScrollToNode(hasTestTag("receipt_table_803")); capture("handy-tabelle")
        ui.onNodeWithTag("sync_pending_button_803").assertExists()
        ui.onNodeWithTag("receipt_table_803").performClick(); waitFor("receipt_detail_screen")
        assertEquals(803, vm.selectedReceiptDetailId.value)
    }

    @Test fun deletingAsksFirstAndMovesToTheRecycleBin() {
        seed()
        ui.onNodeWithTag("receipt_item_803").performClick(); waitFor("receipt_detail_screen")
        ui.onNodeWithTag("receipt_detail_delete").performClick(); ui.onNodeWithText("Beleg in den Papierkorb?").assertIsDisplayed()
        assertEquals(3, vm.receipts.value.size)
        ui.onNodeWithTag("confirm_delete_button").performClick()
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 2 }
        waitFor("receipts_list"); ui.onNodeWithTag("receipt_item_803").assertDoesNotExist()
    }

    @Test fun monthsShowTheirSumAndFollowTheChosenOrder() {
        seed()
        runBlocking { db.receiptDao().insertReceipt(receipt(804, "Schornsteinfeger", 64.2, "2026-10-28", true)) }
        waitFor("receipt_item_804"); capture("handy-monate")
        ui.onNodeWithText("November 2026").assertIsDisplayed(); ui.onNodeWithText("450,00 €").assertIsDisplayed()
        assertTrue(top("receipt_item_801") < top("receipt_item_804"))
        choose("receipts_sort", "Älteste zuerst")
        assertTrue(top("receipt_item_804") < top("receipt_item_803")); assertTrue(top("receipt_item_803") < top("receipt_item_801"))
    }

    @Test fun bankTransactionIsAssignedAndReleasedInTheDetailsAndProtectsTheReceipt() {
        seed()
        runBlocking {
            db.bankDao().upsertAccount(BankAccount("konto", "Testkonto"))
            db.bankDao().upsertTransaction(BankTransaction("tx-85", "konto", "2026-11-06", amount = -85.0, counterparty = "Hausmeisterservice", purpose = "Rechnung November"))
            db.bankDao().upsertTransaction(BankTransaction("tx-fremd", "konto", "2026-11-06", amount = -999.0, counterparty = "Autohaus", purpose = "Reifen"))
        }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.size == 2 }
        ui.onNodeWithTag("receipt_item_803").performClick(); waitFor("receipt_detail_screen"); capture("handy-details")
        ui.onNodeWithTag("receipt_bank_assign").performScrollTo().performClick(); waitFor("receipt_bank_choice_tx-85"); capture("handy-details-buchung")
        ui.onNodeWithTag("receipt_bank_choice_tx-85").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.size == 1 }
        val link = vm.bankReceiptLinks.value.single(); assertEquals(803, link.receiptId); assertEquals("tx-85", link.transactionId)
        waitFor("receipt_bank_link_${link.linkId}"); capture("handy-details-verbunden")
        ui.onNodeWithTag("receipt_detail_delete").performScrollTo().performClick()
        ui.onNodeWithText("Beleg ist noch verknüpft").assertIsDisplayed(); ui.onNodeWithText("Verstanden").performClick()
        assertEquals(3, vm.receipts.value.size)
        ui.onNodeWithTag("receipt_bank_link_${link.linkId}").performScrollTo().performClick()
        ui.onNodeWithText("Verknüpfung lösen").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.isEmpty() }
        assertEquals("85.0", stored(803).bruttobetrag.toString())
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsPreviewNextToTheList() {
        seed(); waitFor("receipt_preview"); capture("tablet")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("receipt_preview").left >= bounds("receipts_list").right)
        ui.onNodeWithText("3 Belege · 1 zu prüfen").assertExists()
        ui.onNodeWithTag("receipt_item_802").performClick(); ui.waitForIdle()
        assertEquals("Ein Tipp wählt nur aus", AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
        ui.onNode(hasText("Versicherung") and hasAnyAncestor(hasTestTag("receipt_preview"))).assertExists(); ui.onNodeWithTag("receipt_review_open").assertDoesNotExist()
        ui.onNodeWithTag("edit_receipt_button").performScrollTo().performClick(); waitFor("receipt_inline_editor")
        ui.onNodeWithTag("receipts_list").assertDoesNotExist(); back(); waitFor("receipts_list")
        ui.onNode(hasText("Versicherung") and hasAnyAncestor(hasTestTag("receipt_preview"))).assertExists()
        ui.onNodeWithTag("receipt_item_801").performClick()
        ui.onNodeWithTag("receipt_review_open").performScrollTo().performClick(); waitFor("receipt_review"); capture("tablet-pruefen")
        assertTrue(bounds("receipt_review_confirm").left > bounds("receipt_review_original").right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed()
        val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                val screen by model.currentScreen.collectAsState()
                if (screen == AppScreen.RECEIPT_DETAIL) ReceiptDetailScreen(model, 801, model::closeReceiptDetail) else ReceiptsListScreen(model)
            }
        } } }
        ui.waitForIdle(); capture("klein-dunkel-200")
        ui.onNodeWithTag("receipts_list").performScrollToNode(hasTestTag("receipt_item_801"))
        assertTrue(ui.onNodeWithTag("receipt_item_801").getUnclippedBoundsInRoot().right <= 320.dp); capture("klein-dunkel-200-karte")
        ui.runOnIdle { model.openReceiptDetail(801) }; waitFor("receipt_detail_screen"); capture("klein-dunkel-200-details")
        ui.onNodeWithTag("receipt_fact_property").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-200-angaben")
        ui.runOnIdle { model.closeReceiptDetail() }; ui.waitForIdle()
        ui.runOnIdle { model.openReceiptReview(801) }; waitFor("receipt_review"); capture("klein-dunkel-200-pruefen")
        ui.onNodeWithTag("receipt_review_confirm").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-200-bestaetigen")
    }

    @Test fun noHitTextNamesTheActiveFilters() {
        assertEquals("Unter „Bestätigt“ und „Finanzierung“ gibt es keinen Beleg. Deine Belege sind weiterhin vorhanden.",
            receiptNoHitText(" ", ReceiptReviewFilter.CONFIRMED, "Finanzierung, Kredite & Versicherungen", false))
        assertTrue(receiptNoHitText("", ReceiptReviewFilter.ALL, null, true).startsWith("Für die KI-Suche"))
    }
}

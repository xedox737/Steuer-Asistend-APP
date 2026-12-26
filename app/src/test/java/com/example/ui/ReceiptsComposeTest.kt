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
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun stored(id: Int) = runBlocking { db.receiptDao().getReceiptById(id)!! }

    @Test fun phoneFiltersByReviewStateAndExplainsMissingHits() {
        seed(); capture("handy-liste")
        ui.onNodeWithTag("receipts_status_REVIEW").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("receipt_item_801").assertIsDisplayed(); ui.onNodeWithTag("receipt_item_802").assertDoesNotExist()
        ui.onNodeWithTag("receipts_status_CONFIRMED").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("receipt_item_801").assertDoesNotExist(); ui.onNodeWithTag("receipt_item_802").assertIsDisplayed()
        ui.onNodeWithTag("receipts_status_REVIEW").performClick()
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
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Zu prüfen").fetchSemanticsNodes().size == 1 }
        back(); assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value)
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
        ui.onNodeWithTag("delete_receipt_803").performClick(); ui.onNodeWithText("Beleg in den Papierkorb?").assertIsDisplayed()
        assertEquals(3, vm.receipts.value.size)
        ui.onNodeWithTag("confirm_delete_button").performClick()
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 2 }
        ui.onNodeWithTag("receipt_item_803").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsPreviewNextToTheList() {
        seed(); waitFor("receipt_preview"); capture("tablet")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("receipt_preview").left >= bounds("receipts_list").right)
        ui.onNodeWithText("Alle (3)").assertExists(); ui.onNodeWithText("Zu prüfen (1)").assertExists()
        ui.onNodeWithTag("receipt_item_802").performClick(); ui.waitForIdle()
        assertEquals("Ein Tipp wählt nur aus", AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
        ui.onNodeWithText("Beleg öffnen").assertExists()
        ui.onNodeWithTag("receipt_item_801").performClick()
        ui.onNodeWithTag("receipt_preview_open").performScrollTo().performClick(); waitFor("receipt_review"); capture("tablet-pruefen")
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
        ui.runOnIdle { model.openReceiptReview(801) }; waitFor("receipt_review"); capture("klein-dunkel-200-pruefen")
        ui.onNodeWithTag("receipt_review_confirm").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-200-bestaetigen")
    }

    @Test fun noHitTextNamesTheActiveFilters() {
        assertEquals("Unter „Bestätigt“ und „Finanzierung“ gibt es keinen Beleg. Deine Belege sind weiterhin vorhanden.",
            receiptNoHitText(" ", ReceiptReviewFilter.CONFIRMED, "Finanzierung, Kredite & Versicherungen", false))
        assertTrue(receiptNoHitText("", ReceiptReviewFilter.ALL, null, true).startsWith("Für die KI-Suche"))
    }
}

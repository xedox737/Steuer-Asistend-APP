package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.app.darstellung.DarstellungStore
import com.example.app.darstellung.Farbschema
import com.example.app.darstellung.Vorschaugroesse
import com.example.data.AppDatabase
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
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

/** „Mehr“, „Bilder & Vorschauen“, „Dokumente & Datenpflege“ und „Papierkorb“ nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class SettingsPagesComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private fun receipt(id: Int, name: String, image: String = "", deleted: String = "ACTIVE") = Receipt(id = id, internalId = "b$id", displayId = "BLG-2026-000$id",
        aussteller = name, datum = "2026-11-0${id % 10}", uhrzeit = "", bruttobetrag = 100.0 + id, hauptkategorie = "Betriebs- / Nebenkosten",
        unterkategorie = "Hauswart/Hausmeister", kontoNr = "4900", beschreibung = "Beschreibung $id", propertyId = "haus-a", imageUrl = image,
        pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT", deletionStatus = deleted, deletedAt = if (deleted == "ACTIVE") null else "2026-12-01T10:00:00Z")

    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A"), listOf(
            WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1"),
            WohneinheitStatus("WE02", "WE02", "Leerstand", "", 0.0, 50.0, unitId = "we-2"))) }
        val original = File(ui.activity.filesDir, "original-804.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        runBlocking {
            db.receiptDao().insertReceipt(receipt(804, "Versicherung", original.absolutePath))
            db.receiptDao().insertReceipt(receipt(805, "Handwerkerrechnung"))
            db.receiptDao().insertReceipt(receipt(806, "Gärtner", deleted = "DELETED"))
            db.receiptDao().insertReceipt(receipt(807, "Baumarkt", deleted = "DELETED"))
            db.receiptDao().insertReceipt(receipt(808, "Schlosser", deleted = "DELETED"))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 2 && vm.properties.value.any { it.propertyId == "haus-a" } }
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/settings/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun tap(tag: String) {
        // Zeilen weiter unten sind in den Listen erst nach dem Blättern verlässlich angeordnet.
        listOf("settings_overview", "settings_management").filter { tag.startsWith("settings_row_") && ui.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
            .forEach { ui.onNodeWithTag(it).performScrollToNode(hasTestTag(tag)) }
        ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle()
    }
    private fun settings() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
        // „Mehr“ merkt sich die zuletzt geöffnete Unterseite.
        repeat(3) { if (ui.onAllNodesWithTag("more_menu").fetchSemanticsNodes().isEmpty()) back() }; waitFor("more_menu")
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.waitForIdle()
        ui.onNodeWithTag("more_item_App-Einstellungen").performScrollTo().performClick(); waitFor("settings_overview")
    }
    private fun care() { settings(); tap("settings_row_management"); waitFor("settings_management") }
    private fun bin() { care(); tap("settings_row_recycle"); waitFor("recycle_806") }
    private fun stored(id: Int) = runBlocking { db.receiptDao().getReceiptById(id) }

    @Test fun displayOptionsChangeOverviewsAndSurviveRestart() {
        seed()
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; waitFor("receipt_thumbnail_804")
        val medium = ui.onNodeWithTag("receipt_thumbnail_804").fetchSemanticsNode().boundsInRoot.height
        settings(); capture("handy-einstellungen"); tap("settings_row_display"); waitFor("settings_display"); capture("handy-darstellung")
        tap("display_size_GROSS"); assertEquals(Vorschaugroesse.GROSS, vm.darstellung.value.groesse)
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; waitFor("receipt_thumbnail_804")
        assertTrue(ui.onNodeWithTag("receipt_thumbnail_804").fetchSemanticsNode().boundsInRoot.height > medium)
        settings(); tap("settings_row_display"); tap("display_receipt_previews"); tap("display_property_images")
        ui.onNodeWithTag("display_example_receipt").assertDoesNotExist(); ui.onNodeWithTag("display_size_KLEIN").assertIsNotEnabled()
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; waitFor("receipt_item_804")
        ui.onNodeWithTag("receipt_thumbnail_804").assertDoesNotExist()
        ui.runOnIdle { vm.setScreen(AppScreen.PROPERTIES) }; waitFor("property_card_haus-a")
        ui.onNodeWithText("Noch kein Objektbild").assertDoesNotExist()
        val saved = DarstellungStore(ui.activity).laden()
        assertFalse(saved.belegvorschauen); assertFalse(saved.immobilienbilder); assertEquals(Vorschaugroesse.GROSS, saved.groesse)
        assertTrue("Originale bleiben unberührt", File(ui.activity.filesDir, "original-804.jpg").isFile)
    }

    private fun surfaceIsDark(): Boolean {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        var pixel = 0
        ui.runOnIdle {
            val view = ui.activity.window.decorView
            val image = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(image))
            // Seitenrand auf halber Höhe: nur Hintergrund.
            pixel = image.getPixel(4, view.height / 2)
        }
        return android.graphics.Color.luminance(pixel) < .5f
    }
    private fun assertAppearance(dark: Boolean) {
        ui.waitUntilAndroidState(15_000) { surfaceIsDark() == dark }
        val bars = WindowCompat.getInsetsController(ui.activity.window, ui.activity.window.decorView)
        ui.runOnIdle { assertEquals(!dark, bars.isAppearanceLightStatusBars); assertEquals(!dark, bars.isAppearanceLightNavigationBars) }
    }

    @Test fun colorSchemeSwitchesImmediatelyAndSurvivesRestart() {
        settings(); tap("settings_row_colors"); waitFor("settings_colors")
        ui.onNodeWithTag("color_scheme_SYSTEM").assertIsSelected(); assertAppearance(dark = false)
        tap("color_scheme_DUNKEL"); assertAppearance(dark = true); capture("handy-farbschema-dunkel")
        assertEquals(Farbschema.DUNKEL, DarstellungStore(ui.activity).laden().farbschema)
        ui.activityRule.scenario.recreate(); waitFor("settings_colors")
        ui.onNodeWithTag("color_scheme_DUNKEL").assertIsSelected(); assertAppearance(dark = true)
        tap("color_scheme_SYSTEM"); assertAppearance(dark = false)
        back(); ui.onNodeWithTag("settings_row_colors").assertTextContains("Wie das Gerät", substring = true)
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi")
    fun lightChoiceWinsOverADarkDevice() {
        settings(); tap("settings_row_colors"); waitFor("settings_colors"); assertAppearance(dark = true)
        tap("color_scheme_HELL"); assertAppearance(dark = false); capture("handy-farbschema-hell")
        tap("color_scheme_SYSTEM"); assertAppearance(dark = true)
    }

    @Test fun dataCareListsOnlyReceiptsWithoutAnyOriginal() {
        seed(); care(); waitFor("originals_missing"); capture("handy-datenpflege")
        ui.onNodeWithText("1 Originaldatei prüfen").assertExists()
        ui.onNodeWithTag("replace_original_805").assertExists(); ui.onNodeWithTag("replace_original_804").assertDoesNotExist()
        tap("legacy_care")
        ui.onNodeWithTag("legacy_description_backfill_button").performScrollTo().assertIsEnabled()
        ui.onNodeWithTag("existing_payment_backfill_button").performScrollTo().assertIsEnabled()
        tap("data_care_details"); ui.onNodeWithText("Original auf diesem Gerät").performScrollTo().assertIsDisplayed()
        capture("handy-datenpflege-2")
        tap("settings_row_reset"); ui.onNodeWithText("Jetzt zurücksetzen").assertIsDisplayed(); ui.onNodeWithText("Abbrechen").performClick()
        assertEquals(2, vm.receipts.value.size)
        back(); ui.onNodeWithTag("settings_overview").assertIsDisplayed()
    }

    @Test fun recycleBinRestoresOnlySelectedReceipts() {
        seed(); bin(); capture("handy-papierkorb")
        ui.onNodeWithTag("recycle_restore").performScrollTo().assertIsNotEnabled()
        tap("recycle_806"); tap("recycle_restore")
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 806 } }
        assertEquals("ACTIVE", stored(806)!!.deletionStatus); assertEquals("DELETED", stored(807)!!.deletionStatus)
        back(); ui.onNodeWithTag("settings_management").assertIsDisplayed()
    }

    @Test fun permanentDeletionAsksFirstAndRemovesOnlyTheSelection() {
        seed(); bin()
        tap("recycle_806"); tap("recycle_807"); tap("recycle_delete")
        ui.onNodeWithText("2 Belege werden unwiderruflich", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Abbrechen").performClick(); assertNotNull(stored(806))
        tap("recycle_delete"); ui.onNodeWithTag("confirm_permanent_delete_button").performClick()
        waitFor("recycle_message"); ui.onNodeWithText("2 Belege endgültig gelöscht.").assertExists()
        assertNull(stored(806)); assertNull(stored(807)); assertEquals("DELETED", stored(808)!!.deletionStatus); assertNotNull(stored(804))
    }

    @Test fun recycleBinOpensFromReceiptsAndKeepsTheirFilter() {
        seed()
        ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; waitFor("receipt_item_804")
        ui.onNodeWithTag("receipts_status").performClick(); ui.onNode(hasText("Bestätigt") and hasAnyAncestor(hasTestTag("receipts_status_choices"))).performClick()
        ui.onNodeWithContentDescription("Papierkorb").performClick(); waitFor("recycle_806")
        back(); waitFor("receipt_item_804")
        assertEquals(ReceiptReviewFilter.CONFIRMED, vm.receiptReviewFilter.value); assertEquals(AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletUsesTwoColumns() {
        seed(); ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("more_menu"); capture("tablet-mehr")
        fun left(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("more_group_Verwaltung") > left("more_group_Finanzen"))
        settings(); capture("tablet-einstellungen"); assertTrue(left("settings_row_privacy") > left("settings_row_ki"))
        tap("settings_row_ki"); capture("tablet-ki"); tap("settings_row_keys"); tap("settings_row_GEMINI"); capture("tablet-anbieter"); back(); back(); back()
        tap("settings_row_display"); capture("tablet-darstellung"); back()
        tap("settings_row_colors"); capture("tablet-farbschema"); back()
        tap("settings_row_management"); waitFor("originals_missing"); capture("tablet-datenpflege")
        tap("settings_row_recycle"); waitFor("recycle_806"); tap("recycle_806"); capture("tablet-papierkorb")
        assertTrue(left("recycle_restore") > left("recycle_806"))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun smallPhoneWithLargeFontAndDarkModeKeepsActionsReachable() {
        seed()
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { ReceiptAppUi(vm) } } } }
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("more_menu"); ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); capture("klein-dunkel-mehr")
        settings(); capture("klein-dunkel-einstellungen"); tap("settings_row_ki"); capture("klein-dunkel-ki"); tap("settings_row_keys"); tap("settings_row_GEMINI"); capture("klein-dunkel-anbieter"); back(); back(); back()
        tap("settings_row_display"); ui.onNodeWithTag("display_size_GROSS").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-darstellung"); back()
        tap("settings_row_colors"); ui.onNodeWithTag("color_scheme_DUNKEL").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-farbschema"); back()
        tap("settings_row_management"); waitFor("originals_missing"); ui.onNodeWithTag("replace_original_805").performScrollTo(); capture("klein-dunkel-datenpflege")
        tap("settings_row_recycle"); waitFor("settings_recycle")
        // Bei großer Schrift liegt die Liste unterhalb des Bildschirms und entsteht erst beim Blättern.
        ui.waitUntilAndroidState(15_000) { runCatching { ui.onNodeWithTag("settings_recycle").performScrollToNode(hasTestTag("recycle_808")) }.isSuccess }
        tap("recycle_808"); capture("klein-dunkel-papierkorb")
        ui.onNodeWithTag("settings_recycle").performScrollToNode(hasTestTag("recycle_delete")); capture("klein-dunkel-papierkorb-2")
        ui.onNodeWithTag("recycle_delete").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }
}

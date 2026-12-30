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

/** „Objekt“, „Stammdaten“, „Sanierung & Prüfung“ und „Aufgaben & Fristen“ nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class PropertyPagesComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val today = java.time.LocalDate.now()

    private fun create(id: Int, name: String, vararg units: WohneinheitStatus) {
        ui.runOnIdle {
            vm.createProperty(PropertyMetadata(id = id, propertyId = "haus-$id", name = name, adresse = "Teststraße $id, Ulm", baujahr = 1972, wohnflaeche = 476.5,
                gesamtKaufpreis = 300_000.0, gebaeudewert = 240_000.0, grundUndBodenWert = 60_000.0, uebergangNutzenLasten = "2025-01-01",
                notariellesKaufdatum = "2024-12-01", notizen = if (id == 71) "Schlüssel beim Nachbarn" else ""), units.toList())
        }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-$id" } }
    }
    private fun task(id: String, title: String, due: java.time.LocalDate?, done: Boolean = false, unitId: String = "") = PropertyTask(id, "haus-71", unitId,
        title, if (id == "t1") "Heizungswartung mit Handwerker terminieren." else "", due?.toString().orEmpty(), "Wartung", done, "2026-01-01T00:00:00Z", "2026-01-01T00:00:00Z")

    private fun seed() {
        create(71, "Haus A", WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1"),
            WohneinheitStatus("WE02", "WE02", "Leerstand", "", 0.0, 50.0, unitId = "we-2"))
        create(72, "Haus B", WohneinheitStatus("WE01", "WE01", "Leerstand", "", 0.0, 50.0, unitId = "we-b"))
        assertTrue(PropertyTaskStore.save(ui.activity, "haus-71", listOf(task("t1", "Wartung abstimmen", today.minusDays(3)),
            task("t2", "Mietunterlagen ergänzen", today.plusDays(9), unitId = "we-2"), task("t3", "Zähler ablesen", null, done = true))))
        runBlocking {
            db.receiptDao().insertReceipt(Receipt(id = 913, aussteller = "Badbau Test", datum = "2025-06-10", uhrzeit = "", bruttobetrag = 11_900.0,
                hauptkategorie = "Instandhaltung", unterkategorie = "Sanierung", kontoNr = "", beschreibung = "Bad", propertyId = "haus-71", internalId = "beleg-913"))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.isNotEmpty() }
        ui.runOnIdle {
            vm.saveRenovationMeasure(RenovationMeasure(id = "bad", propertyId = "haus-71", name = "Badmodernisierung", status = RenovationStatus.IN_PRUEFUNG, startDate = "2025-05-01", endDate = "2025-07-01"))
        }
        ui.waitUntilAndroidState(15_000) { vm.renovationReview.value.measures.size == 1 }
        ui.runOnIdle { vm.saveRenovationRelation(RenovationReceiptRelation("beleg-913", "haus-71", "bad", RenovationTaxStatus.STEUERBERATER_PRUEFEN, false, 10_000.0)) }
        ui.waitUntilAndroidState(15_000) { vm.renovationReview.value.relations.size == 1 }
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun openObject() {
        ui.runOnIdle { vm.setScreen(AppScreen.PROPERTIES) }; waitFor("property_card_haus-71")
        ui.onNodeWithTag("property_card_haus-71").performScrollTo().performClick(); waitFor("property_object")
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/property/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun click(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    /** Der Bearbeitungsdialog braucht unter Robolectric eine feste Fenstergröße, sonst wächst sein Inhalt endlos. */
    private fun openEditor(tag: String, width: Int, height: Int) {
        ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread {
            val density = ui.activity.resources.displayMetrics.density
            org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.setLayout((width * density).toInt(), (height * density).toInt())
        }
        ui.waitForIdle()
    }
    private fun shows(tag: String, text: String) = ui.onNodeWithTag(tag).performScrollTo().assert(hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true)))
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun objectShowsCurrentStateOfEveryAreaAndArchivingNeedsConfirmation() {
        seed(); openObject(); capture("handy-objekt")
        shows("property_occupancy", "• 1 vermietet · 1 frei"); shows("property_units", "2 Einheiten"); shows("property_tasks", "2 offen, 1 überfällig")
        waitFor("property_renovation"); shows("property_renovation", "1 Prüffall offen"); capture("handy-objekt-2")
        listOf("property_ledger", "property_rent").forEach { click(it); ui.onNodeWithTag("property_section_back").performClick(); waitFor("property_object") }
        click("property_archive"); ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick(); ui.waitForIdle()
        assertEquals("Aktiv", vm.properties.value.first { it.propertyId == "haus-71" }.status)
        click("property_archive"); ui.onNode(hasText("Archivieren") and hasAnyAncestor(isDialog())).performClick(); waitFor("properties_overview")
        ui.waitUntilAndroidState(15_000) { vm.properties.value.first { it.propertyId == "haus-71" }.status == "Archiviert" }
        assertEquals("Aufgaben bleiben erhalten", 3, PropertyTaskStore.load(ui.activity, "haus-71").size)
    }

    @Test fun masterDataShowsOnlyStoredValues() {
        seed(); openObject(); click("property_master_data"); waitFor("property_data"); capture("handy-stammdaten")
        listOf("Teststraße 71, Ulm", "1972", "476,5 m²", "Schlüssel beim Nachbarn", unitMoney(300_000.0)).forEach { ui.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
        capture("handy-stammdaten-2")
        back(); ui.onNodeWithTag("property_object").assertExists()
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun detailsAreEditedPerGroupAndSurviveRotation() {
        seed(); openObject(); click("property_master_data"); waitFor("property_data")
        val before = vm.properties.value.first { it.propertyId == "haus-71" }
        fun input(name: String, text: String) = ui.onNodeWithTag("property_field_$name").performScrollTo().performTextReplacement(text)
        click("property_edit_GRUNDBUCH"); waitFor("property_details_editor")
        input("AMTSGERICHT", "Ulm"); input("GRUNDSTEUER", "abc"); click("property_details_save")
        ui.onNodeWithTag("property_error_GRUNDSTEUER", useUnmergedTree = true).assertExists()
        assertEquals(before, vm.properties.value.first { it.propertyId == "haus-71" })
        input("GRUNDSTEUER", "612,75")
        ui.activityRule.scenario.recreate(); waitFor("property_details_editor"); click("property_details_save"); waitFor("property_data")
        ui.waitUntilAndroidState(15_000) { vm.properties.value.first { it.propertyId == "haus-71" } != before }
        assertEquals(before.copy(amtsgericht = "Ulm", grundsteuerProJahr = 612.75), vm.properties.value.first { it.propertyId == "haus-71" })
        click("property_edit_KONTAKTE"); waitFor("property_details_editor"); input("HAUSMEISTER", "verworfen"); back(); waitFor("property_data")
        assertEquals("", vm.properties.value.first { it.propertyId == "haus-71" }.hausmeister)
    }

    @Test fun detailPagesFollowTheDesign() {
        seed(); openObject(); click("property_master_data"); waitFor("property_data")
        ui.onNodeWithTag("property_edit_GEBAEUDE").performScrollTo(); capture("handy-stammdaten-technik")
        click("property_edit_GEBAEUDE"); waitFor("property_details_editor"); capture("handy-technik-bearbeiten")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsDetailFieldsInTwoColumns() {
        seed(); openObject(); click("property_master_data"); waitFor("property_data"); click("property_edit_KONTAKTE"); waitFor("property_details_editor"); capture("tablet-kontakte-bearbeiten")
        assertTrue(bounds("property_field_NOTFALL_HEIZUNG").left > bounds("property_field_VERSICHERUNG").right)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun masterDataOpensTheEditorAndCancellingKeepsEverything() {
        seed(); openObject(); click("property_master_data"); waitFor("property_data")
        val before = vm.properties.value
        openEditor("property_edit_notes", 360, 700); ui.onNodeWithTag("edit_property_name").assertExists()
        ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick(); ui.waitForIdle()
        ui.onNodeWithTag("property_data").assertExists(); assertEquals(before, vm.properties.value)
    }

    @Test fun renovationKeepsCasesMeasuresAndBackPath() {
        seed(); openObject(); click("property_renovation"); waitFor("renovation_overview"); capture("handy-sanierung")
        shows("renovation_period", "01.01.2025"); ui.onNodeWithText("Keine automatische Steuerentscheidung.").performScrollTo(); capture("handy-sanierung-2")
        click("renovation_open_cases"); waitFor("renovation_cases"); capture("handy-prueffaelle"); shows("renovation_line_beleg-913", "Badbau Test")
        back(); waitFor("renovation_overview"); click("renovation_measure_bad"); waitFor("renovation_measure_detail"); capture("handy-massnahme")
        ui.activityRule.scenario.recreate(); waitFor("renovation_measure_detail")
        click("renovation_line_beleg-913"); ui.waitUntilAndroidState(15_000) { vm.currentScreen.value == AppScreen.RECEIPT_DETAIL }
        back(); waitFor("renovation_measure_detail"); back(); waitFor("renovation_overview")
        // Objektwechsel bleibt im Bereich und zeigt nur Daten der anderen Immobilie.
        click("renovation_property"); capture("handy-sanierung-objektwahl"); ui.onNode(hasText("Haus B") and hasClickAction() and hasAnyAncestor(hasTestTag("renovation_property_choices"))).performClick(); ui.waitForIdle()
        waitFor("renovation_no_cases"); ui.onNodeWithText("Badmodernisierung").assertDoesNotExist(); assertEquals("haus-72", vm.selectedPropertyId.value)
        back(); ui.onNodeWithTag("property_object").assertExists(); ui.onNodeWithText("Haus B").assertExists()
    }

    @Test fun tasksFilterToggleAndKeepIdentity() {
        seed(); openObject(); click("property_tasks"); waitFor("property_tasks_page"); capture("handy-aufgaben")
        shows("task_t1", "Fällig seit"); shows("task_t2", "WE02"); ui.onNodeWithTag("task_t3").assertDoesNotExist(); ui.onNodeWithTag("task_add").assertIsDisplayed()
        click("task_filter_OVERDUE"); ui.onNodeWithTag("task_t2").assertDoesNotExist()
        click("task_done_t1"); ui.onNodeWithTag("task_empty").assertExists()
        click("task_filter_DONE"); ui.onNodeWithTag("task_t1").assertExists(); ui.onNodeWithTag("task_t3").assertExists(); capture("handy-aufgaben-erledigt")
        val stored = PropertyTaskStore.load(ui.activity, "haus-71")
        assertEquals(setOf("t1", "t2", "t3"), stored.map { it.id }.toSet()); assertEquals("2026-01-01T00:00:00Z", stored.first { it.id == "t1" }.createdAt)
        back(); shows("property_tasks", "1 offen")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); openObject(); capture("tablet-objekt"); assertTrue(bounds("property_units").left > bounds("property_occupancy").left + 300.dp)
        click("property_master_data"); waitFor("property_data"); capture("tablet-stammdaten"); assertTrue(bounds("property_edit_purchase").left > bounds("property_edit_address").left + 300.dp); back()
        click("property_renovation"); waitFor("renovation_overview"); capture("tablet-sanierung"); assertTrue(bounds("renovation_add_measure").left > bounds("renovation_period").left + 300.dp); back()
        click("property_tasks"); waitFor("property_tasks_page"); capture("tablet-aufgaben"); assertTrue(bounds("task_add").left > bounds("task_t1").left + 300.dp)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun smallScreenWithLargeFontAndDarkThemeStaysUsable() {
        seed()
        ui.runOnUiThread { ui.activity.setContent { val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) { MyApplicationTheme(darkTheme = true) { ReceiptAppUi(vm) } } } }
        openObject(); capture("klein-dunkel-objekt"); ui.onNodeWithTag("property_renovation").performScrollTo(); capture("klein-dunkel-objekt-2")
        click("property_master_data"); waitFor("property_data"); ui.onNodeWithTag("property_edit_purchase").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-stammdaten")
        back()
        click("property_renovation"); waitFor("renovation_overview"); ui.onNodeWithTag("renovation_add_measure").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-sanierung"); back()
        click("property_tasks"); waitFor("property_tasks_page"); ui.onNodeWithTag("task_t1").performScrollTo(); capture("klein-dunkel-aufgaben"); ui.onNodeWithTag("task_add").assertIsDisplayed()
    }
}

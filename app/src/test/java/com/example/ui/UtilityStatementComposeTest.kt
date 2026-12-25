package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.app.nebenkosten.Abrechnungsablage
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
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

/** „Nebenkostenabrechnung“ nach Vorlage in der echten App, gerechnet aus gespeicherten Belegen und Mietdaten. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class UtilityStatementComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val year = LocalDate.now().year - 1
    private val first = WohneinheitStatus("WE01", "WE01", "Vermietet", "A. Muster", 500.0, 62.0, "2020-01-01", "we-1")
    private val second = WohneinheitStatus("WE02", "WE02", "Vermietet", "M. Neu", 520.0, 68.0, "$year-07-01", "we-2")

    private fun receipt(id: Int, category: String, amount: Double, checked: Boolean = true, unit: WohneinheitStatus? = null, property: String = "haus-71") = Receipt(
        id = id, internalId = "b$id", aussteller = "Aussteller $id", datum = "$year-03-1${id % 10}", uhrzeit = "", bruttobetrag = amount,
        hauptkategorie = "Betriebs- / Nebenkosten", unterkategorie = category, kontoNr = "4970", beschreibung = category, propertyId = property,
        wohneinheit = unit?.name ?: "Gesamtobjekt / Allgemein", unitId = unit?.unitId.orEmpty(),
        pruefstatus = if (checked) "GEPRUEFT" else "UNGEPRUEFT", exportStatus = if (checked) "EXPORTBEREIT" else "KI_VORSCHLAG")

    private fun create(id: Int, name: String, units: List<WohneinheitStatus>) {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = id, propertyId = "haus-$id", name = name, adresse = "Teststraße $id, Ulm", wohnflaeche = 476.0), units) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-$id" } }
    }

    private fun seed() {
        create(71, "Haus A", listOf(first, second, WohneinheitStatus("WE03", "WE03", "Leerstand", "", 0.0, 50.0, unitId = "we-3")))
        create(72, "Haus B", listOf(WohneinheitStatus("WE01", "WE01", "Leerstand", "", 0.0, 50.0, unitId = "we-b")))
        fun period(id: Long, name: String, unit: String, start: String, end: String = "") = TenantPeriod(id, unit, name, start, end, 500.0, 100.0, 0.0)
        assertTrue(TenantHistoryStore.save(ui.activity, "haus-71", "we-1", "WE01", listOf(period(1, "A. Muster", "WE01", "2020-01-01"))))
        assertTrue(TenantHistoryStore.save(ui.activity, "haus-71", "we-2", "WE02",
            listOf(period(2, "V. Alt", "WE02", "2019-01-01", "$year-06-30"), period(3, "M. Neu", "WE02", "$year-07-01"))))
        runBlocking {
            listOf(receipt(901, "Grundsteuer", 1120.0), receipt(902, "Frischwasser", 1980.0), receipt(903, "Heizkosten", 4760.0),
                receipt(904, "Hausverwaltungskosten", 900.0), receipt(905, "Müllbeseitigung", 640.0, checked = false),
                receipt(906, "Heizkosten", 700.0, unit = first), receipt(907, "Grundsteuer", 9999.0, property = "haus-72")).forEach { db.receiptDao().insertReceipt(it) }
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 7 }
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun open() {
        ui.runOnIdle { vm.setScreen(AppScreen.PROPERTIES) }; waitFor("properties_overview")
        ui.onNodeWithTag("properties_overview").performScrollToNode(hasTestTag("open_utility_statement")); capture("uebersicht")
        ui.onNodeWithTag("open_utility_statement").performClick(); waitFor("utility_statement")
        if (ui.onAllNodesWithTag("utility_unit_we-1").fetchSemanticsNodes().isEmpty()) {
            ui.onNodeWithTag("utility_property").performClick(); ui.waitForIdle(); ui.onNodeWithText("Haus A").performClick()
        }
        waitFor("utility_unit_we-1")
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/utility/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun click(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun shows(tag: String, text: String) = ui.onNodeWithTag(tag).performScrollTo().assert(hasText(text, substring = true) or hasAnyDescendant(hasText(text, substring = true)))

    @Test fun statementUsesOnlyCheckedCostsOfThisPropertyAndExplainsTheRest() {
        seed(); val before = vm.receipts.value; open(); capture("handy-auswahl")
        ui.onNodeWithTag("utility_year").assertTextEquals("Abrechnungsjahr $year")
        shows("utility_facts", "62 m² von 476 m²"); shows("utility_facts", "1.200,00"); shows("utility_unchecked", "1 Beleg ist noch nicht geprüft")
        click("utility_generate"); waitFor("utility_result"); capture("handy-ergebnis")
        shows("utility_cost_Grundsteuer", "145,88 €"); shows("utility_cost_Frischwasser", "257,90 €"); shows("utility_cost_Heizkosten", "700,00 €")
        shows("utility_result", "Guthaben Mieter: 96,22 €")
        shows("utility_open_Hausverwaltungskosten", "trägt der Vermieter"); ui.onNodeWithTag("utility_include_Hausverwaltungskosten").assertDoesNotExist()
        click("utility_include_Heizkosten"); shows("utility_result", "Nachzahlung Mieter: 523,78 €")
        ui.onNodeWithTag("utility_open_costs").performScrollTo(); capture("handy-kosten")
        click("utility_copy")
        val clip = ui.activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip.contains("Nachzahlung von 523,78 €")); capture("handy-anschreiben")
        assertEquals("Abrechnen ändert keine Belege", before, vm.receipts.value)
        ui.activityRule.scenario.recreate(); waitFor("utility_result"); shows("utility_result", "523,78 €")
        back(); ui.onNodeWithTag("properties_overview").assertIsDisplayed()
    }

    @Test fun tenantChangeAndVacancyAreSeparated() {
        seed(); open(); click("utility_unit_we-2")
        shows("utility_facts", "M. Neu"); shows("utility_facts", "01.07.$year – 31.12.$year"); shows("utility_facts", "600,00")
        click("utility_tenant_2"); shows("utility_facts", "V. Alt"); shows("utility_facts", "01.01.$year – 30.06.$year"); capture("handy-mieterwechsel")
        click("utility_unit_we-3"); shows("utility_blocked", "nicht vermietet"); ui.onNodeWithTag("utility_generate").assertDoesNotExist()
        click("utility_unit_we-1"); click("utility_year_back"); ui.onNodeWithTag("utility_no_costs").assertExists(); ui.onNodeWithTag("utility_generate").assertIsNotEnabled()
    }

    @Test fun finishedStatementIsStoredOnceShownAndDeletedAfterConfirmation() {
        seed(); open(); click("utility_generate"); waitFor("utility_result"); click("utility_save"); waitFor("utility_is_saved")
        val saved = Abrechnungsablage.laden(ui.activity, "haus-71").abrechnungen.single()
        assertEquals(listOf("we-1", "A. Muster", year.toString(), "-9622"), listOf(saved.unitId, saved.mieter, saved.jahr.toString(), saved.saldoCent.toString()))
        shows("utility_saved", "$year · WE01 · A. Muster"); capture("handy-gespeichert")
        // Neue Belege ändern die gespeicherte Fassung nicht; sie lässt sich dann erneut speichern.
        runBlocking { db.receiptDao().insertReceipt(receipt(908, "Gartenpflege", 476.0)) }
        waitFor("utility_save"); assertEquals(listOf(saved), Abrechnungsablage.laden(ui.activity, "haus-71").abrechnungen)
        click("utility_saved_${saved.id}"); waitFor("utility_saved_page"); shows("utility_saved_result", "Guthaben Mieter: 96,22 €"); capture("handy-gespeichert-detail")
        ui.activityRule.scenario.recreate(); waitFor("utility_saved_page"); back(); waitFor("utility_statement")
        click("utility_saved_${saved.id}"); waitFor("utility_saved_page"); click("utility_saved_delete")
        ui.onNodeWithText("Abbrechen").performClick(); ui.waitForIdle(); assertEquals(1, Abrechnungsablage.laden(ui.activity, "haus-71").abrechnungen.size)
        click("utility_saved_delete"); ui.onNodeWithTag("utility_saved_delete_confirm").performClick(); waitFor("utility_statement")
        assertTrue(Abrechnungsablage.laden(ui.activity, "haus-71").abrechnungen.isEmpty()); ui.onNodeWithTag("utility_saved").assertDoesNotExist()
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun consumptionReplacesTheAreaKeyForHeating() {
        seed(); open(); click("utility_generate"); waitFor("utility_result"); ui.onNodeWithTag("utility_open_Heizkosten").assertExists()
        fun dialog() {
            ui.onNodeWithTag("utility_meter_Heizkosten").performScrollTo().performClick(); ui.mainClock.advanceTimeByFrame()
            ui.runOnUiThread { org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.setLayout(700, 1500) }; ui.waitForIdle()
        }
        dialog(); ui.onNodeWithTag("consumption_total").performTextReplacement("20.000"); ui.onNodeWithTag("consumption_own").performTextReplacement("30.000")
        ui.onNodeWithTag("consumption_save").performClick(); ui.waitForIdle(); ui.onNodeWithTag("consumption_error").assertExists()
        ui.onNodeWithTag("consumption_own").performTextReplacement("3.000"); ui.onNodeWithTag("consumption_save").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("utility_open_Heizkosten").assertDoesNotExist(); shows("utility_meter_Heizkosten", "70 % nach Verbrauch, 3.000 von 20.000 kWh")
        // −96,22 € plus 685,80 € Anteil an der Hausheizung
        shows("utility_result", "Nachzahlung Mieter: 589,58 €")
        dialog(); ui.onNodeWithTag("consumption_remove").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("utility_open_Heizkosten").assertExists(); shows("utility_result", "Guthaben Mieter: 96,22 €")
    }

    @Test fun confirmedPaymentsAreCountedPerTenant() {
        seed()
        val periods = UtilityStatementSource.periods(ui.activity, "haus-71", second, year)
        assertEquals(listOf(2L, 3L), periods.map { it.id })
        fun transaction(id: String) = BankTransaction(transactionId = id, accountId = "k", bookingDate = "$year-08-01",
            amount = 100.0, reconciliationStatus = BankReconciliationStatus.MATCHED)
        fun assignment(id: String, month: String, tenant: String) = BankRentAssignment(id, id, "haus-71", "we-2", month, tenant, 100.0,
            BankSplitPaymentType.UTILITIES_PREPAYMENT, createdAt = "", updatedAt = "")
        val result = { tenant: TenantPeriod, all: List<TenantPeriod> -> UtilityStatementSource.prepayments("haus-71", second, listOf(first, second), tenant, all, year,
            emptyList(), listOf(assignment("a", "$year-03", "tenant-2"), assignment("b", "$year-08", "tenant-3"), assignment("c", "$year-09", "tenant-3"),
                assignment("d", "${year - 1}-12", "tenant-2")), emptyList(), listOf("a", "b", "c", "d").map(::transaction)) }
        assertEquals(100.0, result(periods[0], periods).paid, 0.0); assertEquals(200.0, result(periods[1], periods).paid, 0.0)
        // Zwei Mieter im selben Monat: Der gespeicherte Mietbezug entscheidet, sonst bleibt der Betrag offen.
        val overlap = listOf(periods[0].copy(endDate = "$year-08-10"), periods[1].copy(startDate = "$year-08-11"))
        assertEquals(200.0, result(overlap[1], overlap).paid, 0.0)
        val unknown = listOf(overlap[0], overlap[1].copy(id = 99))
        assertEquals(100.0, result(unknown[1], unknown).unclear, 0.0)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletShowsSelectionBesideResult() {
        seed(); open(); capture("tablet-auswahl"); click("utility_generate"); waitFor("utility_result"); capture("tablet-ergebnis")
        fun left(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot().left
        assertTrue(left("utility_facts") > left("utility_year_back"))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun smallPhoneWithLargeFontAndDarkModeStaysUsable() {
        seed()
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { ReceiptAppUi(vm) } } } }
        open(); click("utility_generate"); waitFor("utility_result"); capture("klein-dunkel"); click("utility_include_Heizkosten"); capture("klein-dunkel-kosten")
        ui.onNodeWithTag("utility_copy").performScrollTo().assertIsDisplayed()
    }
}

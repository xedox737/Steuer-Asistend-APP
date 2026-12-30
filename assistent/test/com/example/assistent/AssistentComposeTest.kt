package com.example.assistent

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.ui.*
import com.example.MainActivity
import com.example.app.gehirn.Notiz
import com.example.data.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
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

/** Assistent ohne KI: öffnen, fragen, zum Beleg springen, zurück. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AssistentComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val year = LocalDate.now().year

    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun waitGone(tag: String) { ui.waitUntilAndroidState(15_000) { !shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(600); ui.waitForIdle(); captureScreenRoboImage("build/reports/assistant/$name.png") }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun open() { ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input") }
    private fun ask(text: String) { ui.onNodeWithTag("assistant_input").performTextReplacement(text); ui.onNodeWithTag("assistant_send").performClick(); waitFor("assistant_answer") }
    private fun receipt(id: Int, vendor: String, date: String, amount: Double, sub: String, property: String = "haus-a") = Receipt(id = id, internalId = "r$id", aussteller = vendor, datum = date, uhrzeit = "", bruttobetrag = amount,
        hauptkategorie = "Betriebs- / Nebenkosten", unterkategorie = sub, kontoNr = "4900", beschreibung = "", propertyId = property, pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT")
    private fun seed() {
        listOf("a" to listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Erika Beispiel", 600.0, 60.0, "2024-01-01")), "b" to emptyList()).forEachIndexed { index, (id, units) ->
            ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71 + index, propertyId = "haus-$id", name = "Haus ${id.uppercase()}"), units) }
            ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-$id" } }
        }
        ui.runOnIdle { vm.notizSpeichern(Notiz("n-1", "Zähler steht im Keller")) {} }
        runBlocking {
            val dao = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO)).receiptDao()
            dao.insertReceipt(receipt(5, "Muster Versicherung AG", "$year-01-05", 420.0, "Gebäudeversicherung"))
            dao.insertReceipt(receipt(6, "Beispiel Versicherung", "$year-01-07", 80.5, "Sach- und Haftpflichtversicherung", "haus-b"))
            dao.insertReceipt(receipt(7, "Hausmeister Test", "$year-01-08", 85.0, "Hauswart/Hausmeister"))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 3 && vm.properties.value.count { it.propertyId.startsWith("haus-") } == 2 && vm.notizen.value.size == 1 }
    }

    @Test fun answersOverThePageAndLeadsToTheReceipt() {
        seed(); ui.runOnIdle { vm.setScreen(AppScreen.RECEIPTS_LIST) }; ui.waitForIdle(); capture("handy-knopf")
        open(); capture("handy-start"); ui.onNodeWithTag("assistant_send").assertIsNotEnabled()
        ask("Was habe ich $year für Versicherung ausgegeben?")
        ui.onNodeWithTag("assistant_sum", useUnmergedTree = true).assertTextContains("500,50", substring = true); capture("handy-antwort")
        // Die Wahl der Immobilie gilt sofort für die offene Antwort.
        tap("assistant_property"); ui.onNode(hasText("Haus A") and hasAnyAncestor(hasTestTag("assistant_property_choices"))).performClick()
        ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort?.zahl == 420.0 }; ui.waitForIdle()
        ui.activityRule.scenario.recreate(); waitFor("assistant_answer"); assertEquals(420.0, vm.assistent.stand.value.antwort!!.zahl!!, .001)
        tap("assistant_row_0"); waitGone("assistant"); assertEquals(5, vm.selectedReceiptDetailId.value); assertEquals(AppScreen.RECEIPT_DETAIL, vm.currentScreen.value)
        // Von Beleg zu Beleg, danach zurück zur Liste.
        open(); ask("Hausmeister"); tap("assistant_row_${vm.assistent.stand.value.antwort!!.zeilen.indexOfFirst { it.titel == "Hausmeister Test" && it.betrag != null }}"); waitGone("assistant"); assertEquals(7, vm.selectedReceiptDetailId.value)
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle(); assertEquals(AppScreen.RECEIPTS_LIST, vm.currentScreen.value)
        assertEquals("Fragen ändert nichts", 3, vm.receipts.value.size)
    }

    @Test fun returnsToTheUntouchedPageAndRemembersQuestions() {
        seed(); ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_Hilfe & FAQ")); ui.onNodeWithTag("more_item_Hilfe & FAQ").performClick(); waitGone("more_item_Hilfe & FAQ")
        open(); ask("Wo steht der Zähler?"); ui.onNodeWithText("Zähler steht im Keller").assertExists(); capture("handy-notiz")
        ui.onNodeWithTag("assistant_start").performClick(); waitFor("assistant_recent_0"); ui.onNodeWithTag("assistant_scroll").assertExists(); tap("assistant_recent_0"); waitFor("assistant_answer")
        ask("Welche Mieten sind offen?"); assertEquals(600.0, vm.assistent.stand.value.antwort!!.zahl!!, .001); assertEquals("Haus A · WE01", vm.assistent.stand.value.antwort!!.zeilen.single().titel); capture("handy-mieten")
        ask("Raumschiff"); ui.onNodeWithText("Dazu habe ich nichts gefunden.").assertExists()
        ui.onNodeWithTag("assistant_close").performClick(); waitGone("assistant"); assertFalse("Die Hilfe ist noch offen", shown("more_item_Hilfe & FAQ")); assertEquals(AppScreen.MORE, vm.currentScreen.value)
    }

    @Test fun opensMemoryAndAiSettings() {
        seed(); open(); ui.onNodeWithTag("assistant_ai_setup").performScrollTo(); capture("handy-einrichten"); tap("assistant_ai_setup"); waitGone("assistant"); waitFor("settings_ki")
        assertNull(vm.settingsPageRequested.value); ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; waitFor("settings_overview")
        open(); tap("assistant_suggestion_Im Gedächtnis nachsehen"); waitGone("assistant"); waitFor("gehirn")
    }

    @Test fun canBeHiddenAndShownAgain() {
        open(); ask("Raumschiff"); ui.runOnIdle { vm.openSettingsPage("ki") }; ui.onNodeWithTag("assistant_close").performClick(); waitGone("assistant"); waitFor("settings_ki")
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; waitFor("settings_overview")
        ui.onNodeWithTag("settings_overview").performScrollToNode(hasTestTag("display_assistant")); ui.onNodeWithTag("display_assistant").assertIsOn().performClick(); waitGone("assistant_button"); capture("handy-ausgeschaltet")
        ui.activityRule.scenario.recreate(); waitFor("settings_overview"); assertFalse(shown("assistant_button"))
        assertFalse("Bleibt nach einem Neustart aus", com.example.app.darstellung.DarstellungStore(ui.activity).laden().assistent)
        ui.runOnIdle { vm.setScreen(AppScreen.DASHBOARD) }; waitFor("dashboard"); assertFalse(shown("assistant_button"))
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("settings_overview"); ui.onNodeWithTag("settings_overview").performScrollToNode(hasTestTag("display_assistant"))
        ui.onNodeWithTag("display_assistant").assertIsOff().performClick(); waitFor("assistant_button"); assertFalse("Nur der Knopf kommt zurück", shown("assistant"))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun hidingClosesThePanel() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE); }; ui.waitForIdle(); ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.onNodeWithTag("more_item_App-Einstellungen").performClick(); waitFor("settings_overview")
        open(); ui.onNodeWithTag("settings_overview").performScrollToNode(hasTestTag("display_assistant")); capture("tablet-schalter"); ui.onNodeWithTag("display_assistant").performClick()
        waitGone("assistant"); assertFalse(shown("assistant_button")); assertFalse(vm.assistent.stand.value.offen)
    }

    @Test fun setupIsMissingWithoutTheAiModule() {
        val module = KiAnschluss.modul
        try { KiAnschluss.modul = null; open(); assertFalse(shown("assistant_ai_setup")) } finally { KiAnschluss.modul = module }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletKeepsThePageBeside() {
        seed(); open(); ui.onNodeWithTag("dashboard").assertExists(); capture("tablet-start")
        ask("Was habe ich $year für Versicherung ausgegeben?"); capture("tablet-antwort")
        tap("assistant_row_0"); ui.waitUntilAndroidState(15_000) { vm.currentScreen.value == AppScreen.RECEIPT_DETAIL }; ui.waitForIdle(); assertTrue("Die Leiste bleibt offen", shown("assistant")); capture("tablet-beleg")
        ui.onNodeWithTag("assistant_button").performClick(); waitGone("assistant")
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-port-night-240dpi", fontScale = 1.5f) fun narrowTabletUsesTheSheet() {
        seed(); open(); assertFalse(assistantBeside(800)); ask("Was habe ich $year ausgegeben?"); capture("tablet-hochkant-dunkel")
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() {
        seed(); capture("handy-dunkel-knopf"); open(); capture("handy-dunkel-start"); ask("Welche Rechnungen fehlen?"); capture("handy-dunkel-antwort"); ui.onNodeWithTag("assistant_send").assertIsDisplayed()
    }
}

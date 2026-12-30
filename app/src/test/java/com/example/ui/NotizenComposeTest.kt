package com.example.ui

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.app.gehirn.Notiz
import com.example.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Eigene Notizen: anlegen, ändern, löschen, am Beleg sehen und sichern. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class NotizenComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(400); ui.waitForIdle(); onView(isRoot()).captureRoboImage("build/reports/notes/$name.png") }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun type(tag: String, text: String) { ui.onNodeWithTag(tag).performScrollTo().performTextReplacement(text); ui.waitForIdle() }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun store(vararg notes: Notiz) {
        ui.runOnIdle { notes.forEach { vm.notizSpeichern(it) {} } }
        ui.waitUntilAndroidState(15_000) { vm.notizen.value.size == notes.size }
    }
    private fun seedReceipt() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", wohneinheiten = "WE01"), emptyList()) }
        runBlocking {
            AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO)).receiptDao().insertReceipt(Receipt(id = 5, internalId = "r5",
                aussteller = "Muster Hausmeister GmbH", datum = "2026-11-05", uhrzeit = "", bruttobetrag = 85.0, hauptkategorie = "Betriebs- / Nebenkosten",
                unterkategorie = "Hauswart/Hausmeister", kontoNr = "4900", beschreibung = "Winter", propertyId = "haus-a", pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT"))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 1 && vm.properties.value.any { it.propertyId == "haus-a" } }
    }
    private fun openMemory() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        waitFor("settings_overview"); tap("settings_row_gehirn"); waitFor("gehirn_notes")
    }

    @Test fun noteIsWrittenShownOnTheReceiptChangedAndDeleted() {
        seedReceipt(); openMemory(); tap("gehirn_notes"); waitFor("notes_empty"); capture("handy-leer")
        tap("note_add"); waitFor("note_detail"); ui.onNodeWithTag("note_save").performScrollTo().assertIsNotEnabled()
        type("note_text", "Kundennummer 4711"); type("note_vendor", "muster"); tap("note_vendor_Muster Hausmeister GmbH")
        ui.onNodeWithTag("note_vendor").assertTextContains("Muster Hausmeister GmbH")
        tap("note_property"); ui.onNode(hasText("Haus A") and hasAnyAncestor(hasTestTag("note_property_choices"))).performClick(); ui.waitForIdle()
        ui.activityRule.scenario.recreate(); waitFor("note_detail"); ui.onNodeWithTag("note_text").assertTextContains("Kundennummer 4711"); capture("handy-bearbeiten")
        tap("note_save"); waitFor("notes_list"); capture("handy-liste")
        val note = vm.notizen.value.single(); assertEquals("haus-a", note.propertyId)

        ui.runOnIdle { vm.openReceiptDetail(5, AppScreen.RECEIPTS_LIST) }; waitFor("receipt_note")
        ui.onNodeWithTag("receipt_note").performScrollTo(); ui.onNodeWithText("Kundennummer 4711").assertExists(); capture("handy-beleg")
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("notes_list")

        // Ungespeichertes geht nur nach Rückfrage verloren.
        tap("note_${note.id}"); type("note_text", "Neue Nummer 4712"); back(); ui.onNodeWithText("Weiter bearbeiten").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("note_text").assertTextContains("Neue Nummer 4712"); back(); ui.onNodeWithTag("note_discard").performClick(); waitFor("notes_list")
        assertEquals(note, vm.notizen.value.single())
        tap("note_${note.id}"); type("note_text", "Neue Nummer 4712"); tap("note_save"); waitFor("notes_list")
        assertEquals(note.id to "Neue Nummer 4712", vm.notizen.value.single().let { it.id to it.text })
        tap("note_${note.id}"); tap("note_delete"); ui.onNodeWithText("Abbrechen").performClick(); assertEquals(1, vm.notizen.value.size)
        tap("note_delete"); ui.onNodeWithTag("note_delete_confirm").performClick(); waitFor("notes_empty"); assertTrue(vm.notizen.value.isEmpty())
        back(); waitFor("gehirn")
    }

    @Test fun searchFindsNotesAndBackupRestoresThem() {
        store(Notiz("n-1", "Zähler steht im Keller"), Notiz("n-token-2", "Absprache", "Muster")); val before = vm.notizen.value
        openMemory(); ui.onNodeWithText("2 Notizen").assertExists()
        ui.onNodeWithTag("gehirn_search").performTextReplacement("zaehler"); waitFor("gehirn_found_notes"); tap("note_n-1"); waitFor("note_detail")
        ui.onNodeWithTag("note_text").assertTextContains("Zähler steht im Keller"); back(); back(); waitFor("gehirn")

        val prefs = PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs")
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(ui.activity, it) }
        ui.runOnIdle { vm.learnVendorRule("Bauhaus", "Reparaturkosten", "Material", "4830") }; ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.size == 1 }
        ui.runOnIdle { vm.gehirnVergessen(setOf("Bauhaus")) }; ui.waitUntilAndroidState(15_000) { vm.learnedRules.value.isEmpty() }
        assertEquals("Vergessen löscht keine Notizen", before, vm.notizen.value); assertFalse(vm.getUserLearnedRulesPromptContext().contains("Keller"))
        prefs.edit().clear().putString("notiz_kaputt", "{").commit(); vm.loadLearnedRules(); ui.waitUntilAndroidState(15_000) { vm.notizen.value.isEmpty() }
        assertTrue("Unlesbares bleibt gespeichert", prefs.contains("notiz_kaputt"))
        repeat(2) { PersistentPreferenceInventory.restorePayload(ui.activity, payload) }
        vm.loadLearnedRules(); ui.waitUntilAndroidState(15_000) { vm.notizen.value == before }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletAsksBeforeSwitchingWithUnsavedText() {
        store(Notiz("n-1", "Erste"), Notiz("n-2", "Zweite")); openMemory(); tap("gehirn_notes"); waitFor("notes_list")
        tap("note_n-1"); type("note_text", "Geändert"); tap("note_n-2"); ui.onNodeWithTag("note_discard").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("note_text").assertTextContains("Zweite"); capture("tablet")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-night-320dpi", fontScale = 1.5f) fun largeFontInDarkModeStaysReadable() {
        store(Notiz("n-1", "Kundennummer 4711, Ansprechpartner im Büro", "Muster Hausmeister", geaendert = "")); openMemory(); tap("gehirn_notes"); waitFor("notes_list"); capture("dunkel-liste")
        tap("note_n-1"); waitFor("note_detail"); capture("dunkel-notiz")
    }
}

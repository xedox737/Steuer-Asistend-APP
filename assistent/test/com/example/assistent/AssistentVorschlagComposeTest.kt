package com.example.assistent

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.ui.*
import com.example.MainActivity
import com.example.data.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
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

/** Vorschläge des Assistenten: ansehen, ändern, übernehmen, zurücknehmen. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AssistentVorschlagComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val year = LocalDate.now().year
    private val repair = "Renovierungs- / Reparaturkosten & Investitionen"

    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun waitGone(tag: String) { ui.waitUntilAndroidState(15_000) { !shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(600); ui.waitForIdle(); captureScreenRoboImage("build/reports/assistant/$name.png") }
    /** Auf dem Handy ist der Assistent ein eigenes Fenster. */
    private fun back() { ui.runOnIdle { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun choose(tag: String, text: String) { tap(tag); ui.onNode(hasText(text) and hasAnyAncestor(hasTestTag("${tag}_choices"))).performScrollTo().performClick(); ui.waitForIdle() }
    private fun ask(text: String) { ui.onNodeWithTag("assistant_input").performTextReplacement(text); ui.onNodeWithTag("assistant_send").performClick(); waitFor("assistant_answer") }
    private fun receipt(id: Int, main: String = repair, sub: String = "Sanitär", property: String = "haus-a", unit: String = "") = Receipt(id = id, internalId = "r$id", aussteller = "Sanitär Beispiel GmbH", datum = "$year-01-0$id", uhrzeit = "", bruttobetrag = 245.0,
        hauptkategorie = main, unterkategorie = sub, kontoNr = "4800", beschreibung = "", propertyId = property, wohneinheit = unit, pruefstatus = if (main.isEmpty()) "ZU_PRUEFEN" else "GEPRUEFT", exportStatus = if (main.isEmpty()) "ENTWURF" else "EXPORTBEREIT")
    private fun saved(id: Int) = vm.receipts.value.first { it.id == id }
    private fun seed() {
        listOf("a" to listOf("WE01", "WE02"), "b" to listOf("WE01")).forEachIndexed { index, (id, units) ->
            ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71 + index, propertyId = "haus-$id", name = "Haus ${id.uppercase()}"), units.map { WohneinheitStatus(it, it, "Leerstand", "", 0.0, 0.0, "") }) }
            ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-$id" } }
        }
        runBlocking {
            val dao = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO)).receiptDao()
            listOf(receipt(1), receipt(2), receipt(3, "", "", "")).forEach { dao.insertReceipt(it) }
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 3 && vm.properties.value.count { it.propertyId.startsWith("haus-") } == 2 }
    }
    private fun openWithReceipt() { seed(); ui.runOnIdle { vm.openReceiptDetail(3, AppScreen.RECEIPTS_LIST) }; ui.waitForIdle(); ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input") }

    @Test fun suggestsAppliesAndUndoesForTheOpenReceipt() {
        openWithReceipt(); capture("vorschlag-start"); val before = saved(3)
        ask("Ordne den Beleg der WE01 in Haus A zu und mach ihn fertig"); waitFor("assistant_proposal_3"); capture("vorschlag-karte"); assertEquals("Ein Vorschlag ändert nichts", before, saved(3)); assertTrue(vm.assistentAenderungen.eintraege.value.isEmpty())
        tap("assistant_accept_3"); waitFor("assistant_undo_3")
        ui.waitUntilAndroidState(15_000) { saved(3).propertyId == "haus-a" }; saved(3).let { assertEquals(listOf("WE01", "Sanitär", "GEPRUEFT", "EXPORTBEREIT", "OFFEN"), listOf(it.wohneinheit, it.unterkategorie, it.pruefstatus, it.exportStatus, it.freigabestatus)); assertTrue(it.unitId.isNotBlank()); assertEquals(before.bruttobetrag, it.bruttobetrag, 0.0) }
        assertTrue(vm.learnedRules.value.any { it.aussteller == "Sanitär Beispiel GmbH" }); ui.onNodeWithTag("assistant_undo_3").performScrollTo(); capture("vorschlag-uebernommen")
        // Der Eintrag ist in der Sicherung enthalten und wieder lesbar.
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(ui.activity, it) }; PersistentPreferenceInventory.validatePayload(payload)
        val entry = vm.assistentAenderungen.eintraege.value.single(); assertTrue(payload.getJSONObject("learnedRulePrefs").has("protokoll_${entry.id}"))
        assertEquals(entry, ProtokollPrefsSpeicher(PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs")).alle().single())
        ui.onNodeWithTag("assistant_start").performClick(); ui.waitForIdle(); tap("assistant_history"); waitFor("assistant_log"); capture("vorschlag-protokoll"); tap("assistant_log_undo_${entry.id}")
        ui.waitUntilAndroidState(15_000) { saved(3).propertyId == before.propertyId }; ui.waitForIdle(); saved(3).let { assertEquals(before.copy(displayId = it.displayId), it) }; assertTrue("Auch das Gelernte ist zurück", vm.learnedRules.value.isEmpty()); capture("vorschlag-zurueckgenommen")
        back(); waitGone("assistant_log"); assertTrue(shown("assistant")); back(); waitGone("assistant"); assertEquals(AppScreen.RECEIPT_DETAIL, vm.currentScreen.value)
    }

    @Test fun canBeChangedBeforeAccepting() {
        openWithReceipt(); tap("assistant_suggestion_Diesen Beleg zuordnen"); waitFor("assistant_proposal_3"); tap("assistant_change_3")
        choose("assistant_edit_property_3", "Haus B"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort!!.vorschlaege.single().neu.propertyId == "haus-b" }; ui.waitForIdle()
        choose("assistant_edit_unit_3", "WE01"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort!!.vorschlaege.single().neu.einheit == "WE01" }; ui.waitForIdle()
        tap("assistant_edit_category_3"); assertTrue(shown("receipt_step_category_choices")); capture("vorschlag-aendern"); assertEquals("", saved(3).propertyId)
        back(); assertTrue("Zurück schließt erst das Menü", shown("assistant_editor_3") && !vm.assistent.stand.value.erledigt.containsKey("3")); assertFalse(shown("receipt_step_category_choices"))
        tap("assistant_accept_3"); ui.waitUntilAndroidState(15_000) { saved(3).propertyId == "haus-b" }; assertEquals("ZU_PRUEFEN", saved(3).pruefstatus); assertEquals("Sanitär", saved(3).unterkategorie)
    }

    @Test fun listLeadsToSuggestionsAndSettingsShowTheLog() {
        seed(); ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input"); ask("Belege ohne Zuordnung"); tap("assistant_next"); waitFor("assistant_proposal_3"); capture("vorschlag-liste")
        tap("assistant_accept_3"); waitFor("assistant_undo_3"); ui.onNodeWithTag("assistant_close").performClick(); waitGone("assistant")
        ui.runOnIdle { vm.openSettingsPage("ki") }; waitFor("settings_ki"); ui.onNodeWithTag("settings_ki").performScrollToNode(hasTestTag("settings_row_protocol")); ui.onNodeWithTag("settings_row_protocol").performClick(); waitFor("assistant_log"); capture("einstellungen-protokoll")
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; waitFor("settings_ki")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletShowsTheReceiptBeside() {
        openWithReceipt(); ask("Ordne ihn Haus A zu"); waitFor("assistant_proposal_3"); capture("tablet-vorschlag"); tap("assistant_accept_3"); waitFor("assistant_undo_3"); assertEquals(AppScreen.RECEIPT_DETAIL, vm.currentScreen.value); capture("tablet-uebernommen")
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() {
        openWithReceipt(); ask("Ordne ihn Haus A zu und mach ihn fertig"); waitFor("assistant_proposal_3"); capture("vorschlag-dunkel"); ui.onNodeWithTag("assistant_accept_3").performScrollTo().assertIsDisplayed(); capture("vorschlag-dunkel-unten")
    }

    private fun booking(id: String) = vm.bankTransactions.value.first { it.transactionId == id }
    private fun seedBank(): AppDatabase {
        seed(); val database = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
        runBlocking {
            database.bankDao().upsertAccount(BankAccount(accountId = "giro", displayName = "Girokonto"))
            database.receiptDao().insertReceipt(receipt(4).copy(aussteller = "Dach Muster GmbH", bruttobetrag = 612.5, unterkategorie = "Dach"))
            database.bankDao().insertTransactions(listOf(BankTransaction("t-bad", "giro", "$year-01-20", amount = -89.9, counterparty = "Sanitär Beispiel GmbH", purpose = "Wartung"),
                BankTransaction("t-dach", "giro", "$year-01-05", amount = -612.5, counterparty = "Dach Muster GmbH", purpose = "Rechnung"),
                BankTransaction("t-markt", "giro", "$year-01-06", amount = -23.4, counterparty = "Supermarkt Muster", purpose = "Einkauf")))
        }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.size == 3 && vm.receipts.value.size == 4 }
        return database
    }
    private fun openWithBooking(id: String): AppDatabase = seedBank().also { ui.runOnIdle { vm.openBankTransactionDetails(id) }; waitFor("bank_transaction_detail"); ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input") }

    @Test fun bookingListConnectsAReceiptAndUndoesIt() {
        val database = seedBank(); ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input"); ask("Vorschläge für offene Buchungen"); waitFor("assistant_proposal_t-dach"); capture("buchung-liste")
        assertTrue(shown("assistant_proposal_t-bad")); assertFalse("Unbekanntes wird nicht geraten", shown("assistant_proposal_t-markt"))
        val receipt = saved(4); val before = booking("t-dach"); assertTrue(runBlocking { database.bankDao().getAllLinks() }.isEmpty())
        tap("assistant_accept_t-dach"); waitFor("assistant_undo_t-dach"); ui.waitUntilAndroidState(15_000) { booking("t-dach").reconciliationStatus == BankReconciliationStatus.MATCHED }
        assertEquals(4, runBlocking { database.bankDao().getAllLinks() }.single().receiptId); ui.onNodeWithTag("assistant_undo_t-dach").performScrollTo(); capture("buchung-uebernommen")
        val entry = vm.assistentAenderungen.eintraege.value.single(); assertEquals(entry, ProtokollPrefsSpeicher(PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs")).alle().single())
        ui.onNodeWithTag("assistant_start").performClick(); ui.waitForIdle(); tap("assistant_history"); waitFor("assistant_log"); capture("buchung-protokoll"); tap("assistant_log_undo_${entry.id}")
        ui.waitUntilAndroidState(15_000) { booking("t-dach").reconciliationStatus == BankReconciliationStatus.OPEN && saved(4).zahlungsart == receipt.zahlungsart }
        assertTrue(runBlocking { database.bankDao().getAllLinks() }.isEmpty()); assertEquals(before, booking("t-dach").copy(updatedAt = before.updatedAt)); assertEquals(receipt, saved(4).copy(displayId = receipt.displayId))
    }

    @Test fun openBookingCanBeChangedBeforeAccepting() {
        openWithBooking("t-bad"); capture("buchung-start"); tap("assistant_suggestion_bank"); waitFor("assistant_proposal_t-bad"); capture("buchung-karte"); tap("assistant_change_t-bad")
        choose("assistant_edit_property_t-bad", "Haus B"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort!!.buchungsvorschlaege.single().propertyId == "haus-b" }; ui.waitForIdle(); capture("buchung-aendern")
        choose("assistant_edit_kind_t-bad", "Privat, nicht auswerten"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort!!.buchungsvorschlaege.single().art == com.example.assistent.regeln.Buchungsart.PRIVAT }; ui.waitForIdle()
        assertFalse("Privates braucht keine Immobilie", shown("assistant_edit_property_t-bad")); assertEquals(BankTransactionClassification.NORMAL, booking("t-bad").classification)
        tap("assistant_accept_t-bad"); waitFor("assistant_undo_t-bad"); ui.waitUntilAndroidState(15_000) { booking("t-bad").classification == BankTransactionClassification.PRIVATE_IGNORED }; assertEquals("", booking("t-bad").propertyId)
        tap("assistant_undo_t-bad"); ui.waitUntilAndroidState(15_000) { booking("t-bad").classification == BankTransactionClassification.NORMAL }
        back(); waitGone("assistant"); assertTrue("Die Buchung bleibt offen", shown("bank_transaction_detail"))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletShowsTheBookingBeside() {
        openWithBooking("t-bad"); ask("Ordne sie Haus A zu"); waitFor("assistant_proposal_t-bad"); capture("tablet-buchung"); tap("assistant_accept_t-bad"); waitFor("assistant_undo_t-bad")
        ui.waitUntilAndroidState(15_000) { booking("t-bad").propertyId == "haus-a" }; assertEquals(BankReconciliationStatus.OPEN, booking("t-bad").reconciliationStatus); assertTrue(shown("bank_transaction_detail"))
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun bookingFitsInLargeDarkFont() {
        openWithBooking("t-bad"); ask("Diese Buchung ist eine Umbuchung"); waitFor("assistant_proposal_t-bad"); capture("buchung-dunkel"); ui.onNodeWithTag("assistant_accept_t-bad").performScrollTo().assertIsDisplayed(); capture("buchung-dunkel-unten")
    }
}

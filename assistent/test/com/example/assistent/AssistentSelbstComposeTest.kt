package com.example.assistent

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.MainActivity
import com.example.assistent.regeln.*
import com.example.data.*
import com.example.ui.*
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

/** „Aus / Vorschlagen / Selbst“ je Aufgabe, mit echter Datenbank und Oberfläche. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AssistentSelbstComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val year = LocalDate.now().year
    private val garden = "Betriebs- / Nebenkosten"

    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(600); ui.waitForIdle(); captureScreenRoboImage("build/reports/assistant/$name.png") }
    private fun until(what: String, check: () -> Boolean) = try { ui.waitUntilAndroidState(20_000, check) } catch (e: Throwable) { throw AssertionError(what, e) }
    private fun receipt(id: Int, property: String = "", main: String = "") = Receipt(id = id, internalId = "r$id", aussteller = "Garten Muster", datum = "$year-01-0$id", uhrzeit = "", bruttobetrag = 80.0 + id,
        hauptkategorie = main, unterkategorie = if (main.isEmpty()) "" else "Gartenpflege", kontoNr = "", beschreibung = "", propertyId = property, pruefstatus = "ZU_PRUEFEN", exportStatus = "ENTWURF")
    private fun add(receipt: Receipt) = runBlocking { db.receiptDao().insertReceipt(receipt); Unit }
    private fun saved(id: Int) = runBlocking { db.receiptDao().getReceiptById(id)!! }
    private fun entries() = vm.assistentAenderungen.eintraege.value
    private fun known(task: Aufgabe) = vm.assistentSelbst.bekannt(task)
    private fun page() { ui.runOnIdle { vm.openSettingsPage("ki") }; waitFor("settings_ki"); ui.onNodeWithTag("settings_row_autonomy").performScrollTo().performClick(); waitFor("settings_autonomy") }
    private fun choose(task: Aufgabe, freedom: Freiheit) {
        val option = hasText(freedom.titel) and hasAnyAncestor(hasTestTag("autonomy_${task.name}"))
        ui.onNode(option).performScrollTo().performClick(); ui.waitForIdle(); ui.onNode(option).assertIsSelected(); assertEquals(freedom, vm.assistentSelbst.stand.value.freiheiten[task])
    }
    private fun seed(vararg receipts: Receipt) {
        listOf("a", "b").forEachIndexed { index, id ->
            ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71 + index, propertyId = "haus-$id", name = "Haus ${id.uppercase()}"), listOf(WohneinheitStatus("WE01", "WE01", "Leerstand", "", 0.0, 0.0, ""))) }
            until("Haus $id") { vm.properties.value.any { it.propertyId == "haus-$id" } }
        }
        // Eine feste Regel des Nutzers ist sicheres Wissen.
        ui.runOnIdle { vm.gehirnSpeichern(LearnedVendorRule("Garten Muster", garden, "Gartenpflege", "", eigene = true, propertyId = "haus-a"), true) {} }; until("Regel") { vm.learnedRules.value.any { it.eigene } }
        receipts.forEach(::add); ui.waitForIdle()
    }

    @Test fun suggestsByDefaultAndHandlesOnlyNewReceipts() {
        seed(receipt(1)); page(); capture("selbst-seite"); Aufgabe.entries.forEach { assertEquals(Freiheit.VORSCHLAGEN, vm.assistentSelbst.stand.value.freiheiten[it]) }
        assertEquals("Ohne Freigabe wird nichts beobachtet", null, known(Aufgabe.BELEGE))
        choose(Aufgabe.BELEGE, Freiheit.SELBST); until("Bestand gemerkt") { known(Aufgabe.BELEGE) == setOf("r1") }; capture("selbst-seite-gewaehlt")
        val rule = vm.learnedRules.value
        add(receipt(2)); until("Neuer Beleg erledigt") { entries().size == 1 }
        saved(2).let { assertEquals(listOf("haus-a", garden, "Gartenpflege"), listOf(it.propertyId, it.hauptkategorie, it.unterkategorie)); assertEquals("Prüfen und freigeben bleibt beim Nutzer", listOf("ZU_PRUEFEN", "ENTWURF", "OFFEN"), listOf(it.pruefstatus, it.exportStatus, it.freigabestatus)) }
        assertEquals("Vorhandenes bleibt", "", saved(1).propertyId); assertTrue(entries().single().selbst); assertEquals("Aus Eigenem wird nichts gelernt", rule, vm.learnedRules.value)
        // Der Knopf zeigt es, das Protokoll nennt es und nimmt es zurück; danach fasst er den Beleg nicht mehr an.
        val button = "Assistent öffnen, 1 Änderung selbst erledigt"; ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithContentDescription(button).fetchSemanticsNodes().isNotEmpty() }; ui.onNodeWithTag("assistant_button_done", useUnmergedTree = true).assertExists(); capture("selbst-knopf")
        ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_self_done"); capture("selbst-start"); ui.onNodeWithTag("assistant_self_done").performScrollTo().performClick(); val entry = entries().single(); waitFor("assistant_log_self_${entry.id}"); capture("selbst-protokoll")
        ui.onNodeWithTag("assistant_log_undo_${entry.id}").performScrollTo().performClick(); until("Zurückgenommen") { saved(2).propertyId.isEmpty() && entries().single().zurueckgenommen.isNotEmpty() }
        add(receipt(3)); until("Nächster Beleg erledigt") { entries().size == 2 }; assertEquals("", saved(2).propertyId); assertEquals("haus-a", saved(3).propertyId)
        // Der Eintrag bleibt lesbar, die Freigabe bleibt auf dem Gerät.
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(ui.activity, it) }; PersistentPreferenceInventory.validatePayload(payload)
        assertFalse("freiheit_" in payload.toString()); assertEquals(entries(), ProtokollPrefsSpeicher(PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs")).alle())
    }

    @Test fun restoredDataAndUnsureThingsAreLeftAlone() {
        seed(receipt(1)); vm.assistentSelbst.setzen(Aufgabe.BELEGE, Freiheit.SELBST); until("Bestand gemerkt") { known(Aufgabe.BELEGE) != null }
        ui.runOnIdle { vm.assistentSitzung!!.bestandErsetzt() }; add(receipt(2)); until("Neu gemerkt") { known(Aufgabe.BELEGE) == setOf("r1", "r2") }; assertEquals("", saved(2).propertyId)
        add(receipt(3).copy(aussteller = "Unbekannt AG")); until("Angesehen") { "r3" in known(Aufgabe.BELEGE).orEmpty() }; assertEquals("", saved(3).propertyId); assertTrue(entries().isEmpty())
        // Ausgeblendet heißt: Er tut nichts.
        ui.runOnIdle { vm.setDarstellung(vm.darstellung.value.copy(assistent = false)) }; add(receipt(4)); page(); waitFor("autonomy_hidden"); Thread.sleep(2500); ui.waitForIdle(); assertFalse("r4" in known(Aufgabe.BELEGE).orEmpty()); assertEquals("", saved(4).propertyId)
    }

    @Test fun deadlinesAreEnteredAndSwitchedOffTasksStaySilent() {
        seed(); vm.assistentSelbst.setzen(Aufgabe.FRISTEN, Freiheit.SELBST); vm.assistentSelbst.setzen(Aufgabe.BELEGE, Freiheit.AUS); until("Bestand gemerkt") { known(Aufgabe.FRISTEN) != null }
        val next = year + 1; val doc = ManagedDocument("doc-1", "haus-a", documentType = "GRUNDSTEUERDOKUMENT", documentDate = "$next-01-05", title = "Grundsteuerbescheid", originalFilename = "bescheid.txt", migrationStatus = "SYNCED")
        runBlocking { db.managedDocumentDao().upsert(doc) }; Thread.sleep(2500); assertFalse("Ohne Text noch nicht angesehen", "doc-1" in known(Aufgabe.FRISTEN).orEmpty())
        runBlocking { db.managedDocumentDao().upsert(doc.copy(ocrStatus = "ERFOLGREICH", ocrText = "Bescheid vom 05.01.$next. Die Grundsteuer ist fällig am 15.05.$next. Einspruch innerhalb eines Monats möglich.")) }
        until("Frist eingetragen") { PropertyTaskStore.load(ui.activity, "haus-a").isNotEmpty() && entries().isNotEmpty() }
        assertEquals("Gerechnete Fristen bleiben Vorschläge", listOf("$next-05-15"), PropertyTaskStore.load(ui.activity, "haus-a").map { it.dueDate })
        add(receipt(1)); until("Beleg") { vm.receipts.value.isNotEmpty() }; ui.runOnIdle { vm.openReceiptDetail(1, AppScreen.RECEIPTS_LIST) }; ui.waitForIdle()
        ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input"); assertFalse(shown("assistant_suggestion_Diesen Beleg zuordnen"))
        ui.onNodeWithTag("assistant_input").performTextReplacement("Diesen Beleg zuordnen"); ui.onNodeWithTag("assistant_send").performClick(); waitFor("assistant_answer"); capture("selbst-aus")
        assertEquals(Aufgabe.BELEGE.aus, vm.assistent.stand.value.antwort!!.text)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tablet() { page(); choose(Aufgabe.FRISTEN, Freiheit.SELBST); capture("selbst-tablet") }
    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() { page(); capture("selbst-dunkel-gross") }
}

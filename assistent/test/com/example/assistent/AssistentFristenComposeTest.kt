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
import java.time.format.DateTimeFormatter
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

/** Fristen aus Dokumenten als Aufgaben: ansehen, ändern, übernehmen, zurücknehmen. Alle Texte sind erfunden. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AssistentFristenComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val year = LocalDate.now().year + 1

    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun waitGone(tag: String) { ui.waitUntilAndroidState(15_000) { !shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(600); ui.waitForIdle(); captureScreenRoboImage("build/reports/assistant/$name.png") }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun tasks() = PropertyTaskStore.load(ui.activity, "haus-a")
    private fun proposals() = vm.assistent.stand.value.antwort!!.fristvorschlaege
    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A"), listOf(WohneinheitStatus("WE01", "WE01", "Leerstand", "", 0.0, 0.0, ""))) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-a" } }
        runBlocking {
            AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO)).managedDocumentDao().upsert(ManagedDocument("doc-steuer", "haus-a", documentType = "GRUNDSTEUERDOKUMENT", documentDate = "$year-01-05",
                title = "Grundsteuerbescheid $year", originalFilename = "bescheid.txt", ocrStatus = "ERFOLGREICH", migrationStatus = "SYNCED", ocrText = "Stadt Musterstadt\n[Seite 1] Die Grundsteuer ist fällig am 15.02. und 15.05.$year. Bitte geben Sie das Kassenzeichen an."))
        }
    }
    private fun openWithDocument() { seed(); ui.runOnIdle { vm.openManagedDocument("doc-steuer") }; ui.waitUntilAndroidState(15_000) { vm.shownDocumentId.value == "doc-steuer" }; ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input") }
    private fun suggest(): List<String> { tap("assistant_suggestion_document"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort != null }; ui.waitForIdle(); return proposals().map { it.aufgabe.id } }

    @Test fun deadlinesBecomeTasksOnlyAfterAcceptingAndCanBeUndone() {
        openWithDocument(); capture("frist-start"); val (first, second) = suggest(); waitFor("assistant_proposal_$first"); capture("frist-karte")
        ui.onNodeWithTag("assistant_source_$first").assertExists(); assertTrue("Ein Vorschlag ändert nichts", tasks().isEmpty())
        tap("assistant_accept_$first"); waitFor("assistant_undo_$first"); assertEquals(listOf("$year-02-15"), tasks().map { it.dueDate }); assertTrue("15.02." in tasks().single().note)
        val entry = vm.assistentAenderungen.eintraege.value.single(); assertEquals(entry, ProtokollPrefsSpeicher(PersistentPreferenceInventory.open(ui.activity, "ki_learned_rules_prefs")).alle().single())
        tap("assistant_accept_$second"); waitFor("assistant_undo_$second"); assertEquals(2, tasks().size); capture("frist-uebernommen")
        // Eine erledigte Aufgabe nimmt der Assistent nicht mehr zurück.
        PropertyTaskStore.upsert(ui.activity, tasks().first { it.id == second }.copy(done = true)); tap("assistant_undo_$second"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.fehler.containsKey(second) }; assertEquals(2, tasks().size)
        ui.onNodeWithTag("assistant_start").performClick(); ui.waitForIdle(); tap("assistant_history"); waitFor("assistant_log"); capture("frist-protokoll"); tap("assistant_log_undo_${entry.id}")
        ui.waitUntilAndroidState(15_000) { tasks().map { it.id } == listOf(second) }
    }

    @Test fun titleAndDateCanBeChangedBeforeAccepting() {
        openWithDocument(); val id = suggest().first(); tap("assistant_change_$id"); capture("frist-aendern")
        ui.onNodeWithTag("assistant_edit_title_$id").performScrollTo().performTextReplacement("Grundsteuer überweisen"); ui.waitForIdle()
        ui.onNodeWithTag("assistant_edit_due_$id").performScrollTo().performTextReplacement(LocalDate.of(year, 2, 10).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))); ui.waitForIdle()
        tap("assistant_accept_$id"); waitFor("assistant_undo_$id"); assertEquals("Grundsteuer überweisen" to "$year-02-10", tasks().single().let { it.title to it.dueDate })
    }

    @Test fun damagedTaskListIsNotOverwritten() {
        openWithDocument(); val id = suggest().first(); val prefs = PersistentPreferenceInventory.open(ui.activity, PropertyTaskStore.PREFS); prefs.edit().putString("tasks_haus-a", "kaputt").commit()
        tap("assistant_accept_$id"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.fehler.containsKey(id) }
        assertEquals("kaputt", prefs.getString("tasks_haus-a", "")); assertTrue(vm.assistentAenderungen.eintraege.value.isEmpty())
    }

    @Test fun cardOpensTheDocument() {
        seed(); ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input"); ui.onNodeWithTag("assistant_input").performTextReplacement("Fristen aus Dokumenten vorschlagen"); ui.onNodeWithTag("assistant_send").performClick()
        ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort != null }; ui.waitForIdle(); val id = proposals().first().aufgabe.id
        ui.onNode(hasText("Dokument öffnen") and hasAnyAncestor(hasTestTag("assistant_proposal_$id"))).performScrollTo().performClick()
        waitGone("assistant"); ui.waitUntilAndroidState(15_000) { vm.shownDocumentId.value == "doc-steuer" }; ui.onNodeWithText("Dokumentdetail").assertExists()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletShowsTheDocumentBeside() {
        openWithDocument(); val id = suggest().first(); capture("tablet-frist"); tap("assistant_accept_$id"); waitFor("assistant_undo_$id"); assertEquals("doc-steuer", vm.shownDocumentId.value)
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() {
        openWithDocument(); val id = suggest().first(); capture("frist-dunkel"); ui.onNodeWithTag("assistant_accept_$id").performScrollTo().assertIsDisplayed(); capture("frist-dunkel-unten")
    }
}

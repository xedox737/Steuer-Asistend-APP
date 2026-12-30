package com.example.verbesserungen

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.ui.*
import com.example.util.DiagnosticLog
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class VerbesserungenComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val modul = object : ExternalResource() {
        override fun before() {
            VerbesserungenModul.neuBeginnen(); VerbesserungenAnschluss.modul = VerbesserungenAnschluss.laden()
            // Vorgeschichte: drei Belege nachträglich geändert, zweimal ein fehlgeschlagener Import.
            val alt = System.currentTimeMillis() - 86_400_000L; var i = 0
            Aufzeichnung(File(RuntimeEnvironment.getApplication().noBackupFilesDir, "verbesserungen"), jetzt = { alt + 1000L * i++ }).apply {
                merken(Art.START); merken(Art.SEITE, "bank"); repeat(2) { merken(Art.FEHLER, "Bankimport") }
                repeat(4) { merken(Art.BELEG_NEU, zahl = it) }; repeat(3) { merken(Art.KORREKTUR, "kategorie", it) }; merken(Art.PAUSE); warten()
            }
        }
        override fun after() { VerbesserungenAnschluss.modul = null; VerbesserungenModul.neuBeginnen() }
    }
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val speicher get() = VerbesserungenModul.aufzeichnung(ui.activity)

    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }; ui.waitForIdle() }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun seiten() = speicher.ereignisse().filter { it.art == Art.SEITE }.map { it.wo }
    private fun besuche(seite: String) { ui.mainClock.advanceTimeBy(600); ui.waitUntilAndroidState(10_000) { seiten().lastOrNull() == seite } }
    private fun open() {
        ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_Verbesserungen")); ui.onNodeWithTag("more_item_Verbesserungen").performClick()
        waitFor("vorschlag_KORREKTUR:kategorie")
    }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(400); ui.waitForIdle(); onView(isRoot()).captureRoboImage("build/reports/verbesserungen/$name.png") }

    @Test fun suggestionIsRatedReportedAndShared() {
        open(); ui.onNodeWithTag("verbesserungen_share").performScrollTo().assertIsNotEnabled(); ui.onNodeWithTag("verbesserungen_privacy").performScrollTo(); capture("handy")
        tap("vorschlag_KORREKTUR:kategorie"); ui.onNodeWithText("Woran die App das merkt").assertIsDisplayed(); ui.onNodeWithTag("vorschlag_ki").assertDoesNotExist()
        ui.onNodeWithText("Wichtig").performClick(); capture("handy-vorschlag")
        tap("vorschlag_bericht"); ui.onNodeWithTag("verbesserungen_bericht").assertIsDisplayed()
        tap("vorschlag_FEHLER:Bankimport"); tap("vorschlag_verwerfen"); ui.onNodeWithTag("vorschlag_FEHLER:Bankimport").assertDoesNotExist()
        tap("verbesserungen_share")
        val text = shadowOf(ui.activity).nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text, "1. Kategorie früher abfragen (wichtig)" in text && "- 3 Belege: Kategorie erst nach dem Speichern geändert" in text && "Bankimport" !in text)
        // Bewertungen überstehen den Neustart.
        speicher.warten(); VerbesserungenModul.neuBeginnen()
        assertEquals(Urteil(imBericht = true, wichtig = 2), speicher.stand.value.urteile["KORREKTUR:kategorie"])
    }

    @Test fun pagesAreRecordedByFixedNamesAndIdeasRememberThePage() {
        besuche("dashboard"); ui.runOnIdle { vm.setScreen(AppScreen.BANK) }; besuche("bank")
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle(); tapMore("Hilfe & FAQ"); besuche("help_faq"); back(); besuche("more")
        open(); tap("idee_neu"); ui.onNodeWithTag("idee_seite").assertTextEquals("Seite: Hilfe")
        ui.onNodeWithTag("idee_text").performTextInput("Größere Schrift"); tap("idee_speichern")
        ui.onNodeWithText("Größere Schrift").performScrollTo().assertIsDisplayed(); ui.onNodeWithText("Bericht teilen (1)").performScrollTo().assertIsEnabled()
        tap("verbesserungen_delete"); ui.onNodeWithTag("verbesserungen_delete_confirm").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Größere Schrift").assertDoesNotExist(); assertEquals(Stand(), speicher.stand.value)
        assertFalse(speicher.ereignisse().any { it.art == Art.KORREKTUR })
        back(); ui.onNodeWithTag("more_menu").assertIsDisplayed()
    }
    private fun tapMore(id: String) { ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_$id")); ui.onNodeWithTag("more_item_$id").performClick(); ui.waitForIdle() }

    @Test fun backgroundErrorsAreCountedAndTheAppRunsWithoutTheModule() {
        DiagnosticLog.e("PdfExporter", "Failed to generate PDF"); assertEquals("PdfExporter: Failed to generate PDF", speicher.ereignisse().last { it.art == Art.MELDUNG }.wo)
        VerbesserungenAnschluss.modul = null
        ui.runOnIdle { ui.activity.recreate() }; ui.waitForIdle(); ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.onNodeWithTag("more_item_Verbesserungen").assertDoesNotExist()
    }

    @Test @Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletShowsTheSuggestionBesideTheList() {
        open(); tap("vorschlag_KORREKTUR:kategorie"); ui.onNodeWithTag("verbesserungen_neu").assertIsDisplayed(); ui.onNodeWithTag("vorschlag_beobachtungen").assertIsDisplayed(); capture("tablet")
    }

    @Test @Config(sdk = [35], qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f)
    fun darkWithLargeFont() { open(); capture("dunkel-gross"); tap("vorschlag_KORREKTUR:kategorie"); tap("vorschlag_wichtig"); capture("dunkel-gross-vorschlag") }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AufzeichnungTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun survivesRestartCrashAndDamagedLines() {
        val ordner = File(tmp.root, "v")
        Aufzeichnung(ordner).apply { merken(Art.SEITE, "bank"); warten(); merken(Art.ABSTURZ, "X in Y:1", sofort = true); ideeSpeichern(Idee("a", 1, "bank", "Text \"mit\"\nZeile")); warten() }
        File(ordner, "ereignisse.jsonl").appendText("{\"t\":12")
        Aufzeichnung(ordner).apply { assertEquals(listOf("bank", "X in Y:1"), ereignisse().map { it.wo }); assertEquals("Text \"mit\"\nZeile", stand.value.ideen.single().text) }
    }

    @Test fun keepsOnlyTheNewestEntriesAndNoFreeText() {
        Aufzeichnung(tmp.root).apply { repeat(120) { merken(Art.MELDUNG, "nr$it <\"€> ") }; warten() }
        val neu = Aufzeichnung(tmp.root, hoechstens = 100).ereignisse()
        assertEquals(75, neu.size); assertEquals("nr119  ", neu.last().wo); assertEquals(75, File(tmp.root, "ereignisse.jsonl").readLines().size)
    }
}

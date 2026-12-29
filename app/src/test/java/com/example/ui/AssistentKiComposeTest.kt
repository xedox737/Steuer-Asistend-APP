package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.MainActivity
import com.example.api.*
import com.example.data.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Freie Fragen: Die lokale KI hilft beim Verstehen, die App rechnet. Das Modell ist nachgestellt. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AssistentKiComposeTest {
    private class Ersatz : LokaleKiVertrag {
        val auftraege = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var antwort = CompletableDeferred<String?>()
        override val downloadGroesse = 1L
        val stand = MutableStateFlow<LokaleKiStand>(LokaleKiStand.Bereit)
        override fun stand(context: Context) = stand
        override fun laden(context: Context) = Unit
        override fun entfernen(context: Context) = Unit
        override fun anbieter(context: Context): AiProvider = error("nicht gebraucht")
        override suspend fun formulieren(context: Context, auftrag: String): String? { auftraege += auftrag; return antwort.await() }
    }
    private val ki = Ersatz()
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val einbau = object : ExternalResource() {
        private val vorher = LokaleKiAnschluss.modul
        override fun before() { LokaleKiAnschluss.modul = ki }
        override fun after() { LokaleKiAnschluss.modul = vorher }
    }
    @get:Rule(order = 2) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val year = LocalDate.now().year
    private val frage = "Was habe ich dieses Jahr dem Klempner gegeben?"

    private fun shown(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun waitFor(tag: String) { ui.waitUntilAndroidState(15_000) { shown(tag) }; ui.waitForIdle() }
    private fun capture(name: String) { captureScreenRoboImage("build/reports/assistant-ki/$name.png") }
    private fun open() { ui.onNodeWithTag("assistant_button").performClick(); waitFor("assistant_input"); ui.mainClock.advanceTimeBy(600) }
    private fun ask(text: String, wait: String) { ui.onNodeWithTag("assistant_input").performTextReplacement(text); ui.onNodeWithTag("assistant_send").performClick(); waitFor(wait) }
    private fun waehlen(anbieter: ReceiptAnalysisProvider) { ui.runOnIdle { vm.saveAiProviderSettings(anbieter, vm.aiProviderState.value.openAiModel, "", "") }; ui.waitForIdle() }
    private fun seed(anbieter: ReceiptAnalysisProvider = ReceiptAnalysisProvider.LOKAL) {
        runBlocking {
            val dao = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO)).receiptDao()
            listOf("Sanitär" to 240.0, "Bad" to 99.0).forEachIndexed { index, (sub, amount) ->
                dao.insertReceipt(Receipt(id = 5 + index, internalId = "r$index", aussteller = "Muster $index GmbH", datum = "$year-01-0${index + 1}", uhrzeit = "", bruttobetrag = amount,
                    hauptkategorie = "Renovierungs- / Reparaturkosten & Investitionen", unterkategorie = sub, kontoNr = "", beschreibung = "", propertyId = "", pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT"))
            }
        }
        waehlen(anbieter); ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 2 }
    }

    @Test fun localAiUnderstandsAndTheAppCalculates() {
        seed(); open(); ui.onNodeWithTag("assistant_ai").assertExists(); capture("handy-start")
        ask("Ausgaben $year", "assistant_answer"); assertEquals("Klare Fragen brauchen keine KI", 0, ki.auftraege.size); assertEquals(339.0, vm.assistent.stand.value.antwort!!.zahl!!, .001)
        ask(frage, "assistant_ai_waiting"); capture("handy-ueberlegt")
        ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); waitFor("assistant_answer")
        ui.onNodeWithTag("assistant_sum", useUnmergedTree = true).assertTextContains("240,00", substring = true); capture("handy-antwort")
        assertTrue(ki.auftraege.single(), ki.auftraege.single().let { "Klempner" in it && "Muster 0" !in it && "240" !in it })
        ui.runOnIdle { vm.assistent.immobilie("gibt-es-nicht") }; ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort != null }
        assertEquals("Dieselbe Frage fragt die KI nicht noch einmal", 1, ki.auftraege.size)
    }

    @Test fun waitingCanBeSkippedAndLateAnswersAreIgnored() {
        seed(); open(); ask(frage, "assistant_ai_waiting"); ui.onNodeWithTag("assistant_skip").performClick(); waitFor("assistant_answer")
        val ohne = vm.assistent.stand.value.antwort!!; assertFalse(ohne.mitKi); assertNull(ohne.zahl)
        ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); ui.waitForIdle(); assertEquals(ohne, vm.assistent.stand.value.antwort)
    }

    @Test fun failingAiLeavesTheAnswerWithoutIt() {
        seed(); open(); ki.antwort.completeExceptionally(LokaleKiFehltException()); ask(frage, "assistant_answer")
        assertEquals("Dazu habe ich nichts gefunden.", vm.assistent.stand.value.antwort!!.text); ui.onNodeWithText("nicht geladen", substring = true).assertExists(); capture("handy-fehler")
    }

    @Test fun cloudAiAndSwitchedOffAiNeverSeeAQuestion() {
        val modul = KiAnschluss.modul!!
        val gesendet = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            KiAnschluss.modul = object : KiVertrag by modul { override suspend fun formulieren(context: Context, state: AiProviderState, auftrag: String): String? { gesendet += auftrag; return null } }
            listOf(ReceiptAnalysisProvider.GEMINI, ReceiptAnalysisProvider.OPENAI).forEach { cloud ->
                if (cloud == ReceiptAnalysisProvider.GEMINI) { seed(cloud); open() } else waehlen(cloud)
                assertFalse(shown("assistant_ai")); ask("$frage $cloud", "assistant_answer")
                assertNull(runBlocking { KiAnschluss.frageDeuten(ui.activity, "Auftrag") })
            }
            waehlen(ReceiptAnalysisProvider.LOKAL); waitFor("assistant_ai"); ui.runOnIdle { vm.setAiEnabled(false) }; ui.waitForIdle()
            assertFalse(shown("assistant_ai")); ask(frage, "assistant_answer"); assertEquals(emptyList<String>(), gesendet); assertEquals(0, ki.auftraege.size)
        } finally { KiAnschluss.modul = modul }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletShowsItBesideThePage() {
        seed(); open(); ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); ask(frage, "assistant_answer"); assertEquals(240.0, vm.assistent.stand.value.antwort!!.zahl!!, .001); capture("tablet-antwort")
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() {
        seed(); open(); capture("handy-dunkel-start"); ask(frage, "assistant_ai_waiting"); ui.onNodeWithTag("assistant_skip").performScrollTo().assertIsDisplayed(); capture("handy-dunkel-ueberlegt")
        ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); waitFor("assistant_answer"); capture("handy-dunkel-antwort")
    }
}

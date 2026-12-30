package com.example.assistent

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import com.example.ui.*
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

/** Freie Fragen: Eine KI hilft beim Verstehen, die App rechnet. Alle KIs sind nachgestellt, es wird nie etwas gesendet. */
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
        val ohne = vm.assistent.stand.value.antwort!!; assertEquals("", ohne.mitKi); assertNull(ohne.zahl)
        ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); ui.waitForIdle(); assertEquals(ohne, vm.assistent.stand.value.antwort)
    }

    @Test fun failingAiLeavesTheAnswerWithoutIt() {
        seed(); open(); ki.antwort.completeExceptionally(LokaleKiFehltException()); ask(frage, "assistant_answer")
        assertEquals("Dazu habe ich nichts gefunden.", vm.assistent.stand.value.antwort!!.text); ui.onNodeWithText("nicht geladen", substring = true).assertExists(); capture("handy-fehler")
    }

    /** Beide Cloud-KIs eingerichtet, aber jede Anfrage landet hier statt im Netz. */
    private fun mitCloud(antworten: suspend () -> String?, test: (gesendet: List<Pair<ReceiptAnalysisProvider, String>>) -> Unit) {
        val modul = KiAnschluss.modul!!; val prefs = ui.activity.getSharedPreferences("ai_provider_settings", Context.MODE_PRIVATE)
        val gesendet = java.util.Collections.synchronizedList(mutableListOf<Pair<ReceiptAnalysisProvider, String>>())
        TestAndroidKeyStore.register()
        try {
            AiProviderSettings.storeGeminiKey(ui.activity, ("test-only-" + "z".repeat(30)).toCharArray()); AiProviderSettings.storeOpenAiKey(ui.activity, ("sk-" + "x".repeat(30)).toCharArray())
            KiAnschluss.modul = object : KiVertrag by modul { override suspend fun formulieren(context: Context, state: AiProviderState, auftrag: String): String? { gesendet += state.provider to auftrag; return antworten() } }
            test(gesendet)
        } finally { KiAnschluss.modul = modul; prefs.edit().clear().commit(); TestAndroidKeyStore.remove() }
    }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }

    @Test fun cloudGetsExactlyThePreviewAndOnlyAfterSending() = mitCloud({ """{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}""" }) { gesendet ->
        seed(ReceiptAnalysisProvider.GEMINI); open(); ui.onNodeWithTag("assistant_ai").assert(hasAnyDescendant(hasText("Gemini"))); capture("cloud-start")
        ask("Was habe ich dieses Jahr Muster 0 und Schulze als Klempner gegeben?", "assistant_ask_cloud"); capture("cloud-angebot"); tap("assistant_ask_cloud"); waitFor("assistant_preview"); capture("cloud-vorschau")
        tap("assistant_hide_Schulze"); ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.vorschau!!.woerter["Schulze"] == true }; ui.waitForIdle()
        ui.onNodeWithTag("assistant_preview_text").assertTextEquals("„Was habe ich dieses Jahr [Firma 1] und [Name 1] als Klempner gegeben?“"); capture("cloud-vorschau-verdeckt")
        tap("assistant_preview_all"); val text = vm.assistent.stand.value.vorschau!!.auftrag; ui.onNodeWithTag("assistant_preview_text").assertTextEquals(text); assertFalse("Schulze" in text || "Muster 0" in text)
        assertEquals("Bis hier ist nichts gesendet", emptyList<Any>(), gesendet.toList())
        ui.onNodeWithTag("assistant_send_cancel").performClick(); waitFor("assistant_answer"); assertEquals(0, gesendet.size)
        ask(frage, "assistant_ask_cloud"); tap("assistant_ask_cloud"); waitFor("assistant_send_cloud"); val genau = vm.assistent.stand.value.vorschau!!.auftrag
        ui.onNodeWithTag("assistant_send_cloud").performClick(); waitFor("assistant_sum"); assertEquals(listOf(ReceiptAnalysisProvider.GEMINI to genau), gesendet.toList()); assertEquals(240.0, vm.assistent.stand.value.antwort!!.zahl!!, .001); capture("cloud-antwort")
        ui.runOnIdle { vm.assistent.immobilie("gibt-es-nicht") }; ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort != null }; assertEquals("Eine andere Immobilie sendet nicht noch einmal", 1, gesendet.size)
        assertEquals("Die lokale KI bleibt außen vor", 0, ki.auftraege.size)
    }

    @Test fun nothingIsSentAfterClosingSwitchingOrTurningOff() = mitCloud({ null }) { gesendet ->
        seed(ReceiptAnalysisProvider.OPENAI); open(); ask(frage, "assistant_ask_cloud"); tap("assistant_ask_cloud"); waitFor("assistant_preview")
        ui.onNodeWithTag("assistant_close").performClick(); ui.waitUntilAndroidState(15_000) { !shown("assistant") }; open(); assertFalse("Die Vorschau ist verfallen", shown("assistant_preview"))
        tap("assistant_ask_cloud"); waitFor("assistant_preview"); waehlen(ReceiptAnalysisProvider.GEMINI); ui.waitUntilAndroidState(15_000) { !shown("assistant_preview") }
        // Selbst ein alter Knopfdruck erreicht nur die KI aus der Vorschau.
        ui.runOnIdle { vm.assistent.senden() }; ui.waitUntilAndroidState(15_000) { vm.assistent.stand.value.antwort != null }
        ask(frage, "assistant_ask_cloud"); ui.runOnIdle { vm.setAiEnabled(false) }; ui.waitForIdle(); assertFalse(shown("assistant_ai") || shown("assistant_ask_cloud")); ask(frage, "assistant_answer")
        assertNull(runBlocking { KiAnschluss.frageSenden(ui.activity, ReceiptAnalysisProvider.GEMINI, "Auftrag") }); assertNull(runBlocking { KiAnschluss.frageDeuten(ui.activity, "Auftrag") })
        assertEquals(emptyList<Any>(), gesendet.toList()); assertEquals(0, ki.auftraege.size)
    }

    @Test fun cloudErrorKeepsTheAnswerAndCanBeRepeated() = mitCloud({ throw java.io.IOException("test") }) { gesendet ->
        seed(ReceiptAnalysisProvider.OPENAI); open(); ask(frage, "assistant_ask_cloud")
        repeat(2) { tap("assistant_ask_cloud"); waitFor("assistant_send_cloud"); ui.onNodeWithTag("assistant_send_cloud").performClick(); waitFor("assistant_answer") }
        assertEquals(2, gesendet.size); ui.onAllNodesWithText("Keine Verbindung zu OpenAI.").assertCountEquals(1); capture("cloud-fehler")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletPreview() = mitCloud({ null }) { gesendet ->
        seed(ReceiptAnalysisProvider.GEMINI); open(); ask(frage, "assistant_ask_cloud"); tap("assistant_ask_cloud"); waitFor("assistant_preview"); capture("tablet-vorschau")
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitUntilAndroidState(15_000) { !shown("assistant_preview") }; assertTrue("Zurück führt zur Antwort", shown("assistant_answer")); assertEquals(0, gesendet.size)
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkPreviewFits() = mitCloud({ null }) { _ ->
        seed(ReceiptAnalysisProvider.GEMINI); open(); ask(frage, "assistant_ask_cloud"); tap("assistant_ask_cloud"); waitFor("assistant_preview"); ui.onNodeWithTag("assistant_send_cloud").assertIsDisplayed(); capture("cloud-dunkel-vorschau")
        ui.onNodeWithTag("assistant_preview_hint").performScrollTo().assertIsDisplayed(); capture("cloud-dunkel-vorschau-unten")
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun tabletShowsItBesideThePage() {
        seed(); open(); ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); ask(frage, "assistant_answer"); assertEquals(240.0, vm.assistent.stand.value.antwort!!.zahl!!, .001); capture("tablet-antwort")
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi", fontScale = 1.5f) fun largeDarkFontFits() {
        seed(); open(); capture("handy-dunkel-start"); ask(frage, "assistant_ai_waiting"); ui.onNodeWithTag("assistant_skip").performScrollTo().assertIsDisplayed(); capture("handy-dunkel-ueberlegt")
        ki.antwort.complete("""{"woerter":{"Klempner":"Sanitär"},"thema":"AUSGABEN"}"""); waitFor("assistant_answer"); capture("handy-dunkel-antwort")
    }

    @Test fun localAiUnderstandsAFreeCommandButNothingIsSaved() {
        seed(); val before = vm.receipts.value.first(); ui.runOnIdle { vm.openReceiptDetail(before.id, AppScreen.RECEIPTS_LIST) }; ui.waitForIdle(); open()
        ki.antwort.complete("""{"woerter":{"Rasenmäher":"Gartenpflege"},"tun":"ZUORDNEN"}"""); ask("Das war der Rasenmäher", "assistant_proposal_${before.id}"); capture("auftrag-ki")
        val answer = vm.assistent.stand.value.antwort!!; assertEquals("Gartenpflege", answer.vorschlaege.single().neu.unterkategorie); assertTrue(answer.mitKi.isNotEmpty())
        ui.onNodeWithText("„Rasenmäher“ als Gartenpflege", substring = true).assertExists(); assertEquals("Erst Übernehmen speichert", before, vm.receipts.value.first { it.id == before.id })
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-240dpi") fun cloudSeesTheCommandOnlyAfterThePreview() = mitCloud({ """{"woerter":{"Rasenmäher":"Gartenpflege"},"tun":"ZUORDNEN"}""" }) { gesendet ->
        seed(ReceiptAnalysisProvider.GEMINI); val id = vm.receipts.value.first().id; ui.runOnIdle { vm.openReceiptDetail(id, AppScreen.RECEIPTS_LIST) }; ui.waitForIdle(); open()
        ask("Das war der Rasenmäher", "assistant_ask_cloud"); tap("assistant_ask_cloud"); waitFor("assistant_send_cloud"); capture("tablet-auftrag-vorschau"); assertEquals(0, gesendet.size)
        val genau = vm.assistent.stand.value.vorschau!!.auftrag; ui.onNodeWithTag("assistant_send_cloud").performClick(); waitFor("assistant_proposal_$id"); assertEquals(genau, gesendet.single().second); capture("tablet-auftrag")
    }
}

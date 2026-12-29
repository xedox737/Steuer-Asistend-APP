package com.example.ki

import com.example.api.AiAnalysisException
import com.example.api.AiEvaluation
import com.example.api.AiProvider
import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import com.example.api.ReceiptAnalysisProvider

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Alle Anbieter verhalten sich hinter der gemeinsamen Schnittstelle gleich. Es wird nie eine echte Anfrage gesendet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KiAnbieterTest {
    private fun failure(block: suspend () -> Any?): AiAnalysisException = runBlocking {
        try { block(); throw AssertionError("Fehler erwartet") } catch (e: AiAnalysisException) { e }
    }

    @Test fun missingKeyIsReportedTheSameWayByEveryProvider() {
        listOf<AiProvider>(GeminiProvider { null }, OpenAiProvider("modell") { null }).forEach { provider ->
            listOf(failure { provider.readReceipt("Rechnung", emptyList(), null) }, failure { provider.readDocument("Text", "") }).forEach {
                assertEquals(provider.kind.name, "KEY_MISSING", it.errorCode); assertTrue(it.userMessage.isNotBlank())
            }
        }
    }

    @Test fun keyIsOverwrittenAfterUseEvenWhenTheRequestFails() {
        // Beide Schlüssel werden vor dem Senden abgelehnt.
        val gemini = "MY_GEMINI_API_KEY".toCharArray(); val openAi = "ungueltig".toCharArray()
        failure { GeminiProvider { gemini }.readDocument("Text", "") }
        failure { OpenAiProvider("modell") { openAi }.readDocument("Text", "") }
        assertTrue(gemini.all { it == '\u0000' }); assertTrue(openAi.all { it == '\u0000' })
    }

    @Test fun evaluationsStaySilentWithoutKey() = runBlocking {
        val evaluation: AiEvaluation = GeminiProvider { null }
        assertNull(evaluation.answerQuestion("Wie viel?", emptyList())); assertNull(evaluation.checkTaxPlausibility(emptyList(), 0.0, ""))
        assertNull(evaluation.optimizeRent("", "", emptyList())); assertNull(evaluation.analyzeContract(null, "Vertrag"))
        assertNull(evaluation.matchStatement("", emptyList(), "")); assertNull(evaluation.estimateDistance("A", "", "B", ""))
    }

    @Test fun chosenLocalAiKeepsEverythingAwayFromTheCloud() {
        val context = RuntimeEnvironment.getApplication(); val prefs = context.getSharedPreferences("ai_provider_settings", android.content.Context.MODE_PRIVATE)
        com.example.api.TestAndroidKeyStore.register()
        try {
            AiProviderSettings.storeGeminiKey(context, ("test-only-" + "z".repeat(30)).toCharArray())
            AiProviderSettings.storeOpenAiKey(context, ("sk-" + "x".repeat(30)).toCharArray())
            assertNotNull(KiAnbieter.evaluationKey(context))
            prefs.edit().putString("receipt_analysis_provider", "LOKAL").commit()
            assertNull("Auswertungen gehen nicht heimlich an Gemini", KiAnbieter.evaluationKey(context))
            assertEquals("Ein gelöschter OpenAI-Schlüssel stellt nicht auf Gemini um", ReceiptAnalysisProvider.LOKAL, AiProviderSettings.clearOpenAiKey(context).provider)
        } finally { prefs.edit().clear().commit(); com.example.api.TestAndroidKeyStore.remove() }
    }

    @Test fun selectionDecidesWhichProviderReads() {
        val context = RuntimeEnvironment.getApplication()
        ReceiptAnalysisProvider.entries.forEach { assertEquals(it, KiAnbieter.reading(context, AiProviderState(provider = it)).kind) }
    }

    @Test fun openAiGetsOnlyTheShownText() {
        val body = OpenAiClient.textBody("", "Genau dieser Text")
        assertEquals("Genau dieser Text", body.getString("input")); assertFalse("Nicht bei OpenAI speichern", body.getBoolean("store")); assertEquals(setOf("model", "input", "store"), body.keys().asSequence().toSet())
    }
}

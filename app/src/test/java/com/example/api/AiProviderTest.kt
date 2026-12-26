package com.example.api

import java.io.File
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
class AiProviderTest {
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

    @Test fun selectionDecidesWhichProviderReads() {
        val context = RuntimeEnvironment.getApplication()
        ReceiptAnalysisProvider.entries.forEach { assertEquals(it, AiProviders.reading(context, AiProviderState(provider = it)).kind) }
    }

    @Test fun onlyTheApiPackageKnowsTheConcreteProviders() {
        val root = listOf("src/main/java/com/example", "app/src/main/java/com/example").map(::File).first(File::isDirectory)
        val direct = Regex("\\b(GeminiClient|OpenAiClient|GeminiProvider|OpenAiProvider|GeminiAnalysisException|OpenAiAnalysisException)\\b")
        val offenders = root.walk().filter { it.extension == "kt" && it.parentFile.name != "api" && direct.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals("KI-Anbieter nur über AiProviders ansprechen", emptyList<String>(), offenders)
    }
}

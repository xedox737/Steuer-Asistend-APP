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
import android.graphics.Bitmap
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

/** Alle Anbieter verhalten sich hinter der gemeinsamen Schnittstelle gleich. Es wird nie eine echte Anfrage gesendet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KiAnbieterTest {
    private fun failure(block: suspend () -> Any?): AiAnalysisException = runBlocking {
        try { block(); throw AssertionError("Fehler erwartet") } catch (e: AiAnalysisException) { e }
    }

    private fun cloud(key: () -> CharArray?) = listOf(CloudProvider(ReceiptAnalysisProvider.OPENAI, OpenAiClient, "modell", key),
        CloudProvider(ReceiptAnalysisProvider.CLAUDE, ClaudeClient, key = key), CloudProvider(ReceiptAnalysisProvider.GROK, GrokClient, key = key))

    @Test fun missingKeyIsReportedTheSameWayByEveryProvider() {
        listOf<AiProvider>(GeminiProvider { null }, *cloud { null }.toTypedArray()).forEach { provider ->
            listOf(failure { provider.readReceipt("Rechnung", emptyList(), null) }, failure { provider.readDocument("Text", "") }).forEach {
                assertEquals(provider.kind.name, "KEY_MISSING", it.errorCode); assertTrue(it.userMessage.isNotBlank())
            }
        }
    }

    @Test fun keyIsOverwrittenAfterUseEvenWhenTheRequestFails() {
        // Beide Schlüssel werden vor dem Senden abgelehnt.
        val gemini = "MY_GEMINI_API_KEY".toCharArray()
        failure { GeminiProvider { gemini }.readDocument("Text", "") }
        assertTrue(gemini.all { it == '\u0000' })
        repeat(3) { index ->
            val key = "ungueltig".toCharArray(); val provider = cloud { key }[index]
            assertEquals("KEY_INVALID", failure { provider.readDocument("Text", "") }.errorCode); assertTrue(provider.kind.name, key.all { it == '\u0000' })
        }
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
            listOf("CLAUDE", "GROK").forEach {
                prefs.edit().putString("receipt_analysis_provider", it).commit(); assertNull("Auswertungen gehen bei $it nicht an Gemini", KiAnbieter.evaluationKey(context))
                assertNull("Ohne eigenen Schlüssel springt keine andere KI ein", KiAnbieter.reading(context).takeIf { p -> p.kind.name != it })
            }
            prefs.edit().putString("receipt_analysis_provider", "LOKAL").commit()
            assertNull("Auswertungen gehen nicht heimlich an Gemini", KiAnbieter.evaluationKey(context))
            assertEquals("Ein gelöschter OpenAI-Schlüssel stellt nicht auf Gemini um", ReceiptAnalysisProvider.LOKAL, AiProviderSettings.clearOpenAiKey(context).provider)
        } finally { prefs.edit().clear().commit(); com.example.api.TestAndroidKeyStore.remove() }
    }

    @Test fun selectionDecidesWhichProviderReads() {
        val context = RuntimeEnvironment.getApplication()
        ReceiptAnalysisProvider.entries.forEach { assertEquals(it, KiAnbieter.reading(context, AiProviderState(provider = it)).kind) }
    }

    private fun JSONObject.felder() = keys().asSequence().toSet()

    @Test fun everyCloudGetsOnlyTheShownText() {
        listOf(OpenAiClient, GrokClient).forEach { client ->
            val body = client.textBody("", "Genau dieser Text")
            assertEquals("Genau dieser Text", body.getString("input")); assertFalse("Nicht beim Anbieter speichern", body.getBoolean("store")); assertEquals(setOf("model", "input", "store"), body.felder())
        }
        assertEquals("grok-4.7", GrokClient.textBody("", "x").getString("model"))
        val body = ClaudeClient.textBody("", "Genau dieser Text")
        assertEquals(setOf("model", "max_tokens", "fallbacks", "messages", "output_config"), body.felder())
        val message = body.getJSONArray("messages").also { assertEquals(1, it.length()) }.getJSONObject(0)
        assertEquals("user", message.getString("role")); assertEquals("Genau dieser Text", message.getString("content"))
    }

    /** Fängt die Anfrage vor dem Netz ab. Die Antworten sind den Dokumentationen der Anbieter nachgebaut. */
    private fun mitServer(antwort: String, status: Int = 200, test: (MutableList<Pair<Request, JSONObject>>) -> Unit) {
        val clients = listOf(OpenAiClient, ClaudeClient, GrokClient); val vorher = clients.map { it.httpClient }; val anfragen = mutableListOf<Pair<Request, JSONObject>>()
        clients.forEach { client -> client.httpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); anfragen += request to JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("Test").body(antwort.toResponseBody()).build()
        }.build() }
        try { test(anfragen) } finally { clients.zip(vorher).forEach { (client, http) -> client.httpClient = http } }
    }
    private val beleg = """{"aussteller":"Muster GmbH","datum":"2026-08-02","uhrzeit":"","bruttobetrag":119.0,"hauptkategorie":"Sonstige Ausgaben","unterkategorie":"Test","kontoNr":"4980","beschreibung":"","isEigenleistungSanierung":false,"wohneinheit":"","mieter":"","zahlungsart":"Unbekannt","positionen":[]}"""
    private fun responses(text: String) = JSONObject().put("output", JSONArray().put(JSONObject().put("type", "reasoning")).put(JSONObject().put("type", "message").put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", text))))).toString()
    private fun claude(text: String, stop: String = "end_turn") = JSONObject().put("stop_reason", stop).put("content", JSONArray().put(JSONObject().put("type", "thinking").put("thinking", ""))
        .put(JSONObject().put("type", "text").put("text", "Rest")).put(JSONObject().put("type", "fallback")).put(JSONObject().put("type", "text").put("text", text))).toString()
    private fun lesen(index: Int) = runBlocking { cloud { ("sk-" + "x".repeat(30)).toCharArray() }[index].readReceipt("Rechnung", listOf(Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)), "Regel") }

    @Test fun claudeAndGrokReadReceiptsInTheirOwnFormat() {
        mitServer(claude(beleg)) { anfragen ->
            assertEquals(119.0, lesen(1)!!.bruttobetrag, .001); val (request, body) = anfragen.single()
            assertEquals("https://api.anthropic.com/v1/messages", request.url.toString()); assertEquals("sk-" + "x".repeat(30), request.header("x-api-key")); assertEquals("2026-10-21", request.header("anthropic-version")); assertNull(request.header("Authorization"))
            val content = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content"); assertEquals(listOf("text", "image", "text"), (0..2).map { content.getJSONObject(it).getString("type") })
            assertTrue(content.getJSONObject(1).getJSONObject("source").getString("data").isNotBlank()); assertTrue("Belegdaten" in body.getString("system"))
            body.getJSONObject("output_config").getJSONObject("format").let { assertEquals("json_schema", it.getString("type")); assertFalse(it.getJSONObject("schema").getBoolean("additionalProperties")) }
        }
        mitServer(responses(beleg)) { anfragen ->
            assertEquals("Muster GmbH", lesen(2)!!.aussteller); lesen(0)
            val (grok, openAi) = anfragen
            assertEquals("https://api.x.ai/v1/responses", grok.first.url.toString()); assertEquals("https://api.openai.com/v1/responses", openAi.first.url.toString())
            assertEquals("Bearer sk-" + "x".repeat(30), grok.first.header("Authorization")); assertFalse(grok.second.getBoolean("store"))
            assertEquals("Bis auf das Modell gleich", grok.second.put("model", "").toString(), openAi.second.put("model", "").toString())
            val content = openAi.second.getJSONArray("input").getJSONObject(0).getJSONArray("content"); assertEquals(listOf("input_text", "input_image", "input_text"), (0..2).map { content.getJSONObject(it).getString("type") })
            assertEquals("receipt_extraction", openAi.second.getJSONObject("text").getJSONObject("format").getString("name"))
        }
    }

    @Test fun brokenAnswersBecomeUnderstandableErrors() {
        listOf("refusal" to "SAFETY_BLOCKED", "max_tokens" to "INVALID_RESPONSE", "schema_enforcement_failed" to "INVALID_RESPONSE").forEach { (stop, code) -> mitServer(claude(beleg, stop)) { assertEquals(stop, code, failure { lesen(1) }.errorCode) } }
        repeat(3) { index ->
            mitServer("{}", 401) { assertEquals("KEY_INVALID", failure { lesen(index) }.errorCode) }; mitServer("{}", 529) { assertEquals("SERVER_ERROR", failure { lesen(index) }.errorCode) }
            mitServer("kein JSON") { assertEquals("INVALID_RESPONSE", failure { lesen(index) }.errorCode) }
        }
        mitServer(claude("kein Beleg")) { assertEquals("INVALID_RESPONSE", failure { lesen(1) }.errorCode) }
        mitServer(claude(beleg.replace("2026-08-02", ""))) { assertEquals("Unvollständiges wird nie übernommen", "INVALID_RECEIPT_DATA", failure { lesen(1) }.errorCode) }
    }
}

package com.example.ki

import com.example.api.AiProviderSettings
import com.example.api.AiProviderState
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Die „Responses“-Schnittstelle, die OpenAI und Grok gleich anbieten. */
internal abstract class ResponsesClient(name: String, endpoint: String, standardModell: String, schluesselOk: (String) -> Boolean) : CloudClient(name, endpoint, standardModell, schluesselOk) {
    override fun Request.Builder.anmelden(schluessel: String) = header("Authorization", "Bearer $schluessel")

    /** `store` aus: Anfrage und Antwort sollen nicht zum späteren Abruf beim Anbieter liegen bleiben. */
    override fun body(auftrag: Auftrag): JSONObject = JSONObject().put("model", auftrag.modell).put("store", false).apply {
        auftrag.regeln?.let { put("instructions", it) }
        val nurText = auftrag.teile.singleOrNull()?.text
        if (nurText != null) put("input", nurText) else put("input", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray().apply {
            auftrag.teile.forEach { teil ->
                put(if (teil.text != null) JSONObject().put("type", "input_text").put("text", teil.text)
                    else JSONObject().put("type", "input_image").put("image_url", "data:image/jpeg;base64,${teil.jpegBase64}").put("detail", "high"))
            }
        })))
        auftrag.schema?.let { put("text", JSONObject().put("format", JSONObject().put("type", "json_schema").put("name", auftrag.schemaName).put("strict", true).put("schema", it))) }
    }

    override fun antwortText(antwort: JSONObject): String? {
        val output = antwort.optJSONArray("output") ?: return null
        for (i in 0 until output.length()) {
            val content = output.optJSONObject(i)?.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "output_text" && part.optString("text").isNotBlank()) return part.getString("text")
            }
        }
        return null
    }
}

internal object OpenAiClient : ResponsesClient("OpenAI", "https://api.openai.com/v1/responses", AiProviderState.DEFAULT_OPENAI_MODEL, AiProviderSettings::isPlausibleOpenAiKey)

internal object GrokClient : ResponsesClient("Grok", "https://api.x.ai/v1/responses", "grok-4.7", AiProviderSettings::isPlausibleApiKey)

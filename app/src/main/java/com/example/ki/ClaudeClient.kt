package com.example.ki

import com.example.api.AiProviderSettings
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Claude denkt vor der Antwort nach, deshalb mehr Geduld als bei den anderen. */
internal object ClaudeClient : CloudClient("Claude", "https://api.anthropic.com/v1/messages", "claude-opus-5-6", AiProviderSettings::isPlausibleApiKey, wartezeitSekunden = 180) {
    override fun Request.Builder.anmelden(schluessel: String) = header("x-api-key", schluessel)
        .header("anthropic-version", "2026-10-21").header("anthropic-beta", "server-side-fallback-2026-07-01")

    /** `fallbacks`: Lehnt ein Sicherheitsfilter ab, versucht Anthropic dieselbe Anfrage mit einem anderen Claude-Modell. */
    override fun body(auftrag: Auftrag): JSONObject = JSONObject().put("model", auftrag.modell).put("max_tokens", 16_000).put("fallbacks", "default").apply {
        auftrag.regeln?.let { put("system", it) }
        val nurText = auftrag.teile.singleOrNull()?.text
        put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", nurText ?: JSONArray().apply {
            auftrag.teile.forEach { teil ->
                put(if (teil.text != null) JSONObject().put("type", "text").put("text", teil.text)
                    else JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", teil.jpegBase64)))
            }
        })))
        put("output_config", JSONObject().put("effort", if (auftrag.schema == null) "low" else "medium").apply {
            auftrag.schema?.let { put("format", JSONObject().put("type", "json_schema").put("schema", it)) }
        })
    }

    override fun antwortText(antwort: JSONObject): String? {
        when (antwort.optString("stop_reason")) {
            "end_turn" -> Unit
            "refusal" -> throw CloudAnalysisException("Claude hat diese Anfrage abgelehnt.", "SAFETY_BLOCKED")
            else -> throw CloudAnalysisException("Die Antwort von Claude war unvollständig. Bitte erneut versuchen.", "INVALID_RESPONSE")
        }
        val content = antwort.optJSONArray("content") ?: return null
        // Davor können Denkschritte oder Reste eines abgelehnten Versuchs stehen; es gilt der letzte Text.
        return (content.length() - 1 downTo 0).mapNotNull(content::optJSONObject).firstOrNull { it.optString("type") == "text" }?.optString("text")
    }
}

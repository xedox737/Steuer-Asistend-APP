package com.example.data

import android.content.SharedPreferences
import com.example.app.gehirn.ErinnerungSpeicher
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnSpeicher
import com.example.app.gehirn.Notiz
import com.example.app.gehirn.NotizSpeicher
import org.json.JSONObject

/** Das Gelernte liegt im bisherigen Regelspeicher und ist damit in allen Sicherungen enthalten. */
internal class GehirnPrefsSpeicher(private val prefs: SharedPreferences) : GehirnSpeicher, ErinnerungSpeicher, NotizSpeicher {
    /** Unlesbare Einträge bleiben gespeichert und werden über [unlesbar] gemeldet. */
    fun alle(unlesbar: (String?) -> Unit = {}): List<GehirnEintrag> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith(PREFIX) || value !is String) null
        else runCatching { LearnedVendorRuleCodec.decode(value) }.onFailure { unlesbar(it.message) }.getOrNull()
    }.sortedByDescending { it.count }

    override fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?) = synchronized(sperre) {
        val key = PREFIX + aussteller.trim().lowercase().replace(Regex("[^a-z0-9]"), "_")
        val bisher = prefs.getString(key, null)?.let { raw ->
            runCatching { LearnedVendorRuleCodec.decode(raw) }.getOrElse { throw IllegalStateException(it.message) }
        }
        check(bisher == null || bisher.aussteller.trim().equals(aussteller.trim(), true)) {
            "Der Händlername kollidiert mit einer vorhandenen Regel. Die bestehende Regel bleibt erhalten."
        }
        val neu = aenderung(bisher)
        if (neu == bisher) return@synchronized
        prefs.edit().apply { if (neu == null) remove(key) else putString(key, LearnedVendorRuleCodec.encode(neu)) }.apply()
    }

    /** Regelmäßige Ausgaben, an die der Nutzer nicht erinnert werden will. */
    fun ruhende(): Set<String> = prefs.all.filter { it.key.startsWith(RUHE) && it.value == true }.keys.mapTo(mutableSetOf()) { it.removePrefix(RUHE) }

    override fun ruhen(schluessel: String, ruht: Boolean) =
        prefs.edit().apply { if (ruht) putBoolean(RUHE + schluessel, true) else remove(RUHE + schluessel) }.apply()

    /** Neueste zuerst. Unlesbare Notizen bleiben gespeichert und werden über [unlesbar] gemeldet. */
    fun notizen(unlesbar: (String) -> Unit = {}): List<Notiz> = prefs.all.mapNotNull { (key, value) ->
        if (!key.startsWith(NOTIZ)) null
        else runCatching {
            val o = JSONObject(value as String)
            Notiz(key.removePrefix(NOTIZ), o.getString("text").also { require(it.isNotBlank()) }, o.optString("haendler"), o.optString("propertyId"), o.optString("geaendert"))
        }.onFailure { unlesbar("Eine Notiz im Gedächtnis ist nicht lesbar. Sie bleibt gespeichert.") }.getOrNull()
    }.sortedWith(compareByDescending<Notiz> { it.geaendert }.thenBy { it.titel.lowercase() }.thenBy { it.id })

    override fun notizSichern(notiz: Notiz) = check(prefs.edit().putString(NOTIZ + notiz.id, JSONObject().put("text", notiz.text)
        .put("haendler", notiz.haendler).put("propertyId", notiz.propertyId).put("geaendert", notiz.geaendert).toString()).commit()) {
        "Die Notiz konnte nicht gespeichert werden. Bitte versuche es noch einmal."
    }

    override fun notizEntfernen(id: String) = check(prefs.edit().remove(NOTIZ + id).commit()) { "Die Notiz konnte nicht gelöscht werden. Bitte versuche es noch einmal." }

    private companion object { const val NOTIZ = "notiz_"; const val PREFIX = "rule_"; const val RUHE = "ruhe_"; val sperre = Any() }
}

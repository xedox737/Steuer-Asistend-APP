package com.example.data

import android.content.SharedPreferences
import com.example.app.gehirn.ErinnerungSpeicher
import com.example.app.gehirn.GehirnEintrag
import com.example.app.gehirn.GehirnSpeicher

/** Das Gelernte liegt im bisherigen Regelspeicher und ist damit in allen Sicherungen enthalten. */
internal class GehirnPrefsSpeicher(private val prefs: SharedPreferences) : GehirnSpeicher, ErinnerungSpeicher {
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

    private companion object { const val PREFIX = "rule_"; const val RUHE = "ruhe_"; val sperre = Any() }
}
